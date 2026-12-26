package net.jackcooper.shape_shifters_combat.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.BiConsumer;
import net.jackcooper.shape_shifters_combat.Wire.Command;
import net.jackcooper.shape_shifters_combat.Wire.Unit;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.jackcooper.shape_shifters_combat.game.Card;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.game.Effect;
import net.jackcooper.shape_shifters_combat.game.Effect.Event;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.jackcooper.shape_shifters_combat.game.MatchRules;
import net.jackcooper.shape_shifters_combat.game.Piece;
import net.minecraft.text.Text;

final class Squad {
    final Catalog catalog;
    private final MatchRules rules;
    private final Set<Effect> used = new HashSet<>();
    private int round = 1;
    private static final Comparator<Piece> RESERVE_STRENGTH = Comparator.comparingInt(Piece::stars)
            .thenComparingInt(piece -> piece.form().price);

    final String name;
    final Random random;
    final Piece[] slots = new Piece[Board.SLOTS];
    private final Piece[] previewSlots = new Piece[Board.HOME];
    private List<Card> previewCards = List.of();
    private List<Unit> preview = List.of();
    final Form[] shop = new Form[Board.SHOP_SIZE];
    private final BiConsumer<Piece, Integer> onUpgrade;
    final List<Card> cards = new ArrayList<>(3);
    List<Card> offers = List.of();
    int life, coins, level, xp, rank, freeRolls;
    boolean ready, bot, lock;
    Text notice = Text.empty();

    Squad(Catalog catalog, String name, boolean bot, Random random, BiConsumer<Piece, Integer> onUpgrade) {
        this.catalog = catalog;
        rules = catalog.rules;
        life = rules.life;
        coins = rules.startingGold;
        level = rules.startingLevel;
        this.onUpgrade = onUpgrade;
        this.name = name;
        this.bot = bot;
        this.random = random;
        refresh();
        for (int i = 0; i < catalog.opening.size(); i++) {
            List<Form> pool = catalog.opening.get(i);
            shop[i] = pool.get(random.nextInt(pool.size()));
        }
    }

    void draft(int round) {
        List<Card> pool = new ArrayList<>();
        int weight = 0;
        for (Card card : catalog.cards.values()) {
            if (!cards.contains(card) && card.eligible(level, round)) {
                pool.add(card);
                weight += card.weight;
            }
        }
        List<Card> picks = new ArrayList<>(3);
        while (picks.size() < 3 && weight > 0) {
            int roll = random.nextInt(weight);
            for (int i = 0; i < pool.size(); i++) {
                Card card = pool.get(i);
                roll -= card.weight;
                if (roll < 0) {
                    picks.add(pool.remove(i));
                    weight -= card.weight;
                    break;
                }
            }
        }
        offers = List.copyOf(picks);
    }

    private void choose(Card card) {
        if (!offers.contains(card) || cards.contains(card)) return;
        cards.add(card);
        offers = List.of();
        economy(card, Event.PICK, false);
        notice = Text.translatable("shape_shifters_combat.match.picked", card.name);
    }

    boolean claim(Effect e) {
        return e.once != Effect.Once.PLAYER || used.add(e);
    }

    void award(Effect.Action action) {
        switch (action.op()) {
            case GOLD -> coins = Math.min(1000000, coins + action.amount());
            case XP -> gainXp(action.amount());
            case REROLLS -> freeRolls = Math.min(100, freeRolls + action.amount());
            default -> throw new IllegalStateException("Not a reward: " + action.op());
        }
    }

    // Preview and settlement take the same path. Only a real transaction consumes a once-per-player reward.
    private int economy(Card card, Event event, boolean preview) {
        int gold = 0;
        for (Effect e : card.effects) {
            if (!e.triggers(event, round) || used.contains(e)) continue;
            if (!preview) claim(e);
            for (Effect.Action a : e.actions) {
                // nextTurn pays all interest together, including cards with mixed actions.
                if (a.op() == Effect.Op.INTEREST) continue;
                if (a.op() == Effect.Op.GOLD) gold += a.amount();
                if (!preview) award(a);
            }
        }
        return gold;
    }

