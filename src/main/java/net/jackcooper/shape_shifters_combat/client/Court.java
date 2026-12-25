package net.jackcooper.shape_shifters_combat.client;

import java.util.List;
import net.jackcooper.shape_shifters_combat.Wire.Unit;
import net.jackcooper.shape_shifters_combat.Wire.View;
import net.jackcooper.shape_shifters_combat.Wire.Phase;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;

final class Court {
    private final UnitBars bars = new UnitBars();
    Bond selectedBond;
    final UpgradeEffects upgrades = new UpgradeEffects();
    private boolean barsDirty = true;
    private static final float[] HEX_X = {0, 1, 1, 0, -1, -1};
    private static final float[] HEX_Z = {-1, -.5f, .5f, 1, .5f, -.5f};
    // In board space, the path surface is at zero, the foot shadows at .014 and the pieces at .025.
    private static final float GRID_Y = .007f;

    private static final Identifier SHADOW = new Identifier("minecraft", "textures/misc/shadow.png");
    static float y(int cell) { return Garden.y(Garden.z(cell)); }
    static float step(int cell) { return 2 * Garden.scale(Garden.z(cell)); }
    static float x(int cell) { return Garden.x(Board.x(cell), Garden.z(cell)); }

    static int cellAt(double mx, double my, int count) {
        double z = Garden.groundZ(my);
        double x = Garden.groundX(mx, z);
        for (int i = 0; i < count; i++) {
            double dx = Math.abs(x - Board.x(i));
            if (dx <= 1 && dx + Garden.ROW * Math.abs(z - Garden.z(i)) <= 2) return i;
        }
        return -1;
    }

    private static void corner(VertexConsumer out, Matrix4f m, int i, int corner, float radius, int color) {
        float x = Board.x(i) + HEX_X[corner] * radius;
        float z = Garden.z(i) + HEX_Z[corner] * radius * 2 / Garden.ROW;
        out.vertex(m, x, GRID_Y, z).color(color).next();
    }

    static void drawGrid(MatrixStack matrices, VertexConsumerProvider.Immediate buffers, int hover, int range, int occupied) {
        VertexConsumer out = buffers.getBuffer(RenderLayer.getDebugQuads());
        Matrix4f position = matrices.peek().getPositionMatrix();
        for (int i = 0; i < Board.SIZE; i++) hex(out, position, i, hover, range, i < Board.HOME && (occupied & (1 << i)) != 0);
        buffers.draw();
    }

    private static void hex(VertexConsumer out, Matrix4f m, int i, int hover, int range, boolean occupied) {
        boolean home = i < Board.HOME;
        boolean focus = i == hover;
        int edge = home ? 0xaaefffd8 : 0x55fff3c1;
        int body = home ? 0x302498a6 : 0x07fdb964;
        float inset = .975f;
        if (occupied) {
            edge = 0xdfff8780;
            body = focus ? 0xb5b52924 : 0x6a802b2a;
        } else if (focus) {
            edge = range > 0 ? 0xfffff9d0 : 0xffffe477;
            body = range > 0 ? 0xcaffab32 : 0x80ffd538;
            inset = .92f;
        } else if (range > 0) {
            if (Board.distance(hover, i) <= range) {
                edge = 0xee91f8ff;
                body = 0x9265daff;
                inset = .957f;
            } else if (home) {
                edge = 0xbe91b6ff;
                body = 0x795677c9;
            } else return;
        }
        for (int j = 0; j < 6; j++) {
            int k = (j + 1) % 6;
            corner(out, m, i, j, inset, edge);
            corner(out, m, i, k, inset, edge);
            corner(out, m, i, k, 1, edge);
            corner(out, m, i, j, 1, edge);
        }
        for (int q = 0; q < 2; q++) {
            for (int k = 0; k < 4; k++) corner(out, m, i, (6 - q * 3 - k) % 6, inset, body);
        }
    }

    // Adjacent allies swapping cells follow opposite arcs. Use the same ground
    // positions for their models, shadows, health bars and attached effects.
    static final class Positions {
        final float[] x = new float[Board.SIZE], z = new float[Board.SIZE];
        private final boolean[] passing = new boolean[Board.SIZE];

