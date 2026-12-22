package net.jackcooper.shape_shifters_combat.server;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.jackcooper.shape_shifters_combat.Wire.Unit;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.jackcooper.shape_shifters_combat.game.Card;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.jackcooper.shape_shifters_combat.game.Piece;

final class Battle {
    static final int TICKS = Board.STEP_TICKS;
    static final int STEPS = Board.FIGHT_SECONDS * 20 / TICKS;
    final int left, right;
    final boolean echo;
    private final List<Fighter> fighters = new ArrayList<>();
    private final Fighter[] grid = new Fighter[Board.SIZE];
    private int steps, tick;

    Battle(Squad[] table, int left, int right, boolean echo) {
        this.left = left;
        this.right = right;
        this.echo = echo;
        put(table[left], false);
        put(table[right], true);
    }

    // Planning snapshots must never contain the opponent's units, even for a mirrored pairing.
    static List<Unit> preview(Squad team) {
        List<Unit> units = new ArrayList<>(team.level);
        Map<Bond, Integer> counts = Bond.count(team.slots);
        for (int cell = 0; cell < Board.HOME; cell++) {
            Piece p = team.slots[cell];
            if (p == null) continue;
            Fighter f = new Fighter(units.size(), false, p, cell, counts, team.cards);
            units.add(new Unit(f.id, false, p, cell, f.hp, f.max, -1, false, 0,
                    0, 0, false, f.hits, f.goal, List.of(), 0, 0, -1));
        }
        return units;
    }

    private void put(Squad team, boolean far) {
        Map<Bond, Integer> counts = Bond.count(team.slots);
        for (int i = 0; i < Board.HOME; i++) {
            Piece p = team.slots[i];
            if (p == null) continue;
            Fighter f = new Fighter(fighters.size(), far, p, far ? Board.mirror(i) : i, counts, team.cards);
            grid[f.cell] = f;
            fighters.add(f);
        }
    }

    private static final class Fighter {
        final int id, max, power, clanTier, roleTier;
        final Piece piece;
        final Form form;
        final boolean far;
        final List<Card> cards;
        int cell, hp, wait, hits, stun, nextBind, recovered;
        int headingX, headingRow;
        int ringStart, ringEnd, nextPulse;
        int burningUntil, nextBurn;
        Fighter igniter;
        Fighter taunter;
        int tauntEnd;
        int[] trajectory;
        int pending;
        boolean summoned, healing;
        final int goal;
        int aim = -1;
        boolean skill;

        Fighter(int id, boolean far, Piece piece, int cell, Map<Bond, Integer> counts, List<Card> cards) {
            this.id = id;
            this.far = far;
            this.piece = piece;
            this.form = piece.form();
            this.cell = cell;
            this.cards = cards;
            headingRow = far ? -1 : 1;
            clanTier = form.summon() ? 0 : Math.min(2, counts.get(form.clan) / 2);
            roleTier = form.summon() ? 0 : Math.min(2, counts.get(form.role) / 2);
            goal = form.summon() ? 0 : Math.max(2, form.charge() - bonus(Bond.ARC));
            hits = form.reach == Form.Reach.MELEE && cards.contains(Card.SPARK) ? 1 : 0;
            int vitality = (cards.contains(Card.BARK) ? 9 : 0) + (cards.contains(Card.ROOT) ? 5 : 0);
            int attack = (cards.contains(Card.FANG) ? 7 : 0) + (cards.contains(Card.BANISH) ? 5 : 0);
            hp = max = piece.hp() * (100 + bonus(Bond.GROVE) * 20 + vitality) / 100;
            power = piece.power() * (100 + bonus(Bond.HUNT) * 20 + attack) / 100;
        }

        int bonus(Bond bond) { return form.clan == bond ? clanTier : form.role == bond ? roleTier : 0; }
        Fighter forcedTarget(int tick) {
            return taunter != null && hp > 0 && tick < tauntEnd && taunter.hp > 0 ? taunter : null;
        }
        void face(int from, int to) {
            headingX = Board.x(to) - Board.x(from);
            headingRow = Board.row(to) - Board.row(from);
        }
        void heal(int amount) {
            if (hp <= 0) return;
            // Damage and healing can cancel each other in a single snapshot.
            int restored = Math.min(max - hp, amount);
            recovered += restored;
            hp += restored;
        }
    }