    private int rewards(Event event, boolean preview) {
        int gold = 0;
        for (Card card : cards) gold += economy(card, event, preview);
        return gold;
    }

    private void autoCard() {
        if (!offers.isEmpty()) choose(offers.get(0)); // Already shuffled by the server.
    }

    void finishPlanning() {
        autoCard();
        // Home cells run left to right, beginning at the owner's bottom-left corner.
        int vacancies = level - deployed();
        for (int cell = 0; cell < Board.HOME && vacancies > 0; cell++) {
            if (slots[cell] != null) continue;
            int pick = strongestReserve();
            if (pick < 0) break;
            slots[cell] = slots[pick];
            slots[pick] = null;
            vacancies--;
        }
    }

    private int strongestReserve() {
        int pick = -1;
        for (int i = Board.HOME; i < slots.length; i++) {
            if (slots[i] != null && (pick < 0 || RESERVE_STRENGTH.compare(slots[i], slots[pick]) > 0)) pick = i;
        }
        return pick;
    }

    private void refresh() {
        for (int i = 0; i < shop.length; i++) {
            int tier = rules.shopTier(level, random.nextInt(100));
            List<Form> pool = catalog.recruits(tier);
            shop[i] = pool.get(random.nextInt(pool.size()));
        }
    }

    // Only deployed pieces and acquired cards affect the planning preview. A shop
    // refresh or a clock update must not construct another set of combatants.
    boolean previewCurrent() {
        return Arrays.equals(previewSlots, 0, Board.HOME, slots, 0, Board.HOME) && cards.equals(previewCards);
    }

    List<Unit> preview() {
        if (!previewCurrent()) {
            preview = List.copyOf(Battle.preview(this));
            System.arraycopy(slots, 0, previewSlots, 0, Board.HOME);
            previewCards = List.copyOf(cards);
        }
        return preview;
    }

    int deployed() {
        return Integer.bitCount(occupiedCells());
    }

    int occupiedCells() {
        int cells = 0;
        for (int i = 0; i < Board.HOME; i++) if (slots[i] != null) cells |= 1 << i;
        return cells;
    }

    void nextTurn(int round, boolean win, boolean loss) {
        this.round = round;
        used.clear();
        int interest = rules.interest(coins, round, cards);
        int income = rules.roundGold + (win ? rules.winGold : 0) + interest;
        freeRolls = loss ? rules.lossRerolls : 0;
        int extra = rewards(Event.ROUND, false);
        coins += income;
        income += extra;
        gainXp(rules.roundXp);
        if (!lock) refresh();
        ready = lock = false;
        var earnings = Text.translatable("shape_shifters_combat.match.income", income);
        if (interest > 0) earnings.append(Text.translatable("shape_shifters_combat.match.interest", interest));
        if (win && rules.winGold > 0) earnings.append(Text.translatable("shape_shifters_combat.match.win_bonus", rules.winGold));
        if (freeRolls > 0) earnings.append(Text.translatable("shape_shifters_combat.match.rerolls", freeRolls));
        notice = earnings;
    }

    private void gainXp(int amount) {
        xp += amount;
        while (level < Board.MAX_LEVEL && xp >= rules.xpNeeded(level)) xp -= rules.xpNeeded(level++);
        if (level == Board.MAX_LEVEL) xp = 0;
    }

    void act(Command c, int round) {
        notice = Text.empty();
        if (c.action().equals("ready")) {
            if (!offers.isEmpty()) notice = Text.translatable("shape_shifters_combat.match.choose");
            else if (deployed() == 0 && strongestReserve() < 0) notice = Text.translatable("shape_shifters_combat.match.recruit");
            else ready = !ready;
            return;
        }
        if (ready) { notice = Text.translatable("shape_shifters_combat.match.unready"); return; }
        int a = c.a(), b = c.b();
        switch (c.action()) {
            case "card" -> {
                if (a != round) return;
                for (Card card : offers) {
                    if (card.id.equals(c.target())) { choose(card); return; }
                }
            }
            case "sell" -> sell(a, b, c.target());
            case "reserve" -> { } // Ignore late battle commands after the phase has changed.
            case "move" -> {
                if (!matchesDrag(c) || b < 0 || b >= slots.length || a == b) return;
                if (a >= Board.HOME && b < Board.HOME && slots[b] == null && deployed() >= level) {
                    notice = level == Board.MAX_LEVEL
                            ? Text.translatable("shape_shifters_combat.match.cap", Board.MAX_LEVEL)
                            : Text.translatable("shape_shifters_combat.match.full");
                    return;
                }
                Piece old = slots[b];
                slots[b] = slots[a];
                slots[a] = old;
            }
            default -> trade(c);
        }
    }