        void update(List<Unit> units, List<Unit> last) {
            for (Unit u : units) {
                int id = u.id();
                passing[id] = false;
                if (id >= last.size() || u.exchanged() || u.hp() <= 0) continue;
                int from = last.get(id).cell();
                if (Board.distance(from, u.cell()) != 1) continue;
                for (Unit v : units) {
                    if (v.cell() == from && v.enemy() == u.enemy() && v.hp() > 0 && v.id() < last.size()
                            && last.get(v.id()).cell() == u.cell()) {
                        passing[id] = true;
                        break;
                    }
                }
            }
        }

        void sample(Unit u, Unit prev, float t) {
            float x0 = Board.x(prev.cell()), z0 = Garden.z(prev.cell());
            float dx = Board.x(u.cell()) - x0, dz = Garden.z(u.cell()) - z0;
            float bend = passing[u.id()] ? 1.15f * t * (1 - t) : 0;
            x[u.id()] = x0 + dx * t - dz * bend;
            z[u.id()] = z0 + dz * t + dx * bend;
        }
    }

    private final Positions positions = new Positions();
    private final SkillEffects effects = new SkillEffects();
    private final Fighter[] actors = new Fighter[Board.SIZE];

    private static final class Fighter {
        float attack = -20, move = -20, damage = -20, stride;
        float yaw, targetYaw, previousTime;
        float changed = -20, shieldChanged = -20;
        int healthChange, beforeHp, beforeShield;
        float labelY;
        int barX, barY, barHp, barShield, tauntWidth;
        boolean marked;
        boolean skill;

        Fighter(Unit u, float time) {
            yaw = targetYaw = (u.enemy() ? 0 : 180) + Board.x(u.cell()) * (u.enemy() ? -5 : 5);
            previousTime = time;
        }

        // Sub-pixel motion and changes to the animation clock do not move a GUI pixel.
        boolean layout(int x, int y, int hp, int shield, boolean exposed, int taunt) {
            if (barX == x && barY == y && barHp == hp && barShield == shield
                    && marked == exposed && tauntWidth == taunt) return false;
            barX = x;
            barY = y;
            barHp = hp;
            barShield = shield;
            marked = exposed;
            tauntWidth = taunt;
            return true;
        }

        void update(Unit u, Unit before, float time) {
            if (u.aim() >= 0) {
                skill = u.skill();
                attack = time;
                face(u.cell(), u.aim());
                if (isBlink(u)) yaw = targetYaw;
            } else if (!u.exchanged() && before.cell() != u.cell()) {
                move = time;
                face(before.cell(), u.cell());
            }
            if (before.shield() != u.shield()) {
                beforeShield = before.shield();
                shieldChanged = time + .205f;
            }
            if (before.hp() != u.hp()) {
                beforeHp = before.hp();
                healthChange = u.hp() - before.hp();
                changed = time + .205f;
                if (healthChange < 0) damage = changed;
            }
        }

        private void face(int from, int to) {
            targetYaw = (float) Math.toDegrees(Math.atan2(x(to) - x(from), (y(to) - y(from)) / Garden.SIN));
        }

        void render(MatrixStack m, VertexConsumerProvider buffers, Unit u, float px, float py, float height, float time, float pop) {
            float dt = Math.min(.1f, time - previousTime);
            previousTime = time;
            yaw += MathHelper.wrapDegrees(targetYaw - yaw) * Math.min(1, 16 * dt);
            float moving = MathHelper.clamp((move + .4f - time) * 10, 0, 1);
            stride += moving * dt * 1.25f;
            float attackPhase = (time - attack) / (skill ? .82f : .68f);
            if (attackPhase >= 1) attackPhase = -1;
            float hurt = time < damage ? 0 : MathHelper.clamp(1 - (time - damage) * 5, 0, 1);
            float thrust = attackPhase < 0 ? 0 : MathHelper.sin(Math.min(1, attackPhase * 1.8f) * MathHelper.PI);
            float reach = (u.piece().form().range == 1 ? 12 : 4) * thrust - 4 * hurt;
            float radians = yaw * MathHelper.RADIANS_PER_DEGREE;
            float size = step(u.cell()) * (.72f + .05f * u.piece().stars());
            float z = (float) Garden.groundZ(py + MathHelper.cos(radians) * reach * Garden.SIN);
            float x = (float) Garden.groundX(px + MathHelper.sin(radians) * reach, z);
            m.push();
            m.translate(x, .025f + height + .62f * pop, z);
            if (pop > 0) {
                float scale = 1 + .18f * pop;
                m.scale(scale, scale, scale);
            }
            CombatModels.draw(m, buffers, u.piece().form(), size / Garden.scale(z), yaw,
                    time + u.id() * .47f, stride, moving, attackPhase, skill, hurt, Garden.light(x, z));
            m.pop();
        }
    }