    void step(Random random) {
        for (Fighter f : fighters) {
            f.aim = -1;
            f.recovered = 0;
            f.skill = f.healing = false;
            f.trajectory = null;
        }
        if (done()) return;
        steps++;
        // Durations expressed in seconds stay on the server clock, independent of action speed.
        for (int i = 0; i < TICKS; i++) {
            tick++;
            for (Fighter f : fighters) {
                if (f.hp <= 0) continue;
                if (tick < f.ringEnd && tick == f.nextPulse) pulse(f);
                if (tick <= f.burningUntil && tick == f.nextBurn && f.igniter != null) {
                    damage(f.igniter, f, Math.max(1, f.igniter.power / 5));
                    f.nextBurn += 20;
                }
            }
        }
        if (survivors(false) == 0 || survivors(true) == 0) return;
        List<Fighter> order = new ArrayList<>(fighters);
        Collections.shuffle(order, random);
        for (Fighter f : order) {
            if (f.hp == 0) continue;
            if (f.pending > 0) callPair(f);
            if (f.stun > 0) { f.stun--; continue; }
            if (f.wait > 0) { f.wait--; continue; }
            Fighter forced = f.forcedTarget(tick);
            Fighter target = forced != null ? forced : nearest(f, f.cell);
            if (target == null) break;
            if (f.form == Form.SPIRIT && f.hits + 1 >= f.goal && blink(f, forced)) continue;
            if (forced == null && f.form == Form.ALLAY && healAlly(f)) continue;
            if (Board.distance(f.cell, target.cell) <= f.form.range) attack(f, target);
            else advance(f, forced);
        }
    }

    private Fighter nearest(Fighter f, int cell) {
        int best = Integer.MAX_VALUE;
        Fighter target = null;
        for (Fighter other : fighters) {
            if (f.far == other.far || other.hp == 0) continue;
            int score = Board.distance(cell, other.cell) * 1000 + other.hp * 100 / other.max;
            if (score < best) { best = score; target = other; }
        }
        return target;
    }

    // Search for a free firing position, so frontliners can walk around a blocked ally.
    private void advance(Fighter f, Fighter forced) {
        int[] first = new int[Board.SIZE];
        Arrays.fill(first, -1);
        Deque<Integer> queue = new ArrayDeque<>();
        queue.add(f.cell);
        while (!queue.isEmpty()) {
            int at = queue.remove();
            for (int next : Board.NEIGHBORS[at]) {
                if (grid[next] != null || first[next] >= 0) continue;
                first[next] = at == f.cell ? next : first[at];
                Fighter target = forced != null ? forced : nearest(f, next);
                if (target != null && Board.distance(next, target.cell) <= f.form.range) {
                    grid[f.cell] = null;
                    f.face(f.cell, first[next]);
                    f.cell = first[next];
                    grid[f.cell] = f;
                    return;
                }
                queue.add(next);
            }
        }
    }

    private Fighter weakest(Fighter f) {
        Fighter low = f;
        for (Fighter other : fighters) {
            if (other.far == f.far && other.hp > 0 && other.hp * low.max < low.hp * other.max) low = other;
        }
        return low;
    }

    private int damage(Fighter from, Fighter target, int amount) {
        if (target.hp <= 0) return 0;
        int percent = 100;
        if (target.form.summon() && from.cards.contains(Card.BANISH)) percent += 50;
        if (target.hp * 2 < target.max && from.cards.contains(Card.FINISH)) percent += 18;
        int dealt = Math.min(target.hp, amount * percent * (100 - 15 * target.bonus(Bond.WARD)) / 10000);
        target.hp -= dealt;
        if (target.hp == 0) {
            grid[target.cell] = null;
            if (from.hp > 0 && from.ringEnd > tick) {
                from.ringEnd = Math.min(from.ringStart + 100, from.ringEnd + 20);
            }
        }
        return dealt;
    }

    private void ignite(Fighter from, Fighter target, int duration) {
        if (target.hp == 0) return;
        if (tick >= target.burningUntil) target.nextBurn = tick + 20;
        if (tick + duration >= target.burningUntil) {
            target.igniter = from;
            target.burningUntil = tick + duration;
        }
    }

    private void pulse(Fighter f) {
        for (int cell : Board.NEIGHBORS[f.cell]) {
            Fighter enemy = grid[cell];
            if (enemy == null || enemy.far == f.far) continue;
            damage(f, enemy, f.power * 2 / 5);
            ignite(f, enemy, 60);
        }
        f.nextPulse = tick + 10;
    }

    private void beginAction(Fighter f, int cell, boolean canCast) {
        f.aim = cell;
        f.face(f.cell, cell);
        f.wait = 2;
        if (f.summoned || f.goal == 0 || tick < f.ringEnd) return;
        if (!canCast && f.hits + 1 >= f.goal) return;
        if (++f.hits >= f.goal) {
            f.hits = 0;
            f.skill = true;
            if (f.cards.contains(Card.SPRING)) f.heal(f.max * 12 / 100);
        }
    }

