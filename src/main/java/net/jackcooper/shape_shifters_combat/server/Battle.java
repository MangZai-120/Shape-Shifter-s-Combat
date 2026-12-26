package net.jackcooper.shape_shifters_combat.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import java.util.Random;
import net.jackcooper.shape_shifters_combat.Wire.Unit;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.jackcooper.shape_shifters_combat.game.Ability;
import net.jackcooper.shape_shifters_combat.game.Effect;
import net.jackcooper.shape_shifters_combat.game.Effect.Event;
import net.jackcooper.shape_shifters_combat.game.Effect.Op;
import net.jackcooper.shape_shifters_combat.game.Form.Skill;
import net.jackcooper.shape_shifters_combat.game.MatchRules;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.jackcooper.shape_shifters_combat.game.Piece;
import net.jackcooper.shape_shifters_combat.game.RoomSettings;

final class Battle {
    static final int TICKS = Board.STEP_TICKS;
    private final MatchRules rules;
    private final int timeLimit;
    private final Set<Effect> leftUses = new HashSet<>(), rightUses = new HashSet<>();
    private int depth, effectBudget;
    private final List<Spawn> spawnQueue = new ArrayList<>();
    final int left, right;
    final boolean echo;
    private final List<Fighter> fighters = new ArrayList<>();
    private final Fighter[] grid = new Fighter[Board.SIZE];
    private final int[] firstStep = new int[Board.SIZE], queue = new int[Board.SIZE];
    private final List<Fighter> blocked = new ArrayList<>();
    private static final Comparator<Fighter> LONGEST_WAIT = Comparator.comparingInt(f -> f.lastAction);
    private int tick;

    Battle(Squad[] table, int left, int right, boolean echo) {
        this(table, left, right, echo, RoomSettings.DEFAULT);
    }

    Battle(Squad[] table, int left, int right, boolean echo, RoomSettings settings) {
        rules = table[left].catalog.rules;
        timeLimit = settings.battleSeconds(rules) * 20 / settings.stepTicks() * TICKS;
        this.left = left;
        this.right = right;
        this.echo = echo;
        put(table[left], false);
        put(table[right], true);
        effectBudget = 512;
        for (Fighter f : fighters) trigger(Event.START, f, null);
        flushSpawns();
    }

    // Planning snapshots must never contain the opponent's units, even for a mirrored pairing.
    static List<Unit> preview(Squad team) {
        List<Unit> units = new ArrayList<>(team.level);
        Map<Bond, Integer> counts = Bond.count(team.slots);
        for (int cell = 0; cell < Board.HOME; cell++) {
            Piece p = team.slots[cell];
            if (p == null) continue;
            Fighter f = new Fighter(units.size(), false, p, cell, counts, team);
            units.add(new Unit(f.id, false, p, cell, f.hp, f.max, -1, false, 0,
                    0, 0, false, f.hits, f.goal, List.of(), 0, 0, -1, 0, 0, 0, 0, false));
        }
        return units;
    }

    private void put(Squad team, boolean far) {
        Map<Bond, Integer> counts = Bond.count(team.slots);
        for (int i = 0; i < Board.HOME; i++) {
            Piece p = team.slots[i];
            if (p == null) continue;
            Fighter f = new Fighter(fighters.size(), far, p, far ? Board.mirror(i) : i, counts, team);
            grid[f.cell] = f;
            fighters.add(f);
        }
    }

    private static final class Fighter {
        final int id, max, power;
        final Piece piece;
        final Form form;
        final boolean far;
        final Squad owner;
        final Ability ability;
        final CombatEffects effects;
        int cell, hp, wait, hits, boundUntil, nextBind, recovered, lastAction;
        int shield, shieldEnd, markedUntil;
        boolean firstStrike = true, exchanged, moved;
        int headingX, headingRow;
        int ringStart, ringEnd, nextPulse;
        int burningUntil, nextBurn;
        Fighter igniter;
        Fighter taunter;
        int tauntEnd, tauntDuration;
        Fighter quarry;
        int pending, summonCenter;
        List<Integer> castCells;
        boolean summoned, healing;
        final int goal;
        int aim = -1;
        boolean skill;

