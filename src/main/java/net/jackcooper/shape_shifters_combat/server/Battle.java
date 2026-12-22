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
                    0, 0, false, f.hits, f.goal, List.of(), 0, 0, -1, 0, 0, 0));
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
        int cell, hp, wait, hits, boundUntil, nextBind, recovered;
        int shield, shieldEnd, markedUntil;
        boolean eclipseUsed, bulwarkUsed, firstStrike = true;
        int headingX, headingRow;
        int ringStart, ringEnd, nextPulse;
        int burningUntil, nextBurn;
        Fighter igniter;
        Fighter taunter;
        int tauntEnd;
        Fighter quarry;
        List<Integer> castCells;
        int summonCenter;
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
            if (form.summon() && cards.contains(Card.BROOD)) {
                vitality += 18;
                attack += 15;
            }
            hp = max = piece.hp() * (100 + bonus(Bond.GROVE) * 20 + vitality) / 100;
            power = piece.power() * (100 + bonus(Bond.HUNT) * 20 + attack) / 100;
            if (form.range == 1 && cards.contains(Card.VANGUARD)) {
                shield = max * 12 / 100;
                shieldEnd = 100;
            }
        }

        int bonus(Bond bond) { return form.clan == bond ? clanTier : form.role == bond ? roleTier : 0; }
        Fighter forcedTarget(int tick) {
            return taunter != null && hp > 0 && tick < tauntEnd && taunter.hp > 0 ? taunter : null;
        }
        void face(int from, int to) {
            headingX = Board.x(to) - Board.x(from);
            headingRow = Board.row(to) - Board.row(from);
        }
        void trace(int cell) {
            if (castCells == null) castCells = new ArrayList<>(3);
            castCells.add(cell);
        }
        int heal(int amount) {
            if (hp <= 0) return 0;
            if (amount > 0 && cards.contains(Card.MEDIC)) amount = amount * 120 / 100;
            // Damage and healing can cancel each other in a single snapshot.
            int restored = Math.min(max - hp, amount);
            recovered += restored;
            hp += restored;
            return amount - restored;
        }
    }

    void step(Random random) {
        for (Fighter f : fighters) {
            f.aim = -1;
            f.recovered = 0;
            f.skill = f.healing = false;
            f.castCells = null;
        }
        if (done()) return;
        steps++;
        // Durations expressed in seconds stay on the server clock, independent of action speed.
        for (int i = 0; i < TICKS; i++) {
            tick++;
            for (Fighter f : fighters) {
                if (f.hp <= 0) continue;
                if (f.shield > 0 && tick >= f.shieldEnd) f.shield = 0;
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
            if (tick < f.boundUntil) continue;
            if (f.wait > 0) { f.wait--; continue; }
            Fighter forced = f.forcedTarget(tick);
            if (forced == null && f.form == Form.WOLF_PUP && f.quarry != null && f.quarry.hp > 0) forced = f.quarry;
            boolean charged = f.goal > 0 && !f.summoned && f.hits + 1 >= f.goal;
            boolean foxfire = f.form == Form.RED && charged;
            Fighter target = forced != null ? forced : selectEnemy(f, f.cell, foxfire);
            if (target == null) break;
            if (charged && f.form == Form.SPIRIT && blink(f, forced)) continue;
            if (charged && f.form == Form.JUMPER && forced == null && leap(f)) continue;
            if (forced == null && f.form == Form.ALLAY && healAlly(f)) continue;
            if (foxfire || Board.distance(f.cell, target.cell) <= f.form.range) attack(f, target);
            else advance(f, forced);
        }
    }

    private Fighter selectEnemy(Fighter f, int cell, boolean farthest) {
        int best = Integer.MAX_VALUE;
        Fighter target = null;
        for (Fighter other : fighters) {
            if (f.far == other.far || other.hp == 0) continue;
            // Both targeting modes break distance ties by the lowest remaining health ratio.
            int distance = Board.distance(cell, other.cell);
            int score = (farthest ? -distance : distance) * 1000 + other.hp * 100 / other.max;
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
                Fighter target = forced != null ? forced : selectEnemy(f, next, false);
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
        return lowestAlly(f, Board.SIZE, null, false);
    }

    // Shields last three seconds. Reapplying takes the stronger value, never their sum.
    private void shield(Fighter target, int amount) {
        if (target.hp <= 0 || amount <= 0) return;
        target.shield = Math.max(target.shield, amount);
        target.shieldEnd = Math.max(target.shieldEnd, tick + 60);
    }

    private void mark(Fighter target, int duration) {
        if (target.hp > 0) target.markedUntil = Math.max(target.markedUntil, tick + duration);
    }

    // The three-second immunity window also lets allies follow up once the root ends.
    private void bind(Fighter target, int duration) {
        if (target.hp <= 0 || tick < target.nextBind) return;
        int reduction = target.cards.contains(Card.ROOT) ? 20 : 0;
        if (duration <= reduction) return;
        target.boundUntil = tick + duration - reduction;
        target.nextBind = tick + 60;
    }

    private int damage(Fighter from, Fighter target, int amount) {
        if (target.hp <= 0) return 0;
        int percent = 100;
        if (tick < target.markedUntil) percent += 20;
        if (from.form.range > 1 && from.cards.contains(Card.LONGBOW) && Board.distance(from.cell, target.cell) >= 3)
            percent += 14;
        if (tick >= 200 && from.cards.contains(Card.ENDURANCE)) percent += 12;
        if ((tick < target.markedUntil || tick < target.nextBind) && from.cards.contains(Card.HUNTSMAN))
            percent += 20;
        if (target.form.summon() && from.cards.contains(Card.BANISH)) percent += 50;
        if (target.hp * 2 < target.max && from.cards.contains(Card.FINISH)) percent += 18;
        int incoming = amount * percent * (100 - 15 * target.bonus(Bond.WARD)) / 10000;
        int absorbed = Math.min(target.shield, incoming);
        target.shield -= absorbed;
        int dealt = Math.min(target.hp, incoming - absorbed);
        target.hp -= dealt;
        if (target.form == Form.NOVA && !target.eclipseUsed && target.hp > 0 && target.hp * 2 <= target.max) {
            target.eclipseUsed = true;
            shield(target, target.max * 16 / 100);
        }
        if (!target.bulwarkUsed && target.hp > 0 && target.hp * 5 <= target.max * 2 && target.cards.contains(Card.BULWARK)) {
            target.bulwarkUsed = true;
            shield(target, target.max * 16 / 100);
        }
        if (target.hp == 0) {
            grid[target.cell] = null;
            if (!target.form.summon() && from.cards.contains(Card.RALLY)) from.heal(from.max * 12 / 100);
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
        Fighter ally = lowestAlly(f, f.form.range, f, false);
        if (ally == null || ally.hp == ally.max) return false;
        beginAction(f, ally.cell, true);
        f.healing = true;
        if (f.skill) mend(f, ally);
        else ally.heal(f.power * 120 / 100);
        if (f.bonus(Bond.SONG) > 0) weakest(f).heal(f.power * 40 * f.roleTier / 100);
        return true;
    }

    private void mend(Fighter caster, Fighter ally) {
        int overflow = ally.heal(caster.power * 260 / 100);
        shield(ally, Math.min(overflow, ally.max * 12 / 100));
    }

    // Prefer a jump beside a ranged enemy without displacing a unit. If no landing
    // is available, the regular melee attack and pathfinding still apply.
    private boolean leap(Fighter jumper) {
        Fighter prey = null;
        int landing = -1;
        for (Fighter enemy : fighters) {
            if (enemy.far == jumper.far || enemy.hp == 0 || enemy.form.range == 1
                    || Board.distance(jumper.cell, enemy.cell) > 3) continue;
            if (prey != null && enemy.hp * prey.max >= prey.hp * enemy.max) continue;
            int best = -1;
            for (int cell : Board.NEIGHBORS[enemy.cell]) {
                if (grid[cell] != null && grid[cell] != jumper) continue;
                if (best < 0 || Board.distance(jumper.cell, cell) < Board.distance(jumper.cell, best)) best = cell;
            }
            if (best >= 0) {
                landing = best;
                prey = enemy;
            }
        }
        if (prey == null) return false;
        grid[jumper.cell] = null;
        jumper.cell = landing;
        grid[landing] = jumper;
        attack(jumper, prey);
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
        int center = form == Form.WOLF_PUP ? owner.cell : owner.summonCenter;
        while (owner.pending > 0) {
            int best = -1, cost = Integer.MAX_VALUE;
            for (int i = 0; i < grid.length; i++) {
                if (grid[i] != null) continue;
                int d = Board.distance(center, i);
                if (d > 2) continue;
                int score = d * 16 + Board.distance(owner.quarry.cell, i);
                if (score < cost) { best = i; cost = score; }
            }
            if (best < 0) return;
            Fighter summon = new Fighter(fighters.size(), owner.far, new Piece(form, owner.piece.stars()),
                    best, Map.of(), owner.cards.contains(Card.BROOD) ? List.of(Card.BROOD) : List.of());
            fighters.add(summon);
            if (form == Form.WOLF_PUP) summon.quarry = owner.quarry;
            grid[best] = summon;
            owner.pending--;
        }
    }

    private void fireball(Fighter f, Fighter target) {
        int[] path = Board.line(f.cell, target.cell, Board.distance(f.cell, target.cell));
        // Capture every impact before applying damage. Deaths or movement later in this
        // step must not change the blast origins seen by either viewer.
        List<Integer> hits = new ArrayList<>(path.length);
        int[] impact = new int[Board.SIZE];
        for (int cell : path) {
            Fighter pierced = grid[cell];
            if (pierced == null || pierced.far == f.far) continue;
            hits.add(cell);
            impact[cell] = 160;
            int splash = pierced == target ? 55 : 45;
            for (int next : Board.NEIGHBORS[cell]) {
                impact[next] = Math.max(impact[next], splash);
            }
        }
        f.castCells = hits;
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
        if (f.form.summon()) {
            damage(f, t, f.form == Form.VEX && f.firstStrike ? power * 3 / 2 : power);
            f.firstStrike = false;
            return;
        }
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
        int hitPower = f.skill && f.form.skill == Form.Skill.TAUNT ? power * 110 / 100 : power;
        int total = damage(f, t, hitPower);
        if (f.form == Form.RED) ignite(f, t, 40);
        f.heal(f.max * 4 * f.bonus(Bond.TIDE) / 100 + total * 22 * f.bonus(Bond.DUSK) / 100);
        if (f.bonus(Bond.SONG) > 0) weakest(f).heal(power * 40 * f.roleTier / 100);
        if (!f.skill) return;
        castSkill(f, t, hitPower);
        damage(f, t, power * 80 * f.bonus(Bond.DAWN) / 100);
    }

    private void castSkill(Fighter f, Fighter t, int hitPower) {
        int power = f.power;
        switch (f.form.skill) {
            case BUBBLE -> {
                shield(f, f.max * 18 / 100);
                Fighter ally = lowestAlly(f, 1, f, false);
                if (ally != null) {
                    shield(ally, f.max / 10);
                    f.trace(ally.cell);
                }
            }
            case TAUNT -> {
                for (Fighter enemy : fighters) {
                    if (enemy.hp <= 0 || enemy.far == f.far || Board.distance(t.cell, enemy.cell) > 1) continue;
                    if (enemy != t) damage(f, enemy, hitPower);
                    if (enemy.hp > 0) {
                        enemy.taunter = f;
                        enemy.tauntEnd = tick + Board.TAUNT_TICKS;
                    }
                }
            }
            case POUNCE -> damage(f, t, power * (isolated(t) ? 230 : 130) / 100);
            case SONAR -> {
                damage(f, t, power * 90 / 100);
                mark(t, 60);
            }
            case FLARE -> {
                for (Fighter other : fighters) {
                    if (other.far == f.far || other.hp <= 0 || Board.distance(t.cell, other.cell) > 1) continue;
                    damage(f, other, power * (other == t ? 80 : 35) / 100);
                    ignite(f, other, 40);
                    if (other != t) f.trace(other.cell);
                }
            }
            case MEND -> mend(f, f);
            case SILK -> {
                damage(f, t, power * 75 / 100);
                bind(t, 30);
                t.hits = Math.max(0, t.hits - 1);
            }
            case SNOWBALL -> {
                damage(f, t, power * 60 / 100);
                bind(t, 20);
                Fighter bounce = linkedEnemy(t, 1, null);
                if (bounce != null) {
                    damage(f, bounce, power * 45 / 100);
                    bind(bounce, 20);
                    f.trace(bounce.cell);
                }
            }
            case ROOTS -> {
                int caught = 0;
                for (int cell : Board.NEIGHBORS[f.cell]) {
                    Fighter enemy = grid[cell];
                    if (enemy == null || enemy.far == f.far) continue;
                    damage(f, enemy, power * 65 / 100);
                    bind(enemy, 20);
                    f.trace(cell);
                    caught++;
                }
                f.heal(f.max * (8 + 6 * Math.min(3, caught)) / 100);
            }
            case TRANSFUSE -> {
                int drained = damage(f, t, power * 120 / 100);
                f.heal(drained);
                Fighter ally = lowestAlly(f, Board.SIZE, f, false);
                if (ally != null && drained > 0) {
                    ally.heal(drained * 7 / 10);
                    f.trace(ally.cell);
                }
            }
            case RIPPLE -> {
                Fighter first = weakest(f);
                first.boundUntil = first.burningUntil = 0;
                first.igniter = null;
                first.heal(power * 215 / 100);
                f.trace(first.cell);
                Fighter second = lowestAlly(first, 2, first, false);
                if (second != null) {
                    second.heal(power * 130 / 100);
                    f.trace(second.cell);
                }
            }
            case LEAP -> damage(f, t, power * (tick < t.nextBind ? 200 : 120) / 100);
            case MOONWEB -> {
                boolean spread = tick < t.nextBind;
                damage(f, t, power * 80 / 100);
                bind(t, 30);
                Fighter link = null;
                for (int i = 0; i < 2; i++) {
                    link = linkedEnemy(t, 2, link);
                    if (link == null) break;
                    damage(f, link, power * 65 / 100);
                    if (spread) bind(link, 20);
                    f.trace(link.cell);
                }
            }
            case ECLIPSE -> {
                int bonus = power * 80 / 100 + (f.max - f.hp) * 15 / 100;
                f.heal(damage(f, t, bonus));
            }
            case ICICLES -> {
                for (int cell : Board.line(f.cell, t.cell, f.form.range)) {
                    Fighter enemy = grid[cell];
                    if (enemy == null || enemy.far == f.far) continue;
                    damage(f, enemy, power * (tick < enemy.nextBind ? 180 : 105) / 100);
                    f.trace(cell);
                }
            }
            case CHIME -> {
                Fighter first = lowestAlly(f, Board.SIZE, null, true);
                if (first == null) {
                    f.heal(power * 160 / 100);
                    f.trace(f.cell);
                } else {
                    resonate(f, first);
                    Fighter second = lowestAlly(f, Board.SIZE, first, true);
                    if (second != null) resonate(f, second);
                }
            }
            case PRESSURE -> {
                for (Fighter enemy : fighters) {
                    if (enemy.far == f.far || enemy.hp <= 0 || Board.distance(t.cell, enemy.cell) > 1) continue;
                    int crush = power * 80 / 100 + enemy.max * 8 / 100;
                    damage(f, enemy, Math.min(power * 2, crush));
                    f.trace(enemy.cell);
                }
            }
            case SANDSTORM -> {
                for (Fighter enemy : fighters) {
                    if (enemy.far == f.far || enemy.hp <= 0 || !Board.inFan(f.cell, t.cell, enemy.cell)) continue;
                    enemy.shield = 0;
                    damage(f, enemy, power * (enemy == t ? 150 : 90) / 100);
                    f.trace(enemy.cell);
                }
            }
            case NIGHTMARE -> {
                int stolen = Math.min(2, t.hits);
                t.hits -= stolen;
                int bite = damage(f, t, power * (100 + stolen * 60) / 100);
                f.heal(bite / 2);
            }
            case RING -> {
                int burning = 0;
                for (int cell : Board.NEIGHBORS[f.cell]) {
                    Fighter foe = grid[cell];
                    if (foe != null && foe.far != f.far && foe.burningUntil > tick) burning++;
                }
                shield(f, f.max * 6 * Math.min(3, burning) / 100);
                pulse(f);
            }
            case PACK, CALL_VEX -> {
                f.summoned = true;
                f.pending = 2;
                f.quarry = t;
                f.summonCenter = f.form == Form.WOLF ? f.cell : t.cell;
                if (f.form == Form.WOLF) mark(t, 80);
                callPair(f);
            }
            case PACK_BITE, VEX_STRIKE, BLINK, FIREBALL -> throw new IllegalStateException("Unexpected skill " + f.form);
        }
    }

    private boolean isolated(Fighter target) {
        for (int cell : Board.NEIGHBORS[target.cell]) {
            Fighter neighbor = grid[cell];
            if (neighbor != null && neighbor.far == target.far) return false;
        }
        return true;
    }

    private Fighter lowestAlly(Fighter center, int range, Fighter exclude, boolean teammatesOnly) {
        Fighter low = null;
        for (Fighter other : fighters) {
            if (other == exclude || other.far != center.far || other.hp <= 0) continue;
            if (teammatesOnly && (other == center || other.form.summon())) continue;
            if (Board.distance(center.cell, other.cell) > range) continue;
            if (low == null || other.hp * low.max < low.hp * other.max) low = other;
        }
        return low;
    }

    private Fighter linkedEnemy(Fighter target, int range, Fighter exclude) {
        Fighter nearest = null;
        for (Fighter other : fighters) {
            if (other == target || other == exclude || other.far != target.far || other.hp <= 0) continue;
            int d = Board.distance(target.cell, other.cell);
            if (d > range) continue;
            if (nearest == null || d < Board.distance(target.cell, nearest.cell)
                    || d == Board.distance(target.cell, nearest.cell) && other.hp < nearest.hp) nearest = other;
        }
        return nearest;
    }

    private void resonate(Fighter caster, Fighter ally) {
        ally.heal(caster.power * 160 / 100);
        if (!ally.summoned && ally.goal > 0 && tick >= ally.ringEnd) {
            ally.hits = Math.min(ally.goal - 1, ally.hits + 1);
        }
        caster.trace(ally.cell);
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
            List<Integer> path = f.castCells == null ? List.of() : f.castCells;
            if (flip && !path.isEmpty()) path = path.stream().map(Board::mirror).toList();
            Fighter forced = ended ? null : f.forcedTarget(tick);
            units.add(new Unit(f.id, f.far != flip, f.piece, cell, f.hp, f.max, aim, f.skill, Math.max(0, f.boundUntil - tick) / TICKS,
                    ended || f.hp == 0 ? 0 : Math.max(0, f.ringEnd - tick),
                    ended || f.hp == 0 ? 0 : Math.max(0, f.burningUntil - tick),
                    f.healing, f.hits, f.summoned ? 0 : f.goal, path, f.recovered,
                    forced == null ? 0 : f.tauntEnd - tick, forced == null ? -1 : forced.id,
                    f.hp <= 0 ? 0 : f.shield, Math.max(0, f.markedUntil - tick), Math.max(0, f.nextBind - tick)));
        }
        return units;
    }
}
