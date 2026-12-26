package net.jackcooper.shape_shifters_combat.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.jackcooper.shape_shifters_combat.Wire.Unit;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/** The clock and hits come from network updates. A second shader pass cannot replay an effect. */
final class SkillEffects {
    private static final RenderLayer LIGHT = emissive("misc/white");
    private static final RenderLayer SOUL = emissive("particle/soul_fire_flame");
    private static final RenderLayer FIRE = emissive("particle/flame");
    private static final RenderLayer ARROW = RenderLayer.getEntityCutoutNoCull(
            new Identifier("minecraft", "textures/entity/projectiles/arrow.png"));
    private static final float TURN = 2 * MathHelper.PI;
    private static final float RING = 2.1f;
    // The local animation clock advances 0.30 seconds per server step, even in slow motion.
    private static final float STEP = .30f, CONTACT = .205f, ARROW_CONTACT = .25f;
    private static final float[] HX = {0, 1, 1, 0, -1, -1, 0};
    private static final float[] HZ = {-2, -1, 1, 2, 1, -1, -2};
    private static final byte[][] AREA_EDGES = areaEdges();

    private static final RenderLayer SNOWBALL = texture("minecraft", "item/snowball");
    private static final RenderLayer CHARM = texture("shape-shifter-curse", "item/fire_charm_paper");
    private static final RenderLayer HEART = texture("minecraft", "particle/heart");
    private static final RenderLayer STAR = emissive("particle/glitter_3");
    private static final RenderLayer BUBBLE = emissive("particle/bubble");
    private static final RenderLayer CRYSTAL = texture("minecraft", "item/amethyst_shard");
    private static final RenderLayer[] SWEEP = new RenderLayer[8];

    static {
        for (int i = 0; i < SWEEP.length; i++) SWEEP[i] = emissive("particle/sweep_" + i);
    }

    private static RenderLayer texture(String namespace, String path) {
        return RenderLayer.getEntityTranslucent(new Identifier(namespace, "textures/" + path + ".png"));
    }

    private record Impact(int cell, Form form, boolean skill, float start) {}
    private record Recovery(int id, int amount, float start) {}
    private static final Comparator<Unit> BY_FORM = Comparator.comparing(u -> u.piece().form().id);
    private final List<Unit> missiles = new ArrayList<>();
    private final List<Impact> impacts = new ArrayList<>();
    private final List<Recovery> recoveries = new ArrayList<>();
    private boolean status, soulFire;

    void update(List<Unit> units, List<Unit> last, float time) {
        missiles.clear();
        status = soulFire = false;
        boolean initial = last.isEmpty();
        if (initial) {
            impacts.clear();
            recoveries.clear();
        } else {
            impacts.removeIf(hit -> time - hit.start() > .40f);
            recoveries.removeIf(heal -> time - heal.start() > .63f);
        }
        for (Unit u : units) {
            soulFire |= u.ringTicks() > 0 || u.burnTicks() > 0;
            status |= u.shield() > 0 || u.markedTicks() > 0 || u.stun() > 0 || u.tauntTicks() > 0;
            // Reopening the board or changing seats restores persistent effects only.
            if (initial) continue;
            status |= u.id() >= last.size() || u.healing();
            if (u.recovered() > 0 && u.hp() > 0) recoveries.add(new Recovery(u.id(), u.recovered(), time + CONTACT));
            if (u.aim() < 0 || u.healing()) continue;
            Form form = u.piece().form();
            if (form.range > 1) missiles.add(u);
            if (form.skill == Form.Skill.FIREBALL && u.skill()) {
                // Project each hit onto the straight flight path. Empty hexes and allied
                // units take travel time but never produce an explosion.
                int lengthSquared = Board.dot(u.cell(), u.aim(), u.aim());
                for (int cell : u.trajectory()) {
                    float contact = CONTACT * Board.dot(u.cell(), cell, u.aim()) / lengthSquared;
                    impacts.add(new Impact(cell, form, true, time + contact));
                }
                continue;
            }
            impacts.add(new Impact(u.aim(), form, u.skill(), time + (form.look == Form.Look.FALLEN ? ARROW_CONTACT : CONTACT)));
        }
        missiles.sort(BY_FORM);
    }


    private static RenderLayer emissive(String texture) {
        return RenderLayer.getEntityTranslucentEmissive(new Identifier("minecraft", "textures/" + texture + ".png"));
    }

    // Render in the board pass, below the models, using the same interpolated positions as their shadows.
    static void highlightBond(MatrixStack m, VertexConsumerProvider.Immediate buffers, List<Unit> units,
                              Court.Positions positions, Bond bond, int draggedSlot, float time) {
        float pulse = .5f + .5f * MathHelper.sin(time * 5);
        var entry = m.peek();
        var light = buffers.getBuffer(LIGHT);
        for (Unit u : units) {
            if (u.enemy() || u.hp() <= 0 || (draggedSlot < Board.HOME && u.cell() == draggedSlot)
                    || !bond.includes(u.piece().form())) continue;
            float x = positions.x[u.id()], z = positions.z[u.id()];
            circle(entry, light, x, .035f, z, .78f, .78f, 0x661253ff);
            circle(entry, light, x, .040f, z, .78f, .10f, 0xff2781ff);
            circle(entry, light, x, .045f, z, .80f + .15f * pulse, .048f, 0xff83eaff);
        }
        buffers.draw();
    }

