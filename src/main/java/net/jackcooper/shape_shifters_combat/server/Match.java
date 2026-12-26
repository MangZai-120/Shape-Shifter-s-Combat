package net.jackcooper.shape_shifters_combat.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.jackcooper.shape_shifters_combat.ShapeShiftersCombat;
import net.jackcooper.shape_shifters_combat.Wire.Command;
import net.jackcooper.shape_shifters_combat.Wire.Phase;
import net.jackcooper.shape_shifters_combat.Wire.Promotion;
import net.jackcooper.shape_shifters_combat.Wire.Seat;
import net.jackcooper.shape_shifters_combat.Wire.View;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.jackcooper.shape_shifters_combat.game.Piece;
import net.jackcooper.shape_shifters_combat.game.RoomSettings;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

final class Match {
    private static final String[] NAMES = {"shape_shifters_combat.bot.stardust", "shape_shifters_combat.bot.tundra",
            "shape_shifters_combat.bot.tidecaller", "shape_shifters_combat.bot.redsand", "shape_shifters_combat.bot.moonrise",
            "shape_shifters_combat.bot.cedar", "shape_shifters_combat.bot.willow"};
    private final Squad[] seats = new Squad[8];
    private final Map<UUID, Integer> humans = new HashMap<>();
    final List<Promotion> promotions = new ArrayList<>();
    // Other seats whose last snapshot was superseded by a command this tick.
    final BitSet pendingViews = new BitSet(seats.length);
    private final List<Battle> battles = new ArrayList<>();
    private final Battle[] current = new Battle[8];
    private final Piece[][] lineups = new Piece[8][Board.HOME];
    private final int[] opponents = new int[8];
    private final int[] watching = new int[8];
    private final RoomSettings settings;
    private final Random random;
    private final Random combatRandom = new Random();
    private Phase phase = Phase.PLAN;
    private int round = 1, ticks, alive = 8;
    final Catalog catalog;

    Match(List<ServerPlayerEntity> players, Catalog catalog, RoomSettings settings, boolean master) {
        this(players.stream().map(p -> p.getGameProfile().getName()).toList(),
                players.stream().map(ServerPlayerEntity::getUuid).toList(), catalog, new Random(), settings, master);
    }

    Match(List<String> names, List<UUID> ids, Catalog catalog) {
        this(names, ids, catalog, new Random());
    }

    Match(List<String> names, List<UUID> ids, Catalog catalog, Random random) {
        this(names, ids, catalog, random, RoomSettings.DEFAULT, false);
    }

    Match(List<String> names, List<UUID> ids, Catalog catalog, Random random, RoomSettings settings, boolean master) {
        if (names.isEmpty() || ids.size() != names.size() || names.size() > seats.length - (master ? 1 : 0))
            throw new IllegalArgumentException("Invalid match roster");
        this.random = random;
        this.catalog = catalog;
        this.settings = settings;
        Arrays.fill(watching, -1);
        ticks = settings.planTicks(catalog.rules, true);
        for (int i = 0; i < seats.length; i++) {
            boolean bot = i >= names.size();
            if (!bot) humans.put(ids.get(i), i);
            int seat = i;
            String name = !bot ? names.get(i) : master && i == seats.length - 1
                    ? ShapeShiftersCombat.MASTER_KEY : NAMES[i - names.size()];
            seats[i] = new Squad(catalog, name, bot, random,
                    (piece, slot) -> promotions.add(new Promotion(seat, piece, slot)));
        }
        pair();
    }