    void close() {
        bars.close();
        barsDirty = true;
    }

    void update(View game, List<Unit> previous, float time) {
        // Changes to stars, charge, ring time and the set of units arrive with a snapshot.
        barsDirty = true;
        positions.update(game.units(), previous);
        effects.update(game.units(), previous, time);
        for (Unit u : game.units()) {
            if (actors[u.id()] == null || previous.size() <= u.id() || game.phase() == Phase.PLAN)
                actors[u.id()] = new Fighter(u, time);
            if (previous.size() > u.id()) actors[u.id()].update(u, previous.get(u.id()), time);
        }
    }

    void renderWorld(MatrixStack m, VertexConsumerProvider.Immediate buffers, View view, List<Unit> last,
                     float progress, float time, int draggedSlot) {
        var shadows = buffers.getBuffer(RenderLayer.getEntityTranslucent(SHADOW));
        var entry = m.peek();
        for (Unit u : view.units()) {
            positions.sample(u, previous(last, u), travel(u, progress));
            if (u.cell() == draggedSlot && draggedSlot < Board.HOME) continue;
            if (u.hp() <= 0 && time >= actors[u.id()].changed + .085f) continue;
            float x = positions.x[u.id()], z = positions.z[u.id()];
            for (int i = 0; i < 4; i++) {
                float sx = i >= 2 ? 1 : -1;
                float sz = i == 0 || i == 3 ? -1 : 1;
                shadows.vertex(entry.getPositionMatrix(), x + sx * .57f, .014f, z + sz * .57f).color(0x48000000)
                        .texture((sx + 1) * .5f, (sz + 1) * .5f).overlay(0, 10).light(0xf000f0)
                        .normal(entry.getNormalMatrix(), 0, 1, 0).next();
            }
        }
        buffers.draw();
        if (selectedBond != null && (!BoardShaders.shadersEnabled() || BoardShaders.cameraPass())) {
            SkillEffects.highlightBond(m, buffers, view.units(), positions, selectedBond, draggedSlot, time);
        }
        long now = Util.getMeasuringTimeMs();
        for (Unit u : view.units()) {
            if (u.cell() == draggedSlot && draggedSlot < Board.HOME) continue;
            if (u.hp() <= 0 && time >= actors[u.id()].changed + .085f) continue;
            float travel = travel(u, progress);
            float z = positions.z[u.id()];
            float px = Garden.x(positions.x[u.id()], z);
            float py = Garden.y(z);
            float height = leaping(u) ? 5.6f * travel * (1 - travel) : 0;
            float pop = view.phase() == Phase.PLAN ? UpgradeEffects.bounce(upgrades.progress(u.cell(), u.piece(), now)) : 0;
            actors[u.id()].render(m, buffers, u, px, py, height, time, pop);
        }
        buffers.draw();
        effects.render(m, buffers, view.units(), last, positions, progress, time);
    }