    void render(MatrixStack matrices, VertexConsumerProvider.Immediate buffers, List<Unit> units,
                List<Unit> last, Court.Positions positions, float progress, float time) {
        if (!status && !soulFire && impacts.isEmpty() && recoveries.isEmpty()) return;
        var entry = matrices.peek();
        float elapsedTicks = progress * Board.STEP_TICKS;
        // Changing a layer flushes the immediate buffer. Emit every untextured cue together.
        VertexConsumer light = buffers.getBuffer(LIGHT);
        for (Unit u : units) {
            Unit previous = u.id() < last.size() ? last.get(u.id()) : u;
            Form form = u.piece().form();
            float x = positions.x[u.id()], z = positions.z[u.id()];
            if (u.hp() > 0 && u.shield() > 0) {
                for (int i = 0; i < 6; i++) {
                    float angle = TURN * i / 6 + time;
                    sprite(entry, light, x + .63f * MathHelper.cos(angle), .55f + .18f * MathHelper.sin(angle * 2),
                            z + .63f * MathHelper.sin(angle), .14f, 0xb285f9ff);
                }
                if (previous.shield() < u.shield() && progress < 1)
                    circle(entry, light, x, .07f, z, .28f + .58f * progress, .07f, fade(0x7ffaff, progress));
            }
            if (u.hp() > 0 && u.markedTicks() > elapsedTicks) {
                float radius = .59f + .07f * MathHelper.sin(time * 12);
                for (int i = 0; i < 4; i++) {
                    float angle = i * TURN / 4;
                    sprite(entry, light, x + radius * MathHelper.cos(angle), .14f,
                            z + radius * MathHelper.sin(angle), .17f, 0xddff5754);
                }
            }
            if (u.hp() > 0 && u.stun() > 0 && (previous.stun() > 0 || progress * STEP >= CONTACT)) {
                bind(entry, light, x, z, time);
            }
            if (taunted(u, progress)) {
                // A short stream pointing back to the actual caster, even when two waves overlap.
                Unit source = units.get(u.taunterId());
                float dx = Board.x(source.cell()) - x, dz = Garden.z(source.cell()) - z;
                for (int i = 0; i < 3; i++) {
                    float t = (time * 2 + i / 3f) % 1;
                    float offset = (.12f + .70f * t);
                    sprite(entry, light, x + dx * offset, .31f + .38f * MathHelper.sin(t * MathHelper.PI),
                            z + dz * offset, .095f + .045f * t, fade(0x5beaff, t * t));
                }
            }
            if (u.hp() > 0 && u.ringTicks() > elapsedTicks) {
                circle(entry, light, x, .075f, z, RING, .065f, 0xb224e9ff);
                if (!last.isEmpty() && progress < 1 && u.ringTicks() > Math.max(0, previous.ringTicks() - Board.STEP_TICKS)) {
                    circle(entry, light, x, .09f, z, .25f + progress * (RING - .25f), .11f, fade(0xb5ffff, progress));
                }
            }
            if (last.isEmpty() || progress >= 1) continue;
            if (u.id() >= last.size() && form.summon()) {
                int color = form.look == Form.Look.WOLF_PUP ? 0xffd582 : 0x96a4ff;
                circle(entry, light, x, .055f, z, .48f + .34f * progress, .09f, fade(color, progress));
                burst(entry, light, x, .1f, z, progress, .62f, color);
            }
            if (u.aim() < 0) continue;
            if (u.skill()) cast(entry, light, u, previous, progress);
            if (u.healing()) {
                heal(entry, light, x, z, Board.x(u.aim()), Garden.z(u.aim()), progress);
            }
        }
        for (Unit u : missiles) trail(entry, light, u, progress * STEP / CONTACT);
        for (Impact hit : impacts) impactLight(entry, light, hit, time);
        for (Recovery heal : recoveries) recovery(entry, light, heal, units, positions, time, false);

        if (soulFire) flames(entry, buffers.getBuffer(SOUL), units, positions, elapsedTicks, time);
        for (Unit u : missiles) {
            if (u.piece().form().look == Form.Look.FALLEN) arrow(matrices, buffers, u, progress * STEP);
            else projectile(entry, buffers, u, progress);
        }
        for (Impact hit : impacts) impact(entry, buffers, hit, time);
        if (!recoveries.isEmpty()) {
            var hearts = buffers.getBuffer(HEART);
            for (Recovery heal : recoveries) recovery(entry, hearts, heal, units, positions, time, true);
        }
        buffers.draw();
    }