        Fighter(int id, boolean far, Piece piece, int cell, Map<Bond, Integer> counts, Squad owner) {
            this.id = id;
            this.far = far;
            this.piece = piece;
            this.form = piece.form();
            this.cell = cell;
            this.owner = owner;
            ability = form.ability;
            effects = new CombatEffects(owner, form, counts);
            headingRow = far ? -1 : 1;
            goal = form.charge() == 0 ? 0 : Math.max(2, form.charge() - stat(Op.CHARGE_REDUCTION));
            hits = Math.min(Math.max(0, goal - 1), stat(Op.CHARGE));
            hp = max = piece.hp() * (100 + stat(Op.HP_PERCENT)) / 100;
            power = piece.power() * (100 + stat(Op.ATTACK_PERCENT)) / 100;
        }

        int stat(Op op) { return effects.stat(op); }
        int param(String name) { return ability.get(name); }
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
            if (amount > 0) amount = pct(amount, 100 + stat(Op.HEALING_PERCENT));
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
            f.skill = f.healing = f.exchanged = f.moved = false;
            f.castCells = null;
        }
        if (done()) return;
        effectBudget = 512;
        // One action step always advances ten simulation ticks. Room speed controls its real duration.
        for (int i = 0; i < TICKS; i++) {
            tick++;
            for (Fighter f : fighters) {
                if (f.hp <= 0) continue;
                if (f.shield > 0 && tick >= f.shieldEnd) f.shield = 0;
                if (tick < f.ringEnd && tick == f.nextPulse) pulse(f);
                if (rules.burnPercent > 0 && tick <= f.burningUntil && tick == f.nextBurn && f.igniter != null) {
                    damage(f.igniter, f, Math.max(1, pct(f.igniter.power, rules.burnPercent)));
                    f.nextBurn += 20;
                }
            }
        }
        if (!hasFighters(false) || !hasFighters(true)) return;
        List<Fighter> order = new ArrayList<>(fighters);
        flushSpawns();
        Collections.shuffle(order, random);
        for (Fighter f : order) {
            flushSpawns();
            if (f.hp == 0) continue;
            if (f.pending > 0) callPair(f);
            if (tick < f.boundUntil) continue;
            if (f.wait > 0) { f.wait--; continue; }
            Fighter forced = f.forcedTarget(tick);
            if (forced == null && f.form.skill == Skill.PACK_BITE && f.quarry != null && f.quarry.hp > 0) forced = f.quarry;
            boolean charged = f.goal > 0 && !f.summoned && f.hits + 1 >= f.goal;
            boolean foxfire = f.form.skill == Skill.FIREBALL && charged;
            Fighter target = forced != null ? forced : selectEnemy(f, f.cell, foxfire);
            if (target == null) break;
            // Preserve a swap's landing cells for this snapshot, without disabling attacks in range.
            if (!f.exchanged && charged && f.form.skill == Skill.BLINK && blink(f, forced)) continue;
            if (!f.exchanged && charged && f.form.skill == Skill.LEAP && forced == null && leap(f)) continue;
            if (forced == null && f.form.skill == Skill.MEND && healAlly(f)) continue;
            if (foxfire || Board.distance(f.cell, target.cell) <= f.form.range) attack(f, target);
            else if (!f.exchanged) advance(f, target, forced);
        }
        flushSpawns();
        // Resolve contested handoffs after normal moves, without changing attack initiative.
        if (!blocked.isEmpty()) {
            blocked.sort(LONGEST_WAIT);
            for (Fighter f : blocked) rotate(f);
            blocked.clear();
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

    private void advance(Fighter f, Fighter target, Fighter forced) {
        int next = approach(f, target, forced);
        // A pup prefers its quarry but can fight through a screen. A taunt is compulsory.
        if (next < 0 && forced != null && f.forcedTarget(tick) == null) {
            Fighter other = selectEnemy(f, f.cell, false);
            if (Board.distance(f.cell, other.cell) <= f.form.range) {
                attack(f, other);
                return;
            }
            next = approach(f, other, null);
        }
        if (next < 0) {
            blocked.add(f);
            return;
        }
        move(f, next);
    }

    private void move(Fighter f, int next) {
        int from = f.cell;
        Fighter ally = grid[next];
        grid[from] = ally;
        if (ally != null) {
            ally.cell = from;
            ally.moved = true;
        }
        f.face(from, next);
        f.cell = next;
        f.moved = true;
        grid[next] = f;
    }

    // Keep a reachable staging square even when every attack hex is occupied.
    private int approach(Fighter f, Fighter target, Fighter forced) {
        int closest = Board.distance(f.cell, target.cell);
        int staging = -1;
        Arrays.fill(firstStep, -1);
        queue[0] = f.cell;
        int size = 1;
        for (int i = 0; i < size; i++) {
            int at = queue[i];
            for (int next : Board.NEIGHBORS[at]) {
                if (grid[next] != null || firstStep[next] >= 0) continue;
                firstStep[next] = at == f.cell ? next : firstStep[at];
                Fighter enemy = forced != null ? forced : selectEnemy(f, next, false);
                int distance = Board.distance(next, enemy.cell);
                if (distance <= f.form.range) return firstStep[next];
                if (distance < closest) {
                    closest = distance;
                    staging = firstStep[next];
                }
                queue[size++] = next;
            }
        }

        return staging;
    }

    private void rotate(Fighter f) {
        if (f.hp <= 0 || f.exchanged || f.moved || tick < f.boundUntil) return;
        Fighter forced = f.forcedTarget(tick);
        Fighter target = forced != null ? forced : selectEnemy(f, f.cell, false);
        if (target == null) return;
        int distance = Board.distance(f.cell, target.cell);
        if (distance <= f.form.range) return;
        for (int next : Board.NEIGHBORS[f.cell]) {
            Fighter ally = grid[next];
            if (ally == null || ally.far != f.far || ally.exchanged || ally.moved || ally.aim >= 0
                    || tick < ally.boundUntil || ally.forcedTarget(tick) != null) continue;
            Fighter enemy = forced != null ? forced : selectEnemy(f, next, false);
            if (Board.distance(next, enemy.cell) >= distance) continue;
            if (ally.wait == 0) {
                boolean canCover = ally.form.range > f.form.range && Board.distance(f.cell, enemy.cell) <= ally.form.range;
                boolean waiting = ally.lastAction > f.lastAction
                        && Board.distance(next, selectEnemy(ally, next, false).cell) > ally.form.range;
                if (!canCover && !waiting) continue;
            }
            move(f, next);
            return;
        }
    }

    private Fighter weakest(Fighter f) {
        return lowestAlly(f, Board.SIZE, null, false);
    }

    private void healWithSong(Fighter singer) {
        int percent = singer.stat(Op.SONG_PERCENT);
        if (percent <= 0) return;
        // A hurt effect can defeat the last ally during the triggering attack.
        Fighter ally = weakest(singer);
        if (ally != null) ally.heal(pct(singer.power, percent));
    }

    // Reapplying a shield keeps the stronger value and the latest expiry.
    private void shield(Fighter target, int amount) {
        shield(target, amount, rules.shieldTicks);
    }

    private void shield(Fighter target, int amount, int duration) {
        if (target.hp <= 0 || amount <= 0) return;
        target.shield = Math.max(target.shield, amount);
        target.shieldEnd = Math.max(target.shieldEnd, tick + duration);
    }

    private void mark(Fighter target, int duration) {
        if (target.hp > 0) target.markedUntil = Math.max(target.markedUntil, tick + duration);
    }

    // The three-second immunity window also lets allies follow up once the root ends.
    private void bind(Fighter target, int duration) {
        if (target.hp <= 0 || tick < target.nextBind) return;
        int reduction = target.stat(Op.ROOT_REDUCTION_TICKS);
        if (duration <= reduction) return;
        target.boundUntil = tick + duration - reduction;
        target.nextBind = tick + rules.rootImmunityTicks;
    }

    private int damage(Fighter from, Fighter target, int amount) {
        if (target.hp <= 0) return 0;
        int percent = 100 + (tick < target.markedUntil ? rules.exposedPercent : 0);
        for (Effect e : from.effects.on(Event.DAMAGE)) {
            if (matches(e, from, target)) for (var a : e.actions) percent += a.amount();
        }
        int incoming = (int) Math.min(Integer.MAX_VALUE, (long) amount * percent
                * (100 - Math.min(90, target.stat(Op.ARMOR_PERCENT))) / 10000);
        int absorbed = Math.min(target.shield, incoming);
        target.shield -= absorbed;
        int dealt = Math.min(target.hp, incoming - absorbed);
        target.hp -= dealt;
        if (target.hp == 0) {
            grid[target.cell] = null;
            trigger(Event.KILL, from, target);
            if (from.hp > 0 && from.ringEnd > tick) {
                from.ringEnd = Math.min(from.ringStart + from.param("max_ticks"), from.ringEnd + from.param("extend_ticks"));
            }
        } else if (dealt > 0) trigger(Event.HURT, target, from);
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
            damage(f, enemy, pct(f.power, f.param("damage")));
            ignite(f, enemy, f.param("burn_ticks"));
        }
        f.nextPulse = tick + f.param("pulse_ticks");
    }

