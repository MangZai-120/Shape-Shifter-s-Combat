package net.jackcooper.shape_shifters_combat.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.BiConsumer;
import net.jackcooper.shape_shifters_combat.Wire.Command;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.jackcooper.shape_shifters_combat.game.Card;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.jackcooper.shape_shifters_combat.game.Piece;
import net.minecraft.text.Text;

final class Squad {
    private static final List<List<Form>> POOLS = new ArrayList<>();
    private static final Comparator<Piece> RESERVE_STRENGTH = Comparator.comparingInt(Piece::stars)
            .thenComparingInt(piece -> piece.form().price);
    static {
        for (int price = 1; price <= 4; price++) {
            int tier = price;
            POOLS.add(Arrays.stream(Form.values()).filter(f -> f.price == tier).toList());
        }
    }

    final String name;
    final Random random;
    final Piece[] slots = new Piece[Board.SLOTS];
    final Form[] shop = new Form[Board.SHOP_SIZE];
    private final BiConsumer<Piece, Integer> onUpgrade;
    final List<Card> cards = new ArrayList<>(3);
    List<Card> offers = List.of();
    int life = Board.LIFE, coins = 12, level = 3, xp, rank, freeRolls;
    boolean ready, bot, lock;
    private boolean soldThisRound;
    Text notice = Text.empty();

    Squad(String name, boolean bot, Random random) {
        this(name, bot, random, (piece, slot) -> {});
    }

    Squad(String name, boolean bot, Random random, BiConsumer<Piece, Integer> onUpgrade) {
        this.onUpgrade = onUpgrade;
        this.name = name;
        this.bot = bot;
        this.random = random;
        refresh();
        // Keep a cheap front line and a back line in the opening shop, but never gift a piece.
        shop[0] = random.nextBoolean() ? Form.AXOLOTL : Form.OCELOT;
        shop[1] = random.nextBoolean() ? Form.FOX : Form.ALLAY;
        shop[2] = random.nextBoolean() ? Form.WOLF : Form.SNOW;
    }

    void draft() {
        List<Card> pool = new ArrayList<>(List.of(Card.values()));
        pool.removeAll(cards);
        if (level == Board.MAX_LEVEL) pool.remove(Card.APPRENTICE);
        Collections.shuffle(pool, random);
        offers = List.copyOf(pool.subList(0, 3));
    }

    private void choose(Card card) {
        if (!offers.contains(card) || cards.contains(card)) return;
        cards.add(card);
        offers = List.of();
        if (card == Card.MINE) coins++;
        if (card == Card.MARKET) freeRolls++;
        if (card == Card.APPRENTICE) gainXp(2);
        notice = Text.translatable("shape_shifters_combat.match.picked", Text.translatable(card.translationKey));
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
            int tier = Board.shopTier(level, random.nextInt(100));
            List<Form> pool = POOLS.get(tier - 1);
            shop[i] = pool.get(random.nextInt(pool.size()));
        }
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
        int income = 7 + (round % 2 == 0 && cards.contains(Card.MINE) ? 1 : 0) + (win ? 1 : 0);
        if (cards.contains(Card.SAVINGS)) income += Math.min(2, coins / 10);
        soldThisRound = false;
        freeRolls = (loss ? 1 : 0) + (cards.contains(Card.MARKET) ? 1 : 0);
        coins += income;
        gainXp(cards.contains(Card.APPRENTICE) ? 3 : 2);
        if (!lock) refresh();
        ready = lock = false;
        var earnings = Text.translatable("shape_shifters_combat.match.income", income);
        if (win) earnings.append(Text.translatable("shape_shifters_combat.match.win_bonus"));
        if (freeRolls > 0) earnings.append(Text.translatable("shape_shifters_combat.match.rerolls", freeRolls));
        notice = earnings;
    }

    private void gainXp(int amount) {
        xp += amount;
        while (level < Board.MAX_LEVEL && xp >= Board.xpNeeded(level)) xp -= Board.xpNeeded(level++);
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
                    if (card.ordinal() == b) { choose(card); return; }
                }
            }
            case "sell" -> sell(a, b);
            case "reserve" -> { } // Ignore late battle commands after the phase has changed.
            case "move" -> {
                if (!occupied(a) || b < 0 || b >= slots.length || a == b) return;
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
        return !soldThisRound && cards.contains(Card.SALVAGE) ? 1 : 0;
    }

    private boolean sell(int slot, int expected) {
        if (!occupied(slot) || expected != slots[slot].form().ordinal() * 4 + slots[slot].stars()) return false;
        coins += slots[slot].value() + saleBonus();
        soldThisRound = true;
        slots[slot] = null;
        notice = Text.empty();
        return true;
    }

    // Never sell a live combatant. The bench remains available during a fight.
    boolean trade(Command c) {
        switch (c.action()) {
            case "sell" -> { return c.a() >= Board.HOME && sell(c.a(), c.b()); }
            case "reserve" -> {
                // A battle owns a separate snapshot. Queue only into empty home cells, never swap a live unit out.
                int from = c.a(), to = c.b();
                if (from < Board.HOME || !occupied(from) || to < 0 || to >= Board.HOME) return false;
                if (slots[to] != null) notice = Text.translatable("shape_shifters_combat.match.occupied");
                else if (deployed() >= level) notice = Text.translatable("shape_shifters_combat.match.no_space");
                else {
                    slots[to] = slots[from];
                    slots[from] = null;
                    notice = Text.translatable("shape_shifters_combat.match.reserved", Text.translatable(slots[to].form().translationKey));
                }
            }
            case "buy" -> {
                int slot = c.a();
                if (slot < 0 || slot >= shop.length || shop[slot] == null || shop[slot].ordinal() != c.b()) return false;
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
                else if (coins < 4) notice = Text.translatable("shape_shifters_combat.match.xp");
                else { notice = Text.empty(); coins -= 4; gainXp(4); }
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
        else if (coins >= 2) coins -= 2;
        else { notice = Text.translatable("shape_shifters_combat.match.reroll"); return; }
        refresh();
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
            if (cards.contains(Card.WORKSHOP)) coins += stars - 1;
            if (stars == 3) onUpgrade.accept(new Piece(form, 2), -1);
            onUpgrade.accept(piece, keep);
            notice = Text.translatable("shape_shifters_combat.match.upgraded", Text.translatable(form.translationKey), stars);
        }
        return true;
    }

    void planBot(int round) {
        autoCard();
        if (round > 1 && level < Board.MAX_LEVEL && coins >= 7) { coins -= 4; gainXp(4); }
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
            if (pass + 1 >= passes || coins == 0 || freeRolls == 0 && (coins < 6 || round == 1)) break;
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
            else coins += pool.get(i).value();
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
        return score + (bonds.getOrDefault(f.clan, 0) % 2 + bonds.getOrDefault(f.role, 0) % 2) * 4;
    }
}