    private static void flames(MatrixStack.Entry entry, VertexConsumer souls, List<Unit> units,
                               Court.Positions positions, float elapsedTicks, float time) {
        for (Unit u : units) {
            if (u.hp() <= 0 || u.ringTicks() <= elapsedTicks && u.burnTicks() <= elapsedTicks) continue;
            float x = positions.x[u.id()], z = positions.z[u.id()];
            if (u.ringTicks() > elapsedTicks) {
                for (int i = 0; i < 24; i++) {
                    float a = time * .85f + TURN * i / 24;
                    float size = .36f + .09f * MathHelper.sin(7 * a + time * 3);
                    sprite(entry, souls, x + RING * MathHelper.cos(a), .08f + size * .35f,
                            z + RING * MathHelper.sin(a), size, 0xeaffffff);
                }
            }
            if (u.burnTicks() > elapsedTicks) {
                for (int i = 0; i < 4; i++) {
                    float a = u.id() + i * TURN / 4;
                    float age = (time * 2.2f + .25f * i) % 1;
                    sprite(entry, souls, x + .32f * MathHelper.cos(a), .12f + .77f * age,
                            z + .32f * MathHelper.sin(a), .38f - .2f * age, 0xeeffffff);
                }
            }
        }
    }

    // A blast covers the target and its actual neighbors. Hide their shared edges, including
    // on the short rows at the board boundary where a full circular decal overstates the reach.
    private static byte[][] areaEdges() {
        byte[][] edges = new byte[Board.SIZE][Board.SIZE];
        for (int target = 0; target < Board.SIZE; target++) {
            for (int cell = 0; cell < Board.SIZE; cell++) {
                if (Board.distance(target, cell) > 1) continue;
                int mask = 63;
                for (int next : Board.NEIGHBORS[cell]) {
                    if (Board.distance(next, target) > 1) continue;
                    int row = Board.row(next) - Board.row(cell);
                    int side = Board.x(next) > Board.x(cell) ? 1 - row : 4 + row;
                    mask &= ~(1 << side);
                }
                edges[target][cell] = (byte) mask;
            }
        }
        return edges;
    }

    private static void rim(MatrixStack.Entry m, VertexConsumer out, int cell, int mask, float radius, int color) {
        float x = Board.x(cell), z = Garden.z(cell);
        for (int i = 0; i < 6; i++) {
            if ((mask & (1 << i)) == 0) continue;
            float ax = HX[i], az = HZ[i] / Garden.ROW;
            float bx = HX[i + 1], bz = HZ[i + 1] / Garden.ROW;
            float inside = radius - .075f;
            vertex(m, out, x + ax * radius, .055f, z + az * radius, 0, 0, color);
            vertex(m, out, x + ax * inside, .055f, z + az * inside, 0, 1, color);
            vertex(m, out, x + bx * inside, .055f, z + bz * inside, 1, 1, color);
            vertex(m, out, x + bx * radius, .055f, z + bz * radius, 1, 0, color);
        }
    }

    static boolean taunted(Unit u, float progress) {
        return u.tauntTicks() > progress * Board.STEP_TICKS
                && (u.tauntTicks() < u.tauntDuration() || progress * STEP >= CONTACT);
    }