    private void beginAction(Fighter f, int cell, boolean canCast) {
        f.lastAction = tick;
        f.aim = cell;
        f.face(f.cell, cell);
        f.wait = f.form.attackIntervalSteps - 1;
        if (f.summoned || f.goal == 0 || tick < f.ringEnd) return;
        if (!canCast && f.hits + 1 >= f.goal) return;
        if (++f.hits >= f.goal) {
            f.hits = 0;
            f.skill = true;
            trigger(Event.CAST, f, grid[cell]);
        }
    }

    private boolean healAlly(Fighter f) {
        Fighter ally = lowestAlly(f, f.form.range, f, false);
        if (ally == null || ally.hp == ally.max) return false;
        beginAction(f, ally.cell, true);
        f.healing = true;
        trigger(Event.ATTACK, f, ally);
        if (f.skill) mend(f, ally);
        else ally.heal(pct(f.power, f.param("normal")));
        healWithSong(f);
        return true;
    }

    private void mend(Fighter caster, Fighter ally) {
        int overflow = ally.heal(pct(caster.power, caster.param("heal")));
        shield(ally, Math.min(overflow, pct(ally.max, caster.param("shield_limit"))));
    }

    // Prefer a jump beside a ranged enemy without displacing a unit. If no landing
    // is available, the regular melee attack and pathfinding still apply.
    private boolean leap(Fighter jumper) {
        Fighter prey = null;
        int landing = -1;
        for (Fighter enemy : fighters) {
            if (enemy.far == jumper.far || enemy.hp == 0 || enemy.form.range == 1
                    || Board.distance(jumper.cell, enemy.cell) > jumper.param("radius")) continue;
            if (prey != null && (long) enemy.hp * prey.max >= (long) prey.hp * enemy.max) continue;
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
            if (other.far == f.far || other.hp <= 0 || Board.distance(f.cell, other.cell) > f.param("radius")) continue;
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
        trigger(Event.ATTACK, f, victim);
        damage(f, victim, pct(f.power, f.param("damage")));
        return true;
    }

    private static int pct(int base, int percent) {
        return (int) Math.min(Integer.MAX_VALUE, (long) base * percent / 100);
    }

    private boolean matches(Effect e, Fighter f, Fighter target) {
        if (tick < e.afterTicks || (long) f.hp * 100 > (long) f.max * e.hpAtMost) return false;
        if (target == null || target.far == f.far) {
            return e.enemy == Effect.Kind.ANY && e.minDistance == 0 && e.enemyHpBelow == 101 && !e.exposedOrRooted;
        }
        if (e.enemy != Effect.Kind.ANY && (e.enemy == Effect.Kind.SUMMON) != target.form.summon()) return false;
        return (e.minDistance == 0 || Board.distance(f.cell, target.cell) >= e.minDistance)
                && (long) target.hp * 100 < (long) target.max * e.enemyHpBelow
                && (!e.exposedOrRooted || tick < target.markedUntil || tick < target.nextBind);
    }

    private void trigger(Event event, Fighter f, Fighter target) {
        if (depth >= 12 || effectBudget <= 0) return;
        // A healing swing still triggers effects, but supplies no hostile center or quarry.
        if (target != null && target.far == f.far) target = null;
        for (var e : f.effects.on(event)) {
            if (!matches(e, f, target) || !f.effects.begin(e, f.far ? rightUses : leftUses)) continue;
            depth++;
            try {
                for (var a : e.actions) {
                    if (--effectBudget < 0) return;
                    execute(f, target, a);
                }
            } finally {
                depth--;
                f.effects.end(e);
            }
        }
    }

    private void execute(Fighter f, Fighter target, Effect.Action a) {
        if (a.op() == Op.GOLD || a.op() == Op.XP || a.op() == Op.REROLLS) {
            // A mirror is a copy of another player's team. It must never pay that player twice.
            if (!echo || !f.far) f.owner.award(a);
            return;
        }
        if (a.op() == Op.SUMMON) {
            if (f.form.summon()) return;
            Fighter center = a.target() == Effect.Target.SELF ? f : target;
            if (center != null) enqueue(f, a.form(), center.cell, target, a.amount());
            return;
        }
        switch (a.target()) {
            case SELF -> apply(f, f, a);
            case ENEMY -> apply(f, target, a);
            case LOWEST_ALLY -> apply(f, weakest(f), a);
            case ALL_ALLIES, NEARBY_ALLIES, ALL_ENEMIES, NEARBY_ENEMIES -> {
                boolean allies = a.target() == Effect.Target.ALL_ALLIES || a.target() == Effect.Target.NEARBY_ALLIES;
                for (Fighter other : fighters) {
                    if (other.hp <= 0 || (f.far == other.far) != allies) continue;
                    if (a.target() == Effect.Target.NEARBY_ALLIES && Board.distance(f.cell, other.cell) > a.radius()) continue;
                    if (a.target() == Effect.Target.NEARBY_ENEMIES
                            && (target == null || Board.distance(target.cell, other.cell) > a.radius())) continue;
                    apply(f, other, a);
                }
            }
        }
    }

    private void apply(Fighter f, Fighter recipient, Effect.Action a) {
        if (recipient == null || recipient.hp <= 0) return;
        int n = a.amount();
        switch (a.op()) {
            case HEAL_PERCENT -> recipient.heal(pct(recipient.max, n));
            case HEAL_ATTACK -> recipient.heal(pct(f.power, n));
            case SHIELD_PERCENT -> shield(recipient, pct(recipient.max, n), a.ticks() > 0 ? a.ticks() : rules.shieldTicks);
            case DAMAGE -> damage(f, recipient, pct(f.power, n));
            case ROOT -> bind(recipient, n);
            case EXPOSE -> mark(recipient, n);
            case BURN -> ignite(f, recipient, n);
            case CHARGE -> {
                if (!recipient.summoned && recipient.goal > 0) recipient.hits = Math.min(recipient.goal - 1, recipient.hits + n);
            }
            default -> throw new IllegalStateException("Unsupported action " + a.op());
        }
        if (f.skill && recipient != f && (f.castCells == null || !f.castCells.contains(recipient.cell))) f.trace(recipient.cell);
    }

    private record Spawn(Fighter owner, Form form, int center, Fighter quarry) {}

    private void enqueue(Fighter caster, String id, int center, Fighter quarry, int count) {
        Form form = caster.owner.catalog.forms.get(id);
        for (int i = 0; i < count && spawnQueue.size() + fighters.size() < Board.SIZE; i++)
            spawnQueue.add(new Spawn(caster, form, center, quarry));
    }

    // Never change the fighter list during a multi-target hit. Crowded landings retry next step.
    private void flushSpawns() {
        if (spawnQueue.isEmpty()) return;
        for (var it = spawnQueue.iterator(); it.hasNext();) {
            Spawn request = it.next();
            if (request.owner.hp <= 0 || spawn(request)) it.remove();
        }
    }

    // Resolve native summon casts before the Dawn bond hit can vacate the quarry's hex.
    private void callPair(Fighter f) {
        Form form = f.owner.catalog.forms.get(f.ability.summon);
        var request = new Spawn(f, form, f.summonCenter, f.quarry);
        while (f.pending > 0 && spawn(request)) f.pending--;
    }

    private boolean spawn(Spawn request) {
        Fighter caster = request.owner;
        if (fighters.size() >= Board.SIZE) return false;
        int best = -1, cost = Integer.MAX_VALUE;
        for (int i = 0; i < grid.length; i++) {
            if (grid[i] != null) continue;
            int d = Board.distance(request.center, i);
            if (d > 2) continue;
            int score = d * 16 + (request.quarry == null ? 0 : Board.distance(request.quarry.cell, i));
            if (score < cost) { best = i; cost = score; }
        }
        if (best < 0) return false;
        Fighter summon = new Fighter(fighters.size(), caster.far, new Piece(request.form, caster.piece.stars()),
                best, Map.of(), caster.owner);
        fighters.add(summon);
        if (request.form.skill == Skill.PACK_BITE) summon.quarry = request.quarry;
        grid[best] = summon;
        return true;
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
            impact[cell] = f.param("damage");
            int splash = pierced == target ? f.param("splash") : f.param("path_splash");
            for (int next : Board.NEIGHBORS[cell]) {
                impact[next] = Math.max(impact[next], splash);
            }
        }
        f.castCells = hits;
        for (Fighter foe : fighters) {
            if (foe.far == f.far || foe.hp <= 0) continue;
            int damage = impact[foe.cell];
            if (damage == 0) continue;
            damage(f, foe, pct(f.power, damage));
            ignite(f, foe, hits.contains(foe.cell) ? f.param("burn_ticks") : f.param("normal_burn_ticks"));
        }
    }