    int saleBonus() {
        return rewards(Event.SELL, true);
    }

    private boolean sell(int slot, int stars, String id) {
        if (!occupied(slot) || stars != slots[slot].stars() || !slots[slot].form().id.equals(id)) return false;
        coins += slots[slot].value();
        rewards(Event.SELL, false);
        slots[slot] = null;
        notice = Text.empty();
        return true;
    }

    // Never sell a live combatant. The bench remains available during a fight.
    boolean trade(Command c) {
        switch (c.action()) {
            case "sell" -> { return c.a() >= Board.HOME && sell(c.a(), c.b(), c.target()); }
            case "reserve" -> {
                // A battle owns a separate snapshot. Queue only into empty home cells, never swap a live unit out.
                int from = c.a(), to = c.b();
                if (from < Board.HOME || !matchesDrag(c) || to < 0 || to >= Board.HOME) return false;
                if (slots[to] != null) notice = Text.translatable("shape_shifters_combat.match.occupied");
                else if (deployed() >= level) notice = Text.translatable("shape_shifters_combat.match.no_space");
                else {
                    slots[to] = slots[from];
                    slots[from] = null;
                    notice = Text.translatable("shape_shifters_combat.match.reserved", slots[to].form().name);
                }
            }
            case "buy" -> {
                int slot = c.a();
                if (slot < 0 || slot >= shop.length || shop[slot] == null || !shop[slot].id.equals(c.target())) return false;
                notice = Text.empty();
                if (coins < shop[slot].price) notice = Text.translatable("shape_shifters_combat.match.gold");
                else if (!buy(slot)) notice = Text.translatable("shape_shifters_combat.match.bench");
            }
            case "roll" -> {
                notice = Text.empty();
                roll();
            }
            case "level" -> {
                if (level == Board.MAX_LEVEL) notice = Text.translatable("shape_shifters_combat.match.max");
                else if (coins < rules.xpCost) notice = Text.translatable("shape_shifters_combat.match.xp", rules.xpCost);
                else { notice = Text.empty(); coins -= rules.xpCost; gainXp(rules.xpPerBuy); }
            }
            case "lock" -> {
                notice = Text.empty();
                lock = !lock;
            }
            default -> { return false; }
        }
        return true;
    }

    private void roll() {
        if (freeRolls > 0) freeRolls--;
        else if (coins >= rules.rerollCost) coins -= rules.rerollCost;
        else { notice = Text.translatable("shape_shifters_combat.match.reroll", rules.rerollCost); return; }
        refresh();
    }

    private boolean matchesDrag(Command command) {
        // Earlier v2 clients sent an empty target. New drags identify the piece as the
        // player saw it before a previous swap or promotion arrived.
        return occupied(command.a()) && (command.target().isEmpty()
                || command.target().equals(catalog.dragTarget(round, slots[command.a()])));
    }

    private boolean occupied(int i) { return i >= 0 && i < slots.length && slots[i] != null; }

    // 0 = new form, 1 = owned, 2/3 = resulting rank. Always use the actual roster,
    // even while the client displays the frozen combat lineup.
    private int purchaseHint(Form form) {
        int ones = 0, twos = 0;
        boolean owned = false;
        for (Piece p : slots) {
            if (p == null || p.form() != form) continue;
            owned = true;
            if (p.stars() == 1) ones++;
            if (p.stars() == 2) twos++;
        }
        if (ones >= 2) return twos >= 2 ? 3 : 2;
        return owned ? 1 : 0;
    }

    int[] shopHints() {
        int[] hints = new int[shop.length];
        for (int i = 0; i < shop.length; i++) {
            if (shop[i] != null) hints[i] = purchaseHint(shop[i]);
        }
        return hints;
    }