    private static void cast(MatrixStack.Entry m, VertexConsumer out, Unit u, Unit previous, float p) {
        Form form = u.piece().form();
        float x = Board.x(u.cell()), z = Garden.z(u.cell());
        int aim = u.aim();
        float windup = Math.min(1, p * STEP / CONTACT);
        switch (form.ability.visual) {
            case EXCHANGE -> {
                if (u.trajectory().size() < 2) return;
                int a = u.trajectory().get(0), b = u.trajectory().get(1);
                mistGate(m, out, a, b, p, 0x79ecff);
                mistGate(m, out, b, a, p, 0xbd9cff);
            }
            case TAUNT -> {
                int color = fade(0x61edff, windup < 1 ? .64f - windup * .54f : (p * STEP - CONTACT) / (STEP - CONTACT));
                byte[] edges = AREA_EDGES[aim];
                rim(m, out, aim, edges[aim], 1, color);
                for (int cell : Board.NEIGHBORS[aim]) rim(m, out, cell, edges[cell], 1, color);
                float waveX = MathHelper.lerp(windup, x, Board.x(aim));
                float waveZ = MathHelper.lerp(windup, z, Garden.z(aim));
                circle(m, out, waveX, .14f, waveZ, .45f + windup * .55f, .12f, color);
            }
            case FLARE, FIREBALL, PRESSURE -> {
                int tint = form.ability.visual == Form.Skill.PRESSURE ? 0x368fff : 0xff993f;
                int color = fade(tint, windup < 1 ? .60f - windup * .52f : (p * STEP - CONTACT) / (STEP - CONTACT));
                byte[] edges = AREA_EDGES[aim];
                rim(m, out, aim, edges[aim], 1, color);
                for (int cell : Board.NEIGHBORS[aim]) rim(m, out, cell, edges[cell], 1, color);
                for (int cell : u.trajectory()) {
                    if (cell != aim) rim(m, out, cell, 63, .44f, fade(0x7ffaff, windup));
                }
                if (windup < 1) rim(m, out, aim, 63, .84f - windup * .48f, color);
                if (form.ability.visual == Form.Skill.PRESSURE) {
                    circle(m, out, Board.x(aim), .12f, Garden.z(aim), 2.4f - windup * 2, .10f, color);
                    for (int cell : u.trajectory()) {
                        sprite(m, out, Board.x(cell), .22f + 1.72f * (1 - windup), Garden.z(cell), .4f, color);
                    }
                }
            }
            case BLINK -> {
                float ox = Board.x(previous.cell()), oz = Garden.z(previous.cell());
                if (previous.cell() != u.cell()) {
                    for (int i = 0; i < 9; i++) {
                        float t = (i + p) / 9f;
                        sprite(m, out, MathHelper.lerp(t, ox, x), .45f + .33f * MathHelper.sin(t * MathHelper.PI),
                                MathHelper.lerp(t, oz, z), .08f + t * .10f, fade(0xd391ff, windup));
                    }
                    burst(m, out, ox, .55f, oz, p, .52f, 0xab59ff);
                }
                burst(m, out, x, .34f, z, p, .72f, 0xf1b0ff);
                if (windup < 1) rim(m, out, aim, 63, .94f - .36f * windup, 0xe5d693ff);
            }
            case SONAR -> {
                for (int i = 0; i < 3; i++) {
                    float age = p * 1.5f - i * .24f;
                    if (age > 0 && age < 1)
                        circle(m, out, x, .3f + .17f * i, z, .26f + age * 2.3f, .085f, fade(0xff5572, age));
                }
                rim(m, out, aim, 63, .75f - windup * .38f, fade(0xff445a, p));
            }
            case SILK, SNOWBALL, MOONWEB -> {
                int hue = form.look == Form.Look.WEAVER ? 0xd181ff : form.look == Form.Look.SNOW ? 0x8beaff : 0xffefd3;
                rim(m, out, aim, 63, .94f - windup * .36f, fade(hue, p));
                if (form.ability.visual == Form.Skill.SILK) thread(m, out, u.cell(), aim, p, hue);
                for (int cell : u.trajectory()) {
                    thread(m, out, aim, cell, p, hue);
                    rim(m, out, cell, 63, .39f + windup * .34f, fade(hue, p));
                }
            }
            case POUNCE, LEAP -> {
                int tint = form.skill == Form.Skill.LEAP ? 0xdab4ff : 0xffbb55;
                if (windup < 1) rim(m, out, aim, 63, 1.12f - windup * .7f, fade(tint, .12f));
                if (form.skill == Form.Skill.LEAP) {
                    if (previous.cell() != u.cell()) thread(m, out, previous.cell(), u.cell(), p, tint);
                    if (windup >= 1) burst(m, out, x, .05f, z, (p - .68f) / .32f, .84f, tint);
                }
            }
            case BUBBLE, MEND -> {
                int focus = u.healing() ? aim : u.cell();
                if (windup < 1) rim(m, out, focus, 63, .96f - windup * .36f, 0xcd6affe0);
                if (form.ability.visual == Form.Skill.BUBBLE) {
                    circle(m, out, x, .12f + .92f * p, z, .75f, .08f, fade(0x75edff, p));
                    for (int cell : u.trajectory()) thread(m, out, u.cell(), cell, p, 0x83eeff);
                }
            }
            case ROOTS -> {
                circle(m, out, x, .08f, z, .3f + 1.74f * windup, .08f, fade(0x8ee444, p));
                for (int cell : u.trajectory()) {
                    thread(m, out, u.cell(), cell, p, 0x9fe55e);
                    for (int i = 0; i < 3; i++) {
                        float a = i * TURN / 3;
                        sprite(m, out, Board.x(cell) + .42f * MathHelper.cos(a), .16f + .56f * windup,
                                Garden.z(cell) + .42f * MathHelper.sin(a), .26f, fade(0x7ebb38, p * p));
                    }
                }
            }
            case TRANSFUSE, NIGHTMARE, ECLIPSE -> {
                int tint = form.look == Form.Look.DREAM ? 0xbf79ff : form.look == Form.Look.NOVA ? 0xffdf90 : 0xff557e;
                if (windup < 1) rim(m, out, aim, 63, .92f - .32f * windup, fade(tint, .12f));
                thread(m, out, aim, u.cell(), p, tint);
                if (form.look == Form.Look.NOVA)
                    circle(m, out, x, .15f, z, 1.25f - .94f * p, .13f, fade(tint, p));
                for (int cell : u.trajectory()) thread(m, out, u.cell(), cell, p, 0xff98c1);
            }
            case RIPPLE, CHIME -> {
                int from = u.cell();
                int hue = form.look == Form.Look.DEER ? 0x88f77a : form.look == Form.Look.CRYSTAL ? 0xe9baff : 0x60ffe1;
                if (form.look == Form.Look.DEER) circle(m, out, x, .1f, z, .4f + windup, .09f, fade(hue, p));
                for (int cell : u.trajectory()) {
                    if (from != cell) thread(m, out, from, cell, p, hue);
                    circle(m, out, Board.x(cell), .09f, Garden.z(cell), .22f + .65f * p, .065f, fade(hue, p));
                    if (form.look == Form.Look.ALING) from = cell;
                    else burst(m, out, Board.x(cell), .74f, Garden.z(cell), p, .64f, hue);
                }
            }
            case ICICLES -> {
                int last = u.trajectory().isEmpty() ? aim : u.trajectory().get(u.trajectory().size() - 1);
                thread(m, out, u.cell(), last, p, 0x80dbff);
                for (int cell : u.trajectory()) {
                    rim(m, out, cell, 63, .53f, fade(0xa1dcff, p));
                    for (int i = 0; i < 4; i++)
                        sprite(m, out, Board.x(cell), .15f + i * .32f * windup, Garden.z(cell),
                                .39f - .07f * i, fade(0xc5f8ff, p * p));
                }
            }
            case SANDSTORM -> {
                if (windup < 1) {
                    for (int cell = 0; cell < Board.SIZE; cell++) {
                        if (Board.inFan(u.cell(), aim, cell))
                            rim(m, out, cell, 63, .75f + .18f * windup, fade(0xffba30, .38f + .54f * windup));
                    }
                }
                for (int cell : u.trajectory()) {
                    thread(m, out, u.cell(), cell, p, 0xffbf4d);
                    burst(m, out, Board.x(cell), .3f, Garden.z(cell), p, .81f, 0xffd875);
                }
            }
            case PACK, CALL_VEX -> {
                int center = form.ability.visual == Form.Skill.PACK ? u.cell() : aim;
                int hue = form.ability.visual == Form.Skill.PACK ? 0xffd582 : 0x96a4ff;
                rim(m, out, center, 63, .55f + p * .43f, fade(hue, p));
                if (form.ability.visual == Form.Skill.PACK) thread(m, out, u.cell(), aim, p, 0xff8a55);
            }
            case RING, PACK_BITE, VEX_STRIKE, CUSTOM -> { }
        }
    }