    private void exchange(Fighter caster, Fighter hit) {
        // The first hit is spent even if lethal or there is no other ranged opponent.
        caster.firstStrike = false;
        if (caster.hp <= 0 || hit.hp <= 0) return;
        Fighter back = null;
        int farthest = -1;
        for (Fighter other : fighters) {
            if (other.far == caster.far || other == hit || other.hp <= 0
                    || other.form.summon() || other.form.range <= 1) continue;
            int distance = Board.distance(caster.cell, other.cell);
            // Stable fighter order breaks distance ties identically for both viewers.
            if (distance > farthest) {
                back = other;
                farthest = distance;
            }
        }
        if (back == null) return;
        int front = hit.cell;
        caster.trace(front);
        caster.trace(back.cell);
        hit.cell = back.cell;
        back.cell = front;
        grid[hit.cell] = hit;
        grid[back.cell] = back;
        hit.exchanged = back.exchanged = true;
        caster.skill = true;
        trigger(Event.CAST, caster, hit);
    }

    private void attack(Fighter f, Fighter t) {
        // If every hex around the weakest enemy is blocked, keep the charge and swing here.
        beginAction(f, t.cell, f.form.skill != Skill.BLINK);
        int power = f.power;
        trigger(Event.ATTACK, f, t);
        if (f.form.summon()) {
            damage(f, t, f.form.skill == Skill.VEX_STRIKE && f.firstStrike ? pct(power, f.param("first_damage")) : power);
            f.firstStrike = false;
            return;
        }
        if (f.skill && f.form.skill == Skill.RING) {
            f.ringStart = tick;
            f.ringEnd = tick + f.param("duration_ticks");
        }
        if (f.skill && f.form.skill == Skill.FIREBALL) {
            fireball(f, t);
            damage(f, t, pct(power, f.stat(Op.SKILL_DAMAGE_PERCENT)));
            return;
        }
        // The wave replaces this swing. Its central hit must not receive a second basic attack.
        int hitPower = f.skill && f.form.skill == Form.Skill.TAUNT ? pct(power, f.param("damage")) : power;
        int total = damage(f, t, hitPower);
        if (f.form.skill == Skill.EXCHANGE && f.firstStrike) exchange(f, t);
        if (f.form.skill == Skill.FIREBALL) ignite(f, t, f.param("normal_burn_ticks"));
        f.heal(pct(f.max, f.stat(Op.REGEN_PERCENT)) + pct(total, f.stat(Op.LIFESTEAL_PERCENT)));
        healWithSong(f);
        if (!f.skill) return;
        castSkill(f, t, hitPower);
        damage(f, t, pct(power, f.stat(Op.SKILL_DAMAGE_PERCENT)));
    }