    private boolean healAlly(Fighter f) {
        Fighter ally = null;
        for (Fighter other : fighters) {
            if (other == f || other.far != f.far || other.hp <= 0 || other.hp == other.max
                    || Board.distance(f.cell, other.cell) > f.form.range) continue;
            if (ally == null || other.hp * ally.max < ally.hp * other.max) ally = other;
        }
        if (ally == null) return false;
        beginAction(f, ally.cell, true);
        f.healing = true;
        ally.heal(f.power * (f.skill ? 260 : 100) / 100);
        if (f.bonus(Bond.SONG) > 0) weakest(f).heal(f.power * 40 * f.roleTier / 100);
        return true;
    }

    // The target's latest move or attack sets its facing. Prefer the free neighboring
    // cell opposite that vector, falling back to a flank at a wall or in a crowd.
    private boolean blink(Fighter f, Fighter forced) {
        Fighter victim = null;
        for (Fighter other : fighters) {
            if (forced != null && other != forced) continue;
            if (other.far == f.far || other.hp <= 0 || Board.distance(f.cell, other.cell) > 4) continue;
            if (victim == null || other.hp < victim.hp || other.hp == victim.hp
                    && Board.distance(f.cell, other.cell) < Board.distance(f.cell, victim.cell)) victim = other;
        }
        if (victim == null) return false;
        int best = -1, score = Integer.MAX_VALUE;
        for (int cell : Board.NEIGHBORS[victim.cell]) {
            if (grid[cell] != null && grid[cell] != f) continue;
            int dx = Board.x(cell) - Board.x(victim.cell);
            int dr = Board.row(cell) - Board.row(victim.cell);
            int facing = dx * victim.headingX + 3 * dr * victim.headingRow;
            int value = 10 * facing + (cell == f.cell ? 1 : 0);
            if (value < score) { score = value; best = cell; }
        }
        if (best < 0) return false;
        grid[f.cell] = null;
        f.cell = best;
        grid[best] = f;
        beginAction(f, victim.cell, true);
        damage(f, victim, f.power * 5 / 2);
        return true;
    }

    // Summons are battle-only actors. A crowded board defers a missing spawn instead
    // of putting two actors on one hex. Stable append-only ids keep both clients aligned.
    private void callPair(Fighter owner) {
        Form form = owner.form == Form.WOLF ? Form.WOLF_PUP : Form.VEX;
        while (owner.pending > 0) {
            int best = -1, cost = Integer.MAX_VALUE;
            for (int i = 0; i < grid.length; i++) {
                if (grid[i] != null) continue;
                int d = Board.distance(owner.cell, i);
                if (d > 2) continue;
                int score = d * 16 + (owner.aim < 0 ? 0 : Board.distance(owner.aim, i));
                if (score < cost) { best = i; cost = score; }
            }
            if (best < 0) return;
            Fighter summon = new Fighter(fighters.size(), owner.far, new Piece(form, owner.piece.stars()),
                    best, Map.of(), List.of());
            fighters.add(summon);
            grid[best] = summon;
            owner.pending--;
        }
    }

    private void fireball(Fighter f, Fighter target) {
        // Scale Red's 12-block penetration / 18-block flight to two / three board cells.
        int[] path = Board.line(f.cell, target.cell, f.form.range);
        f.trajectory = path;
        int end = path[path.length - 1];
        f.aim = end;
        // Cone, pierce, chain and explosion may cover the same hex. Resolve its strongest
        // impact once, then apply a single burn, regardless of collection or attack order.
        int[] impact = new int[Board.SIZE];
        for (int cell : Board.NEIGHBORS[f.cell]) {
            Fighter near = grid[cell];
            if (near == null || near.far == f.far) continue;
            int dot = Board.dot(f.cell, cell, target.cell);
            if (dot > 0 && dot * dot > Board.dot(f.cell, target.cell, target.cell)) impact[cell] = 75;
        }
        for (int i = 0; i < Math.min(2, path.length); i++) {
            Fighter pierced = grid[path[i]];
            if (pierced == null || pierced.far == f.far) continue;
            impact[path[i]] = 160;
            for (int next : Board.NEIGHBORS[path[i]]) {
                impact[next] = Math.max(impact[next], 45);
            }
        }
        impact[end] = 160;
        for (int next : Board.NEIGHBORS[end]) impact[next] = Math.max(impact[next], 55);
        for (Fighter foe : fighters) {
            if (foe.far == f.far || foe.hp <= 0) continue;
            int damage = impact[foe.cell];
            if (damage == 0) continue;
            damage(f, foe, f.power * damage / 100);
            ignite(f, foe, damage == 160 ? 80 : 40);
        }
    }