    private static void mistGate(MatrixStack.Entry m, VertexConsumer out, int from, int to, float p, int rgb) {
        float t = Math.min(1f, p / .68f);
        float x = Board.x(from), z = Garden.z(from);
        float dx = Board.x(to) - x, dz = Garden.z(to) - z;
        float length = Math.max(1, MathHelper.sqrt(dx * dx + dz * dz));
        rim(m, out, from, 63, .46f + .39f * t, fade(rgb, p * p));
        circle(m, out, x, .16f + .84f * t, z, .72f - .34f * t, .07f, fade(rgb, p * p));
        for (int i = 0; i < 9; i++) {
            float u = t - i * .038f;
            if (u < 0) break;
            float wave = MathHelper.sin(u * MathHelper.PI);
            float side = .55f * wave / length;
            sprite(m, out, x + dx * u - dz * side, .76f + .75f * wave, z + dz * u + dx * side,
                    .31f - .024f * i, fade(rgb, p * p));
        }
        if (p > .68f) burst(m, out, x, .8f, z, (p - .68f) / .32f, .92f, rgb);
    }

    private static void thread(MatrixStack.Entry m, VertexConsumer out, int from, int to, float p, int rgb) {
        for (int i = 0; i < 9; i++) {
            float t = (i + p) / 9;
            float x = MathHelper.lerp(t, Board.x(from), Board.x(to));
            float z = MathHelper.lerp(t, Garden.z(from), Garden.z(to));
            float y = .47f + .35f * MathHelper.sin(t * MathHelper.PI);
            sprite(m, out, x, y, z, .085f + .12f * (1 - Math.abs(t - p)), fade(rgb, p * p));
        }
    }

    private static void bind(MatrixStack.Entry m, VertexConsumer out, float x, float z, float time) {
        // Stun can be shortened or resisted. Never infer its duration from the attack.
        for (int i = 0; i < 8; i++) {
            float a = i * TURN / 8;
            float y = .13f + .05f * MathHelper.sin(time * 9 + a * 2);
            sprite(m, out, x + .68f * MathHelper.cos(a), y, z + .68f * MathHelper.sin(a),
                    i % 2 == 0 ? .21f : .13f, i % 2 == 0 ? 0xe578cfff : 0xe5e3ffff);
        }
    }

    private static void projectile(MatrixStack.Entry m, VertexConsumerProvider.Immediate buffers, Unit u, float progress) {
        float t = progress * STEP / CONTACT;
        if (t > 1) return;
        Form form = u.piece().form();
        float x = MathHelper.lerp(t, Board.x(u.cell()), Board.x(u.aim()));
        float z = MathHelper.lerp(t, Garden.z(u.cell()), Garden.z(u.aim()));
        float height = .8f + .62f * 4 * t * (1 - t);
        switch (form.look) {
            case DEER -> rotated(m, buffers.getBuffer(STAR), x, height, z, .64f, t * 4, 0xffadff85);
            case SNOW, FROST -> {
                int frost = form.look == Form.Look.SNOW ? 0xe0ffffff : 0xea7bdcff;
                sprite(m, buffers.getBuffer(SNOWBALL), x, height, z, u.skill() ? .73f : .56f, frost);
            }
            case RED -> {
                if (u.skill()) {
                    fire(m, buffers.getBuffer(SOUL), u, progress);
                } else {
                    rotated(m, buffers.getBuffer(CHARM), x, height, z, 1.04f, .36f * MathHelper.sin(t * 5), 0xffffffff);
                }
            }
            case FOX -> fire(m, buffers.getBuffer(FIRE), u, progress);
            case ALLAY, CRYSTAL, ALING -> {
                int color = form.look == Form.Look.CRYSTAL ? 0xffd49dff : 0xff69f5ff;
                RenderLayer layer = form.look == Form.Look.CRYSTAL ? CRYSTAL : form.look == Form.Look.ALLAY ? STAR : BUBBLE;
                rotated(m, buffers.getBuffer(layer), x, height, z, .61f, t * 4, color);
            }
            default -> { }
        }
    }

