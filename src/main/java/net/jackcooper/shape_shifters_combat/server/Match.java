package net.jackcooper.shape_shifters_combat.server;

import java.util.ArrayList;
import java.util.Arrays;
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
import net.jackcooper.shape_shifters_combat.game.Piece;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

final class Match {
    private static final String[] NAMES = {ShapeShiftersCombat.MASTER_KEY, "shape_shifters_combat.bot.stardust", "shape_shifters_combat.bot.tundra",
            "shape_shifters_combat.bot.tidecaller", "shape_shifters_combat.bot.redsand", "shape_shifters_combat.bot.moonrise",
            "shape_shifters_combat.bot.cedar"};
    private final Squad[] seats = new Squad[8];
    private final Map<UUID, Integer> humans = new HashMap<>();
    final List<Promotion> promotions = new ArrayList<>();
    private final List<Battle> battles = new ArrayList<>();
    private final Battle[] current = new Battle[8];
    private final Piece[][] lineups = new Piece[8][Board.HOME];
    private final int[] opponents = new int[8];
    private final Random random = new Random();
    private final Random combatRandom = new Random();
    private Phase phase = Phase.PLAN;
    private int round = 1, ticks, alive = 8;
    final Catalog catalog;

    Match(List<ServerPlayerEntity> players, Catalog catalog) {
        this(players.stream().map(p -> p.getGameProfile().getName()).toList(), players.stream().map(ServerPlayerEntity::getUuid).toList(), catalog);
    }

    Match(List<String> names, List<UUID> ids, Catalog catalog) {
        this.catalog = catalog;
        ticks = catalog.rules.firstPlanTicks;
        for (int i = 0; i < seats.length; i++) {
            boolean bot = i >= names.size();
            if (!bot) humans.put(ids.get(i), i);
            int seat = i;
            seats[i] = new Squad(catalog, bot ? NAMES[i - names.size()] : names.get(i), bot, random,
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
        if (round > 1) {
            Collections.shuffle(order, random);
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
                if (ticks > 0 && Arrays.stream(seats).anyMatch(s -> s.rank == 0 && !s.ready)) return ticks % 20 == 0;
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
                    Battle battle = new Battle(seats, i, other, echo);
                    battles.add(battle);
                    current[i] = battle;
                    if (!echo) current[other] = battle;
                }
                phase = Phase.FIGHT;
                ticks = catalog.rules.battleSeconds * 20;
                for (Squad seat : seats) seat.notice = Text.empty();
                if (battles.stream().allMatch(Battle::done)) resolve();
            }
            case FIGHT -> {
                if (ticks % Battle.TICKS != 0) return false;
                for (Battle fight : battles) fight.step(combatRandom);
                if (battles.stream().allMatch(Battle::done)) resolve();
            }
            case RESULT -> {
                if (ticks > 0) return ticks % 20 == 0;
                if (alive <= 1 || Arrays.stream(seats).noneMatch(s -> !s.bot && s.rank == 0)) {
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
                ticks = catalog.rules.planTicks;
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
        phase = Phase.RESULT;
        ticks = catalog.rules.resultTicks;
    }

    boolean command(UUID player, Command cmd) {
        Integer index = humans.get(player);
        if (index == null || seats[index].rank != 0) return false;
        if (phase == Phase.FIGHT) return seats[index].trade(cmd);
        if (phase != Phase.PLAN) return false;
        seats[index].act(cmd, round);
        return true;
    }

    void takeOver(UUID player) {
        Integer i = humans.remove(player);
        if (i == null) return;
        Squad s = seats[i];
        s.bot = true;
        if (phase == Phase.PLAN && s.rank == 0 && !s.ready) s.planBot(round);
    }

    boolean finished() { return phase == Phase.END; }

    int seatOf(UUID player) { return humans.getOrDefault(player, -1); }

    View view(UUID player) {
        int me = humans.get(player);
        Squad s = seats[me];
        List<Seat> standings = new ArrayList<>();
        for (Squad other : seats) {
            standings.add(new Seat(other.name, other.bot, Math.max(0, other.life), other.level, other.rank, other.ready));
        }
        Battle fight = current[me];
        int other = opponents[me];
        boolean echo = other >= 0 && opponents[other] != me;
        Piece[] slots = s.slots;
        if (phase == Phase.FIGHT && fight != null) {
            // Keep the live bench visible, but count bonds on the lineup that entered battle.
            slots = slots.clone();
            System.arraycopy(lineups[me], 0, slots, 0, Board.HOME);
        }
        return new View(phase, round, (ticks + 19) / 20, me, other, echo, s.coins, s.xp,
                s.lock, s.shop, slots, standings,
                phase == Phase.PLAN ? Battle.preview(s) : fight == null ? List.of() : fight.view(me),
                s.notice, s.offers, List.copyOf(s.cards), s.freeRolls, s.shopHints(), s.saleBonus(),
                phase == Phase.FIGHT ? s.occupiedCells() : 0);
    }
}