    void drawLabels(DrawContext ctx, View view, List<Unit> last, float progress, int draggedSlot, float time) {
        if (view.units().isEmpty()) return;
        ctx.getMatrices().translate(0, 0, 200);
        boolean planning = view.phase() == Phase.PLAN;
        boolean hasText = planning;
        long now = Util.getMeasuringTimeMs();
        for (int i = 0; i < view.units().size(); i++) {
            Unit u = view.units().get(i);
            Fighter f = actors[u.id()];
            if (planning) {
                int hp = draggedSlot < Board.HOME && u.cell() == draggedSlot ? 0 : u.hp();
                int top = Math.max(56, Math.round(y(u.cell()) - step(u.cell()) * (.71f + .04f * u.piece().stars())) - 19);
                float pop = UpgradeEffects.bounce(upgrades.progress(u.cell(), u.piece(), now));
                top = Math.max(209, top - Math.round(30 * pop));
                barsDirty |= f.layout(Math.round(x(u.cell())), top, hp, u.shield(), false, -1);
                continue;
            }
            float travel = travel(u, progress);
            positions.sample(u, previous(last, u), travel);
            float z = positions.z[u.id()];
            int x = (int) Garden.x(positions.x[u.id()], z);
            f.labelY = Garden.y(z);
            if (leaping(u)) f.labelY -= 45f * travel * (1 - travel);
            hasText |= time >= f.changed && time - f.changed < .49f;
            int hp = time < f.changed ? f.beforeHp : u.hp();
            float lift = u.piece().form().summon() ? .55f : .76f + .04f * u.piece().stars();
            int y = Math.max(58, (int) (f.labelY - step(u.cell()) * lift));
            int shield = time < f.shieldChanged ? f.beforeShield : u.shield();
            boolean marked = u.markedTicks() > progress * Board.STEP_TICKS;
            int taunt = SkillEffects.taunted(u, progress)
                    ? Math.round(44f * (u.tauntTicks() - progress * Board.STEP_TICKS) / u.tauntDuration()) : -1;
            barsDirty |= f.layout(x, y, hp, shield, marked, taunt);
            hasText |= hp > 0 && f.skill && time - f.attack < .60f;
        }
        if (barsDirty) {
            bars.begin();
            for (int i = 0; i < view.units().size(); i++) {
                Unit u = view.units().get(i);
                Fighter f = actors[u.id()];
                if (f.barHp <= 0) continue;
                if (planning) bars.plan(u, f.barX, f.barY);
                else bars.combat(u, f.barX, f.barY, f.barHp, f.barShield, f.marked, f.tauntWidth, view.phase() == Phase.FIGHT);
            }
            bars.upload();
            barsDirty = false;
        }
        bars.draw(ctx);
        if (selectedBond != null) {
            int color = (175 + Math.round(75 * MathHelper.sin(time * 5))) << 24 | 0x64caff;
            for (Unit u : view.units()) {
                Fighter f = actors[u.id()];
                if (u.enemy() || f.barHp <= 0 || !selectedBond.includes(u.piece().form())) continue;
                UnitBars.highlight(ctx, u, f.barX, f.barY, view.phase(), color);
            }
        }
        if (!hasText) return;
        for (int i = 0; i < view.units().size(); i++) {
            Unit u = view.units().get(i);
            Fighter f = actors[u.id()];
            int x = f.barX;
            if (planning) {
                if (f.barHp > 0) {
                    TableScreen.pieceName(ctx, u.piece(), x, f.barY + 2, 59, 1.38f);
                    UpgradeEffects.glints(ctx, x, (int) y(u.cell()) - 24,
                            upgrades.progress(u.cell(), u.piece(), now), u.piece().stars());
                }
                continue;
            }
            if (f.barHp > 0 && f.skill && time - f.attack < .60f) {
                String title = u.piece().form().ability.name.getString();
                int pixels = MinecraftClient.getInstance().textRenderer.getWidth(title);
                float scale = Math.min(1.42f, 72f / Math.max(1, pixels));
                int half = Math.round(pixels * scale * .5f) + 4;
                int top = Math.max(49, f.barY - (f.marked && f.tauntWidth >= 0 ? 27 : 21));
                ctx.fill(x - half, top, x + half, top + 16, 0xdc191322);
                TableScreen.label(ctx, title, x, top + 2, scale, 0xffff95, true);
            }
            float elapsed = time - f.changed;
            if (elapsed >= 0 && elapsed < .49f) {
                boolean heal = f.healthChange > 0;
                int px = x + (u.id() % 2 == 0 ? 26 : -26);
                int py = (int) (f.labelY - 29 - elapsed * 48);
                TableScreen.label(ctx, (heal ? "+" : "") + f.healthChange, px, py, 1.7f, heal ? 0xb6ff87 : 0xfff1b0, true);
            }
        }
    }

    private static boolean leaping(Unit u) {
        return u.skill() && u.piece().form().skill == Form.Skill.LEAP;
    }

    static float travel(Unit u, float progress) {
        // Teleport at contact. The model, shadow, status icons and nameplate move together.
        if (u.exchanged()) return progress < .68f ? 0 : 1;
        return leaping(u) ? Math.min(1, progress / .68f) : progress;
    }

    private static Unit previous(List<Unit> last, Unit unit) {
        return last.size() > unit.id() && !isBlink(unit) ? last.get(unit.id()) : unit;
    }

    private static boolean isBlink(Unit unit) {
        return unit.piece().form().skill == Form.Skill.BLINK && unit.skill();
    }
}