    private void castSkill(Fighter f, Fighter t, int hitPower) {
        int power = f.power;
        switch (f.form.skill) {
            case BUBBLE -> {
                shield(f, pct(f.max, f.param("shield")));
                Fighter ally = lowestAlly(f, f.param("radius"), f, false);
                if (ally != null) {
                    shield(ally, pct(f.max, f.param("ally_shield")));
                    f.trace(ally.cell);
                }
            }
            case TAUNT -> {
                for (Fighter enemy : fighters) {
                    if (enemy.hp <= 0 || enemy.far == f.far || Board.distance(t.cell, enemy.cell) > f.param("radius")) continue;
                    if (enemy != t) damage(f, enemy, hitPower);
                    if (enemy.hp > 0) {
                        enemy.taunter = f;
                        enemy.tauntDuration = f.param("taunt_ticks");
                        enemy.tauntEnd = tick + enemy.tauntDuration;
                    }
                }
            }
            case POUNCE -> damage(f, t, pct(power, f.param(isolated(t) ? "isolated" : "damage")));
            case SONAR -> {
                damage(f, t, pct(power, f.param("damage")));
                mark(t, f.param("expose_ticks"));
            }
            case FLARE -> {
                for (Fighter other : fighters) {
                    if (other.far == f.far || other.hp <= 0 || Board.distance(t.cell, other.cell) > f.param("radius")) continue;
                    damage(f, other, pct(power, f.param(other == t ? "damage" : "splash")));
                    ignite(f, other, f.param("burn_ticks"));
                    if (other != t) f.trace(other.cell);
                }
            }
            case MEND -> mend(f, f);
            case SILK -> {
                damage(f, t, pct(power, f.param("damage")));
                bind(t, f.param("root_ticks"));
                t.hits = Math.max(0, t.hits - f.param("drain"));
            }
            case SNOWBALL -> {
                damage(f, t, pct(power, f.param("damage")));
                bind(t, f.param("root_ticks"));
                Fighter bounce = linkedEnemy(t, f.param("radius"), null);
                if (bounce != null) {
                    damage(f, bounce, pct(power, f.param("bounce")));
                    bind(bounce, f.param("root_ticks"));
                    f.trace(bounce.cell);
                }
            }
            case ROOTS -> {
                int caught = 0;
                for (int cell : Board.NEIGHBORS[f.cell]) {
                    Fighter enemy = grid[cell];
                    if (enemy == null || enemy.far == f.far) continue;
                    damage(f, enemy, pct(power, f.param("damage")));
                    bind(enemy, f.param("root_ticks"));
                    f.trace(cell);
                    caught++;
                }
                f.heal(pct(f.max, f.param("heal") + f.param("per_enemy") * Math.min(f.param("cap"), caught)));
            }
            case TRANSFUSE -> {
                int drained = damage(f, t, pct(power, f.param("damage")));
                f.heal(drained);
                Fighter ally = lowestAlly(f, Board.SIZE, f, false);
                if (ally != null && drained > 0) {
                    ally.heal(pct(drained, f.param("transfer")));
                    f.trace(ally.cell);
                }
            }
            case RIPPLE -> {
                Fighter first = weakest(f);
                if (first == null) return;
                first.boundUntil = first.burningUntil = 0;
                first.igniter = null;
                first.heal(pct(power, f.param("heal")));
                f.trace(first.cell);
                Fighter second = lowestAlly(first, f.param("radius"), first, false);
                if (second != null) {
                    second.heal(pct(power, f.param("secondary")));
                    f.trace(second.cell);
                }
            }
            case LEAP -> damage(f, t, pct(power, f.param(tick < t.nextBind ? "rooted" : "damage")));
            case MOONWEB -> {
                boolean spread = tick < t.nextBind;
                damage(f, t, pct(power, f.param("damage")));
                bind(t, f.param("root_ticks"));
                Fighter link = null;
                for (int i = 0; i < f.param("count"); i++) {
                    link = linkedEnemy(t, f.param("radius"), link);
                    if (link == null) break;
                    damage(f, link, pct(power, f.param("secondary")));
                    if (spread) bind(link, f.param("spread_ticks"));
                    f.trace(link.cell);
                }
            }
            case ECLIPSE -> {
                int bonus = pct(power, f.param("damage")) + pct(f.max - f.hp, f.param("missing_hp"));
                f.heal(damage(f, t, bonus));
            }
            case ICICLES -> {
                for (int cell : Board.line(f.cell, t.cell, f.form.range)) {
                    Fighter enemy = grid[cell];
                    if (enemy == null || enemy.far == f.far) continue;
                    damage(f, enemy, pct(power, f.param(tick < enemy.nextBind ? "rooted" : "damage")));
                    f.trace(cell);
                }
            }
            case CHIME -> {
                Fighter first = lowestAlly(f, Board.SIZE, null, true);
                if (first == null) {
                    f.heal(pct(power, f.param("heal")));
                    f.trace(f.cell);
                } else {
                    resonate(f, first);
                    Fighter second = lowestAlly(f, Board.SIZE, first, true);
                    if (second != null) resonate(f, second);
                }
            }
            case PRESSURE -> {
                for (Fighter enemy : fighters) {
                    if (enemy.far == f.far || enemy.hp <= 0 || Board.distance(t.cell, enemy.cell) > f.param("radius")) continue;
                    int crush = pct(power, f.param("damage")) + pct(enemy.max, f.param("max_hp"));
                    damage(f, enemy, Math.min(pct(power, f.param("limit")), crush));
                    f.trace(enemy.cell);
                }
            }
            case SANDSTORM -> {
                for (Fighter enemy : fighters) {
                    if (enemy.far == f.far || enemy.hp <= 0 || !Board.inFan(f.cell, t.cell, enemy.cell)) continue;
                    enemy.shield = 0;
                    damage(f, enemy, pct(power, f.param(enemy == t ? "damage" : "splash")));
                    f.trace(enemy.cell);
                }
            }
            case NIGHTMARE -> {
                int stolen = Math.min(f.param("drain"), t.hits);
                t.hits -= stolen;
                int bite = damage(f, t, pct(power, f.param("damage") + stolen * f.param("per_charge")));
                f.heal(pct(bite, f.param("lifesteal")));
            }
            case RING -> {
                int burning = 0;
                for (int cell : Board.NEIGHBORS[f.cell]) {
                    Fighter foe = grid[cell];
                    if (foe != null && foe.far != f.far && foe.burningUntil > tick) burning++;
                }
                shield(f, pct(f.max, f.param("shield") * Math.min(f.param("cap"), burning)));
                pulse(f);
            }
            case PACK, CALL_VEX -> {
                f.summoned = true;
                boolean pack = f.form.skill == Skill.PACK;
                if (pack) mark(t, f.param("expose_ticks"));
                f.pending = f.param("count");
                f.summonCenter = pack ? f.cell : t.cell;
                f.quarry = t;
                callPair(f);
            }
            case CUSTOM, EXCHANGE -> { } // Resolved at the configured event or on first contact.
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
            if (low == null || (long) other.hp * low.max < (long) low.hp * other.max) low = other;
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
        ally.heal(pct(caster.power, caster.param("heal")));
        if (!ally.summoned && ally.goal > 0 && tick >= ally.ringEnd) {
            ally.hits = Math.min(ally.goal - 1, ally.hits + caster.param("charge"));
        }
        caster.trace(ally.cell);
    }

    private boolean hasFighters(boolean far) {
        for (Fighter f : fighters) if (f.far == far && f.hp > 0) return true;
        return false;
    }

    // Summons can finish a battle, but never add to the losing player's life penalty.
    int survivingPieces(boolean far) {
        int count = 0;
        for (Fighter f : fighters) if (!f.form.summon() && f.far == far && f.hp > 0) count++;
        return count;
    }

    boolean done() { return tick >= timeLimit || !hasFighters(false) || !hasFighters(true); }

    int winner() {
        // Preserve the normal timeout ranking. If no regular pieces remain on
        // either side, the surviving summons decide the battle by the same rules.
        boolean summonsOnly = survivingPieces(false) == 0 && survivingPieces(true) == 0;
        int count = 0;
        long balance = 0;
        for (Fighter f : fighters) {
            if (f.hp <= 0 || f.form.summon() != summonsOnly) continue;
            int side = f.far ? -1 : 1;
            count += side;
            balance += side * (long) f.hp * 10000 / f.max;
        }
        int comparison = count != 0 ? count : Long.signum(balance);
        return comparison == 0 ? -1 : comparison > 0 ? left : right;
    }

    List<Unit> view(int owner) {
        List<Unit> units = new ArrayList<>(fighters.size());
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
                    f.hp <= 0 ? 0 : f.shield, Math.max(0, f.markedUntil - tick), Math.max(0, f.nextBind - tick),
                    forced == null ? 0 : f.tauntDuration, f.exchanged));
        }
        return units;
    }
}