    private static void trail(MatrixStack.Entry m, VertexConsumer out, Unit u, float t) {
        if (t > 1) return;
        int color = switch (u.piece().form().look) {
            case DEER -> 0x8bef78;
            case SNOW -> 0xffffff;
            case FROST -> 0x7bdcff;
            case CRYSTAL -> 0xd49dff;
            case ALLAY, ALING -> 0x69f5ff;
            case RED -> u.skill() ? 0 : 0xff7421;
            default -> 0;
        };
        if (color == 0) return;
        if (u.piece().form().look == Form.Look.RED) {
            float x = MathHelper.lerp(t, Board.x(u.cell()), Board.x(u.aim()));
            float z = MathHelper.lerp(t, Garden.z(u.cell()), Garden.z(u.aim()));
            seal(m, out, x, .8f + .62f * 4 * t * (1 - t), z, t * 2.1f, .49f, 0xedff9826);
        }
        for (int i = 1; i <= 6; i++) {
            float k = t - i * .038f;
            if (k < 0) break;
            float x = MathHelper.lerp(k, Board.x(u.cell()), Board.x(u.aim()));
            float z = MathHelper.lerp(k, Garden.z(u.cell()), Garden.z(u.aim()));
            float y = .80f + .62f * 4 * k * (1 - k) + .08f * MathHelper.sin(i * 4 + u.id());
            sprite(m, out, x, y, z, .16f - i * .018f, fade(color & 0xffffff, i / 7f));
        }
    }

    private static void seal(MatrixStack.Entry m, VertexConsumer out, float x, float y, float z,
                             float rotation, float radius, int color) {
        for (int i = 0; i < 24; i++) {
            float a = rotation + i * TURN / 24;
            float h = MathHelper.sin(a) * radius;
            sprite(m, out, x + MathHelper.cos(a) * radius, y + Garden.COS * h, z - Garden.SIN * h,
                    radius * (i % 6 == 0 ? .32f : .13f), color);
        }
    }

    private static void rotated(MatrixStack.Entry m, VertexConsumer out, float x, float y, float z,
                                float size, float angle, int color) {
        float cos = MathHelper.cos(angle) * size * .5f;
        float sin = MathHelper.sin(angle) * size * .5f;
        for (int i = 0; i < 4; i++) {
            float a = i == 1 || i == 2 ? 1 : -1;
            float b = i >= 2 ? 1 : -1;
            float h = a * sin + b * cos;
            vertex(m, out, x + a * cos - b * sin, y + Garden.COS * h, z - Garden.SIN * h,
                    (a + 1) * .5f, (1 - b) * .5f, color);
        }
    }

    private static void impactLight(MatrixStack.Entry m, VertexConsumer out, Impact hit, float time) {
        float age = (time - hit.start()) / .34f;
        if (age < 0 || age >= 1) return;
        float x = Board.x(hit.cell()), z = Garden.z(hit.cell());
        if (hit.form().look == Form.Look.RED && hit.skill()) {
            float wave = Math.min(1, age * 2);
            if (wave < 1) {
                burst(m, out, x, .45f, z, wave, 1.35f, 0xffac41);
                circle(m, out, x, .12f, z, .24f + wave * 1.8f, .1f, fade(0x6bf7ff, wave));
            }
        } else if (hit.form().look == Form.Look.ORCAFIS && hit.skill()) {
            for (int cell : Board.NEIGHBORS[hit.cell()]) {
                float dx = Board.x(cell) - x, dz = Garden.z(cell) - z;
                float rise = MathHelper.sin(age * MathHelper.PI);
                float r = .15f + .85f * age;
                sprite(m, out, x + r * dx, .12f + rise * .78f, z + r * dz, .24f, fade(0xd8ffff, age * age));
                sprite(m, out, x + r * dx - .09f * dz, .11f + rise * .42f, z + r * dz + .09f * dx,
                        .18f, fade(0x33b7ff, age * age));
            }
            circle(m, out, x, .09f, z, .5f + age * 1.55f, .11f, fade(0x56eaff, age));
        } else if (hit.form().look == Form.Look.SNOW || hit.form().look == Form.Look.FROST) {
            for (int i = 0; i < (hit.skill() ? 16 : 9); i++) {
                float a = i * 2.4f;
                float r = (.15f + age * (hit.skill() ? 1.1f : .72f)) * (1 - i % 3 * .14f);
                float y = .62f + (.97f + .26f * (i % 4)) * age - 2.08f * age * age;
                sprite(m, out, x + MathHelper.cos(a) * r, Math.max(.05f, y), z + MathHelper.sin(a) * r,
                        .155f - age * .09f, fade(i % 2 == 0 ? 0xffffff : 0x80d9ff, age * age));
            }
        } else if (hit.skill() && hit.form().range == 1) {
            burst(m, out, x, .48f, z, age, .82f, hit.form().clan.color);
        }
        if (hit.skill() && hit.form().skill == Form.Skill.FLARE) {
            int color = 0xffca61;
            for (int cell : Board.NEIGHBORS[hit.cell()]) {
                float px = MathHelper.lerp(age, x, Board.x(cell));
                float pz = MathHelper.lerp(age, z, Garden.z(cell));
                sprite(m, out, px, .24f + .36f * MathHelper.sin(age * MathHelper.PI), pz,
                        .26f - .16f * age, fade(color, age * age));
            }
        }
    }