    private void attack(Fighter f, Fighter t) {
        // If every hex around the weakest enemy is blocked, keep the charge and swing here.
        beginAction(f, t.cell, f.form != Form.SPIRIT);
        int power = f.power;
        if (f.skill && f.form == Form.SP_FOX) {
            f.ringStart = tick;
            f.ringEnd = tick + 60;
        }
        if (f.skill && f.form == Form.RED) {
            fireball(f, t);
            damage(f, t, power * 80 * f.bonus(Bond.DAWN) / 100);
            return;
        }
        // The wave replaces this swing. Its central hit must not receive a second basic attack.
        int total = damage(f, t, f.skill && f.form.skill == Form.Skill.TAUNT ? power * 290 / 100 : power);
        if (f.form == Form.RED) ignite(f, t, 40);
        f.heal(f.max * 4 * f.bonus(Bond.TIDE) / 100 + total * 22 * f.bonus(Bond.DUSK) / 100);
        if (f.bonus(Bond.SONG) > 0) weakest(f).heal(power * 40 * f.roleTier / 100);
        if (!f.skill) return;
        switch (f.form.skill) {
            case GUARD -> f.heal(f.max * 24 / 100);
            case TAUNT -> {
                for (Fighter enemy : fighters) {
                    if (enemy.hp <= 0 || enemy.far == f.far || Board.distance(t.cell, enemy.cell) > 1) continue;
                    if (enemy != t) damage(f, enemy, power * 290 / 100);
                    if (enemy.hp > 0) {
                        enemy.taunter = f;
                        enemy.tauntEnd = tick + Board.TAUNT_TICKS;
                    }
                }
            }
            case CLAW -> damage(f, t, power * 2);
            case DRAIN -> f.heal(damage(f, t, power));
            case FLARE -> {
                for (Fighter other : fighters) {
                    if (other.far != f.far && Board.distance(other.cell, t.cell) <= 1) {
                        damage(f, other, power * (other == t ? 105 : 55) / 100);
                    }
                }
            }
            case HEAL -> weakest(f).heal(power * 26 / 10);
            case MEND -> f.heal(power * 26 / 10);
            case BIND -> {
                damage(f, t, power * 3 / 4);
                if (t.hp > 0 && tick >= t.nextBind) {
                    t.stun = t.cards.contains(Card.ROOT) ? 1 : 3;
                    t.nextBind = tick + 6 * TICKS;
                }
            }
            case RING -> pulse(f);
            case PACK, CALL_VEX -> {
                f.summoned = true;
                f.pending = 2;
                callPair(f);
            }
            case BASIC, BLINK, FIREBALL -> throw new IllegalStateException("Unexpected skill " + f.form);
        }
        damage(f, t, power * 80 * f.bonus(Bond.DAWN) / 100);
    }

    int survivors(boolean far) {
        int count = 0;
        for (Fighter f : fighters) if (!f.form.summon() && f.far == far && f.hp > 0) count++;
        return count;
    }

    boolean done() { return steps >= STEPS || survivors(false) == 0 || survivors(true) == 0; }

    int winner() {
        int comparison = Integer.compare(survivors(false), survivors(true));
        if (comparison == 0) {
            int balance = 0;
            for (Fighter f : fighters) if (!f.form.summon()) balance += (f.far ? -1 : 1) * f.hp * 10000 / f.max;
            comparison = Integer.signum(balance);
        }
        return comparison == 0 ? -1 : comparison > 0 ? left : right;
    }

    List<Unit> view(int owner) {
        List<Unit> units = new ArrayList<>();
        boolean flip = owner == right;
        boolean ended = done();
        for (Fighter f : fighters) {
            int cell = flip ? Board.mirror(f.cell) : f.cell;
            int aim = flip && f.aim >= 0 ? Board.mirror(f.aim) : f.aim;
            List<Integer> path = List.of();
            if (f.trajectory != null) {
                path = new ArrayList<>(f.trajectory.length);
                for (int c : f.trajectory) path.add(flip ? Board.mirror(c) : c);
            }
            Fighter forced = ended ? null : f.forcedTarget(tick);
            units.add(new Unit(f.id, f.far != flip, f.piece, cell, f.hp, f.max, aim, f.skill, f.stun,
                    ended || f.hp == 0 ? 0 : Math.max(0, f.ringEnd - tick),
                    ended || f.hp == 0 ? 0 : Math.max(0, f.burningUntil - tick),
                    f.healing, f.hits, f.summoned ? 0 : f.goal, path, f.recovered,
                    forced == null ? 0 : f.tauntEnd - tick, forced == null ? -1 : forced.id));
        }
        return units;
    }
}