    private void pair() {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < seats.length; i++) {
            if (seats[i].rank > 0) continue;
            order.add(i);
            if (catalog.rules.draftRounds.contains(round)) seats[i].draft(round);
            if (seats[i].bot) seats[i].planBot(round);
        }
        // Shuffle the pairing order, never the seats used for ownership and standings.
        Collections.shuffle(order, random);
        if (round > 1) {
            for (int i = 0; i + 2 < order.size(); i += 2) {
                if (opponents[order.get(i)] == order.get(i + 1)) Collections.swap(order, i + 1, i + 2);
            }
        }
        Arrays.fill(current, null);
        Arrays.fill(opponents, -1);
        for (int i = 0; i < order.size(); i += 2) {
            int left = order.get(i);
            boolean echo = i + 1 >= order.size();
            int right = echo ? order.get(random.nextInt(i)) : order.get(i + 1);
            opponents[left] = right;
            if (!echo) opponents[right] = left;
        }
    }

    boolean tick() {
        if (phase == Phase.END) return false;
        ticks--;
        switch (phase) {
            case PLAN -> {
                // Align countdown updates with this round, even when it started between world seconds.
                if (ticks > 0) {
                    for (Squad seat : seats) if (seat.rank == 0 && !seat.ready) return ticks % 20 == 0;
                }
                for (int i = 0; i < seats.length; i++) {
                    if (seats[i].rank != 0) continue;
                    seats[i].finishPlanning();
                    System.arraycopy(seats[i].slots, 0, lineups[i], 0, Board.HOME);
                }
                battles.clear();
                // Trading must not alter attack order or the tie-break for this round.
                combatRandom.setSeed(random.nextLong());
                for (int i = 0; i < seats.length; i++) {
                    int other = opponents[i];
                    if (other < 0 || current[i] != null) continue;
                    boolean echo = opponents[other] != i;
                    Battle battle = new Battle(seats, i, other, echo, settings);
                    battles.add(battle);
                    current[i] = battle;
                    if (!echo) current[other] = battle;
                }
                phase = Phase.FIGHT;
                ticks = settings.battleSeconds(catalog.rules) * 20;
                for (Squad seat : seats) seat.notice = Text.empty();
                if (battles.stream().allMatch(Battle::done)) resolve();
            }
            case FIGHT -> {
                if (ticks % settings.stepTicks() != 0) return false;
                for (Battle fight : battles) fight.step(combatRandom);
                if (ticks <= 0 || battles.stream().allMatch(Battle::done)) resolve();
            }
            case RESULT -> {
                if (ticks > 0) return ticks % 20 == 0;
                if (alive <= 1) {
                    phase = Phase.END;
                    break;
                }
                round++;
                for (int i = 0; i < seats.length; i++) {
                    if (seats[i].rank > 0) continue;
                    int winner = current[i].winner();
                    seats[i].nextTurn(round, winner == i, winner >= 0 && winner != i);
                }
                pair();
                phase = Phase.PLAN;
                ticks = settings.planTicks(catalog.rules, false);
            }
            default -> { return false; }
        }
        return true;
    }

    private void resolve() {
        List<Integer> eliminated = new ArrayList<>();
        for (int i = 0; i < seats.length; i++) {
            Battle b = current[i];
            if (b == null) continue;
            Squad s = seats[i];
            int winner = b.winner();
            if (winner == i) s.notice = Text.translatable("shape_shifters_combat.round.won");
            else {
                int damage = (winner == -1 ? catalog.rules.drawDamage : catalog.rules.lossDamage + b.survivingPieces(i == b.left))
                        + round / catalog.rules.damageInterval;
                s.life -= damage;
                s.notice = Text.translatable(winner == -1 ? "shape_shifters_combat.round.draw" : "shape_shifters_combat.round.lost", damage);
                if (s.life <= 0) eliminated.add(i);
            }
        }
        Collections.shuffle(eliminated, combatRandom);
        eliminated.sort(Comparator.comparingInt(i -> seats[i].life));
        for (int i : eliminated) {
            if (alive == 1) break;
            seats[i].rank = alive--;
        }
        if (alive == 1) {
            for (Squad s : seats) if (s.rank == 0) {
                s.rank = 1;
                s.life = Math.max(1, s.life);
            }
        }
        for (int i = 0; i < watching.length; i++) {
            if (watching[i] >= 0 && seats[watching[i]].rank > 0) watching[i] = firstSurvivor();
        }
        phase = Phase.RESULT;
        ticks = catalog.rules.resultTicks;
    }

    private int firstSurvivor() {
        for (int i = 0; i < seats.length; i++) if (seats[i].rank == 0) return i;
        return -1;
    }

    boolean command(UUID player, Command cmd) {
        Integer index = humans.get(player);
        if (index == null) return false;
        if (cmd.action().equals("watch")) {
            int target = cmd.a() == -1 ? firstSurvivor() : cmd.a();
            if (seats[index].rank < 2 || target < 0 || target >= seats.length || seats[target].rank != 0) return false;
            watching[index] = target;
            return true;
        }
        Squad squad = seats[index];
        if (squad.rank != 0 || phase != Phase.PLAN && phase != Phase.FIGHT) return false;
        boolean ready = squad.ready;
        int level = squad.level;
        if (phase == Phase.FIGHT) {
            // Trades cannot change the lineup currently being watched.
            if (!squad.trade(cmd)) return false;
        } else {
            squad.act(cmd, round);
        }
        boolean standingsChanged = ready != squad.ready || level != squad.level;
        // Compare with the last preview before Room sends the actor's immediate reply.
        boolean boardChanged = phase == Phase.PLAN && !squad.previewCurrent();
        if (standingsChanged || boardChanged) {
            for (int viewer = 0; viewer < seats.length; viewer++) {
                boolean visible = watching[viewer] < 0 ? standingsChanged : boardChanged && watching[viewer] == index;
                if (viewer != index && !seats[viewer].bot && visible) {
                    pendingViews.set(viewer);
                }
            }
        }
        return true;
    }

    void takeOver(UUID player) {
        Integer i = humans.remove(player);
        if (i == null) return;
        pendingViews.clear(i);
        watching[i] = -1;
        Squad s = seats[i];
        s.bot = true;
        if (phase == Phase.PLAN && s.rank == 0 && !s.ready) s.planBot(round);
    }

    boolean finished() { return phase == Phase.END; }

    int seatOf(UUID player) { return humans.getOrDefault(player, -1); }

    List<Promotion> promotionsFor(int viewer) {
        int focus = watching[viewer];
        if (focus >= 0) {
            // A merge on the bench or in the next lineup must not reveal a hidden piece.
            if (phase != Phase.PLAN) return List.of();
            return promotions.stream().filter(e -> e.seat() == focus && e.slot() >= 0 && e.slot() < Board.HOME
                    && e.piece().equals(seats[focus].slots[e.slot()])).toList();
        }
        if (seats[viewer].rank >= 2) return List.of();
        return promotions.stream().map(e -> e.seat() == viewer ? e : new Promotion(e.seat(), e.piece(), -1)).toList();
    }

    // Each broadcast owns its two visibility scopes. Never reuse a player's list for a spectator.
    final class Standings {
        private List<Seat> players, spectators;

        private List<Seat> visible(boolean observing) {
            if (observing) {
                if (spectators == null) spectators = snapshot(true);
                return spectators;
            }
            if (players == null) players = snapshot(false);
            return players;
        }

        private List<Seat> snapshot(boolean observing) {
            Seat[] snapshot = new Seat[seats.length];
            for (int i = 0; i < seats.length; i++) {
                Squad s = seats[i];
                snapshot[i] = new Seat(s.name, s.bot, Math.max(0, s.life), observing ? 0 : s.level,
                        s.rank, !observing && s.ready);
            }
            return List.of(snapshot);
        }
    }

    Standings standings() { return new Standings(); }

    View view(UUID player) {
        return view(player, standings());
    }

    View view(UUID player, Standings standings) {
        int me = humans.get(player);
        boolean observing = watching[me] >= 0;
        int focus = observing ? watching[me] : me;
        Squad s = seats[focus];
        Battle fight = current[focus];
        int other = opponents[focus];
        boolean echo = other >= 0 && opponents[other] != focus;
        Piece[] slots = s.slots;
        if (fight != null && (phase == Phase.FIGHT || phase == Phase.RESULT)) {
            // The bench stays live, but both sides see this round's bonds through settlement.
            slots = slots.clone();
            System.arraycopy(lineups[focus], 0, slots, 0, Board.HOME);
        }
        if (observing) {
            if (slots == s.slots) slots = slots.clone();
            Arrays.fill(slots, Board.HOME, slots.length, null);
        }
        return new View(phase, round, (ticks + 19) / 20, me, other, echo, observing ? 0 : s.coins, observing ? 0 : s.xp,
                !observing && s.lock, observing ? new Form[Board.SHOP_SIZE] : s.shop, slots, standings.visible(observing),
                phase == Phase.PLAN ? s.preview() : fight == null ? List.of() : fight.view(focus),
                seats[me].notice, observing ? List.of() : s.offers, observing ? List.of() : List.copyOf(s.cards),
                observing ? 0 : s.freeRolls,
                observing ? new int[Board.SHOP_SIZE] : s.shopHints(), observing ? 0 : s.saleBonus(),
                !observing && phase == Phase.FIGHT ? s.occupiedCells() : 0, watching[me],
                settings.stepTicks(), settings.battleSeconds(catalog.rules));
    }
}