    private static void impact(MatrixStack.Entry m, VertexConsumerProvider.Immediate buffers, Impact hit, float time) {
        float age = (time - hit.start()) / .34f;
        if (age < 0 || age >= 1 || hit.form().look == Form.Look.SNOW || hit.form().look == Form.Look.FROST) return;
        float x = Board.x(hit.cell()), z = Garden.z(hit.cell());
        if (hit.form().look == Form.Look.ORCAFIS) {
            burst(m, buffers.getBuffer(BUBBLE), x, .32f, z, age, hit.skill() ? 1.35f : .50f, 0xa6f7ff);
        } else if (hit.form().look == Form.Look.RED || hit.form().look == Form.Look.FOX) {
            var out = buffers.getBuffer(hit.skill() ? SOUL : FIRE);
            for (int i = 0; i < 8; i++) {
                float a = TURN * i / 8;
                float radius = age * (hit.skill() ? 1.4f : .74f);
                sprite(m, out, x + MathHelper.cos(a) * radius, .38f + age * (1 + .35f * (i % 3)),
                        z + MathHelper.sin(a) * radius, .46f * (1 - age), fade(0xffffff, age));
            }
        } else if (hit.form().range == 1 && !hit.form().summon()) {
            if (age < .56f) {
                var slash = buffers.getBuffer(SWEEP[(int) (age * SWEEP.length / .56f)]);
                float angle = hit.cell() % 2 == 0 ? .42f : -.42f;
                rotated(m, slash, x, .73f, z + .25f, hit.skill() ? 1.42f : .98f,
                        angle, hit.skill() ? 0xeaffd688 : 0x93ffffff);
                if (hit.skill() && (hit.form().look == Form.Look.OCELOT || hit.form().skill == Form.Skill.LEAP)) {
                    rotated(m, slash, x - .12f, .56f, z + .25f, 1.19f, angle, 0xd2ffa752);
                    rotated(m, slash, x + .12f, .90f, z + .25f, 1.19f, angle, 0xd2fff2bf);
                }
            }
        } else {
            burst(m, buffers.getBuffer(STAR), x, .43f, z, age, .67f, hit.form().clan.color);
        }
    }

    private static void recovery(MatrixStack.Entry m, VertexConsumer out, Recovery heal, List<Unit> units,
                                 Court.Positions positions, float time, boolean hearts) {
        float age = (time - heal.start()) / .56f;
        if (age < 0 || age >= 1 || heal.id() >= units.size()) return;
        Unit u = units.get(heal.id());
        if (u.hp() <= 0) return;
        float x = positions.x[u.id()], z = positions.z[u.id()];
        boolean strong = heal.amount() * 10 >= u.max();
        if (hearts) {
            sprite(m, out, x + .36f, 1.08f + age * .82f, z,
                    strong ? .43f : .28f, fade(0xffffff, age * age));
            return;
        }
        if (strong && age < .55f) circle(m, out, x, .08f, z, .24f + age, .055f, fade(0x52f779, age / .55f));
        for (int i = 0; i < (strong ? 6 : 3); i++) {
            float t = (age - .045f * i) * 1.35f;
            if (t < 0 || t >= 1) continue;
            float a = i * 2.4f + u.id() + t * .83f;
            float px = x + MathHelper.cos(a) * .55f;
            float pz = z + MathHelper.sin(a) * .55f;
            float y = .21f + t * 1.44f;
            float r = .055f + .047f * MathHelper.sin(MathHelper.PI * t);
            int color = fade(i % 2 == 0 ? 0x32f581 : 0xaaff6f, t * t);
            sprite(m, out, px, y, pz, r, color);
            for (int side = -1; side <= 1; side += 2) {
                sprite(m, out, px + side * r, y, pz, r, color);
                sprite(m, out, px, y + side * r * Garden.COS, pz - side * r * Garden.SIN, r, color);
            }
        }
    }

    private static void fire(MatrixStack.Entry m, VertexConsumer out, Unit u, float p) {
        float x = Board.x(u.cell()), z = Garden.z(u.cell());
        float dx = Board.x(u.aim()) - x, dz = Garden.z(u.aim()) - z;
        boolean foxfire = u.piece().form().look == Form.Look.RED && u.skill();
        for (int i = 4; i >= 0; i--) {
            float t = (foxfire ? p * STEP / CONTACT : p / .69f) - .068f * i;
            if (t < 0 || t > 1) continue;
            if (u.skill() && !foxfire) t *= 1.65f - .65f * t;
            float size = (u.skill() ? .84f : .48f) * (1 - .18f * i);
            sprite(m, out, x + dx * t, .76f, z + dz * t, size, 0xffffffff);
        }
    }