    private boolean buy(int offer) {
        Form form = shop[offer];
        int stars = Math.max(1, purchaseHint(form));
        int keep = -1;
        if (stars == 1) {
            for (int i = Board.HOME; i < slots.length; i++) {
                if (slots[i] == null) { keep = i; break; }
            }
            if (keep == -1) return false;
        } else {
            // The first two matching copies at each rank are consumed. Board slots
            // precede bench slots, so a fielded unit retains its position.
            for (int rank = 1; rank < stars; rank++) {
                int needed = 2;
                for (int i = 0; i < slots.length && needed > 0; i++) {
                    Piece p = slots[i];
                    if (p == null || p.form() != form || p.stars() != rank) continue;
                    if (keep < 0 || i < keep) keep = i;
                    slots[i] = null;
                    needed--;
                }
            }
        }
        Piece piece = new Piece(form, stars);
        slots[keep] = piece;
        shop[offer] = null;
        coins -= form.price;
        if (stars > 1) {
            for (int rank = 1; rank < stars; rank++) rewards(Event.PROMOTE, false);
            if (stars == 3) onUpgrade.accept(new Piece(form, 2), -1);
            onUpgrade.accept(piece, keep);
            notice = Text.translatable("shape_shifters_combat.match.upgraded", form.name, stars);
        }
        return true;
    }

    void planBot(int round) {
        autoCard();
        if (round > 1 && level < Board.MAX_LEVEL && coins >= rules.xpCost + 3) { coins -= rules.xpCost; gainXp(rules.xpPerBuy); }
        int passes = freeRolls + 2;
        for (int pass = 0; pass < passes; pass++) {
            for (int n = 0; n < shop.length; n++) {
                int best = -1, value = -1;
                for (int i = 0; i < shop.length; i++) {
                    Form f = shop[i];
                    if (f == null || f.price > coins) continue;
                    int score = f.price + random.nextInt(3);
                    for (Piece p : slots) {
                        if (p == null) continue;
                        if (p.form() == f) score += 7;
                        else if (p.form().clan == f.clan || p.form().role == f.role) score++;
                    }
                    if (score > value) { best = i; value = score; }
                }
                if (best == -1 || !buy(best)) break;
            }
            if (pass + 1 >= passes || coins == 0 || freeRolls == 0 && (coins < rules.rerollCost + 4 || round == 1)) break;
            roll();
        }
        List<Piece> pool = new ArrayList<>();
        for (Piece piece : slots) if (piece != null) pool.add(piece);
        Arrays.fill(slots, null);
        int melee = 0, ranged = 0;
        while (deployed() < level && !pool.isEmpty()) {
            Map<Bond, Integer> bonds = Bond.count(slots);
            Piece pick = pool.stream().max(Comparator.comparingInt(p -> botScore(p, bonds))).orElseThrow();
            pool.remove(pick);
            int slot = deploymentSlot(pick, pick.form().reach == Form.Reach.MELEE ? melee++ : ranged++);
            slots[slot] = pick;
        }
        pool.sort(Comparator.comparingInt(Piece::value).reversed());
        for (int i = 0; i < pool.size(); i++) {
            if (i < 5) slots[Board.HOME + i] = pool.get(i);
            else { coins += pool.get(i).value(); rewards(Event.SELL, false); }
        }
        ready = true;
    }

    private static final int[] FRONT = {15, 16, 14, 17, 11, 10};
    private static final int[] BACK = {2, 1, 3, 0, 4, 6};

    private static int deploymentSlot(Piece piece, int index) {
        return (piece.form().reach == Form.Reach.MELEE ? FRONT : BACK)[index];
    }

    private int botScore(Piece p, Map<Bond, Integer> bonds) {
        Form f = p.form();
        int score = p.stars() * 15 + f.price * 3;
        for (int i = 0; i < Board.HOME; i++) {
            if (slots[i] != null && slots[i].form() == f) return score - 6;
        }
        return score + nearTier(f.clan, bonds) + nearTier(f.role, bonds);
    }

    private static int nearTier(Bond b, Map<Bond, Integer> bonds) {
        int count = bonds.getOrDefault(b, 0);
        return b.next(count) == count + 1 ? 4 : 0;
    }
}