    private static void heal(MatrixStack.Entry m, VertexConsumer out, float x, float z, float tx, float tz, float p) {
        for (int i = 0; i < 5; i++) {
            float t = p / .70f - i * .08f;
            if (t < 0 || t > 1) continue;
            sprite(m, out, MathHelper.lerp(t, x, tx), .83f + .73f * MathHelper.sin(t * MathHelper.PI),
                    MathHelper.lerp(t, z, tz), .2f - i * .024f, i == 0 ? 0xffedffd6 : 0xff6affac);
        }
        if (p < .55f) return;
        float rise = (p - .55f) / .45f;
        burst(m, out, tx, .23f, tz, rise, .65f, 0x8aff97);
        for (int i = -1; i <= 1; i++) {
            sprite(m, out, tx + i * .12f, 1.1f + rise * .36f, tz, .13f, 0xff7fff92);
            if (i != 0) sprite(m, out, tx, 1.1f + rise * .36f + i * .1f, tz - i * .07f, .13f, 0xff7fff92);
        }
    }

    private static void arrow(MatrixStack matrices, VertexConsumerProvider.Immediate buffers, Unit u, float seconds) {
        if (seconds < .12f || seconds > ARROW_CONTACT) return;
        float t = (seconds - .12f) / (ARROW_CONTACT - .12f);
        float x = Board.x(u.cell()), z = Garden.z(u.cell());
        float dx = Board.x(u.aim()) - x, dz = Garden.z(u.aim()) - z;
        float length = MathHelper.sqrt(dx * dx + dz * dz);
        if (length == 0) return;
        var out = buffers.getBuffer(ARROW);
        matrices.push();
        matrices.translate(x + dx * t, 1.05f - t * .36f + t * (1 - t), z + dz * t);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotation((float) Math.atan2(-dz, dx)));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotation((float) Math.atan2(.64f - 2 * t, length)));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(45));
        for (int i = 0; i < 2; i++) {
            var m = matrices.peek();
            vertex(m, out, -.58f, -.15f, 0, 0, 0, 0xffffffff);
            vertex(m, out, .58f, -.15f, 0, .5f, 0, 0xffffffff);
            vertex(m, out, .58f, .15f, 0, .5f, .15625f, 0xffffffff);
            vertex(m, out, -.58f, .15f, 0, 0, .15625f, 0xffffffff);
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(90));
        }
        matrices.pop();
    }

    private static void burst(MatrixStack.Entry m, VertexConsumer out, float x, float y, float z,
                              float p, float radius, int rgb) {
        for (int i = 0; i < 12; i++) {
            float a = TURN * i / 12;
            float r = (.2f + p * .8f) * radius * (i % 2 == 0 ? 1 : .71f);
            sprite(m, out, x + MathHelper.cos(a) * r, y + p * (.45f + i % 3 * .24f),
                    z + MathHelper.sin(a) * r, .14f - .07f * p, fade(rgb, p));
        }
    }

    private static int fade(int rgb, float t) { return rgb | ((int) (255 * (1 - t)) << 24); }

    private static void circle(MatrixStack.Entry m, VertexConsumer out, float x, float y, float z,
                               float radius, float width, int argb) {
        for (int i = 0; i < 32; i++) {
            float a = TURN * i / 32, b = TURN * (i + 1) / 32;
            float ax = MathHelper.cos(a), az = MathHelper.sin(a), bx = MathHelper.cos(b), bz = MathHelper.sin(b);
            vertex(m, out, x + ax * radius, y, z + az * radius, 0, 0, argb);
            vertex(m, out, x + ax * (radius - width), y, z + az * (radius - width), 0, 1, argb);
            vertex(m, out, x + bx * (radius - width), y, z + bz * (radius - width), 1, 1, argb);
            vertex(m, out, x + bx * radius, y, z + bz * radius, 1, 0, argb);
        }
    }

    private static void sprite(MatrixStack.Entry m, VertexConsumer out, float x, float y, float z,
                               float size, int argb) {
        float half = size * .5f;
        float dy = half * Garden.COS, dz = half * Garden.SIN;
        vertex(m, out, x - half, y - dy, z + dz, 0, 1, argb);
        vertex(m, out, x + half, y - dy, z + dz, 1, 1, argb);
        vertex(m, out, x + half, y + dy, z - dz, 1, 0, argb);
        vertex(m, out, x - half, y + dy, z - dz, 0, 0, argb);
    }

    private static void vertex(MatrixStack.Entry m, VertexConsumer out, float x, float y, float z, float u, float v, int argb) {
        out.vertex(m.getPositionMatrix(), x, y, z).color(argb).texture(u, v).overlay(OverlayTexture.DEFAULT_UV)
                .light(LightmapTextureManager.MAX_LIGHT_COORDINATE).normal(m.getNormalMatrix(), 0, 1, 0).next();
    }
}
