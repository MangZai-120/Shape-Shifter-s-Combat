package net.jackcooper.shape_shifters_combat.client;

import java.util.List;
import net.jackcooper.shape_shifters_combat.Wire.Unit;
import net.jackcooper.shape_shifters_combat.Wire.View;
import net.jackcooper.shape_shifters_combat.Wire.Phase;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;

final class Court {
    private static final int[] TEAM = {0xff86df46, 0xffff6154};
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

    static void drawGrid(MatrixStack matrices, VertexConsumerProvider.Immediate buffers, int hover, int range) {
        VertexConsumer out = buffers.getBuffer(RenderLayer.getDebugQuads());
        Matrix4f position = matrices.peek().getPositionMatrix();
        for (int i = 0; i < Board.SIZE; i++) hex(out, position, i, hover, range);
        buffers.draw();
    }

    private static void hex(VertexConsumer out, Matrix4f m, int i, int hover, int range) {
        boolean home = i < Board.HOME;
        boolean focus = i == hover;
        int edge = home ? 0xaaefffd8 : 0x55fff3c1;
        int body = home ? 0x302498a6 : 0x07fdb964;
        float inset = .975f;
        if (focus) {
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

    // Each original fighter can call up to two companions over a whole battle.
    private final SkillEffects effects = new SkillEffects();
    private final Fighter[] actors = new Fighter[2 * Board.MAX_LEVEL * 3];

    private static final class Fighter {
        float attack = -20, move = -20, damage = -20, stride;
        float yaw, targetYaw, previousTime;
        float changed = -20, shieldChanged = -20;
        int healthChange, beforeHp, beforeShield;
        boolean skill;

        Fighter(Unit u, float time) {
            yaw = targetYaw = (u.enemy() ? 0 : 180) + Board.x(u.cell()) * (u.enemy() ? -5 : 5);
            previousTime = time;
        }

        void update(Unit u, Unit before, float time) {
            if (u.aim() >= 0) {
                skill = u.skill();
                attack = time;
                face(u.cell(), u.aim());
                if (isBlink(u)) yaw = targetYaw;
            } else if (before.cell() != u.cell()) {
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

        void render(MatrixStack m, VertexConsumerProvider buffers, Unit u, float px, float py, float height, float time) {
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
            m.translate(x, .025f + height, z);
            CombatModels.draw(m, buffers, u.piece().form(), size / Garden.scale(z), yaw,
                    time + u.id() * .47f, stride, moving, attackPhase, skill, hurt, Garden.light(x, z));
            m.pop();
        }
    }

    void update(View game, List<Unit> previous, float time) {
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
            if (u.cell() == draggedSlot && draggedSlot < Board.HOME) continue;
            if (u.hp() <= 0 && time >= actors[u.id()].changed + .085f) continue;
            Unit prev = previous(last, u);
            float travel = travel(u, progress);
            float x = MathHelper.lerp(travel, Board.x(prev.cell()), Board.x(u.cell()));
            float z = MathHelper.lerp(travel, Garden.z(prev.cell()), Garden.z(u.cell()));
            for (int i = 0; i < 4; i++) {
                float sx = i >= 2 ? 1 : -1;
                float sz = i == 0 || i == 3 ? -1 : 1;
                shadows.vertex(entry.getPositionMatrix(), x + sx * .57f, .014f, z + sz * .57f).color(0x48000000)
                        .texture((sx + 1) * .5f, (sz + 1) * .5f).overlay(0, 10).light(0xf000f0)
                        .normal(entry.getNormalMatrix(), 0, 1, 0).next();
            }
        }
        buffers.draw();
        for (Unit u : view.units()) {
            if (u.cell() == draggedSlot && draggedSlot < Board.HOME) continue;
            if (u.hp() <= 0 && time >= actors[u.id()].changed + .085f) continue;
            Unit prev = previous(last, u);
            float travel = travel(u, progress);
            float px = MathHelper.lerp(travel, x(prev.cell()), x(u.cell()));
            float py = MathHelper.lerp(travel, y(prev.cell()), y(u.cell()));
            float height = leaping(u) ? 5.6f * travel * (1 - travel) : 0;
            actors[u.id()].render(m, buffers, u, px, py, height, time);
        }
        buffers.draw();
        effects.render(m, buffers, view.units(), last, progress, time);
    }

    private static void planningLabel(DrawContext ctx, Unit u, int x, int feet) {
        // Keep the back row below the round timer and the whole label within one column.
        int top = Math.max(56, Math.round(feet - step(u.cell()) * (.71f + .04f * u.piece().stars())) - 19);
        ctx.fill(x - 32, top, x + 32, top + 21, 0xd9131013);
        TableScreen.pieceName(ctx, u.piece(), x, top + 2, 59, 1.38f);
        int bar = x - 29;
        for (int n = 0; n < u.piece().stars(); n++, bar += 6) {
            ctx.fill(bar, top + 15, bar + 4, top + 19, 0xffffda5a);
        }
        healthBar(ctx, u, u.hp(), u.shield(), bar + 1, x + 29, top + 15);
    }

    private static void healthBar(DrawContext ctx, Unit unit, int hp, int shield, int left, int right, int top) {
        int width = right - left;
        // Keep the normal HP scale until the combined pool overflows, then fit both
        // segments in the same slot. Reserve a pixel for even the last point of shield.
        int capacity = Math.max(unit.max(), hp + shield);
        int hpWidth = MathHelper.clamp(Math.round((float) width * hp / capacity), 1, shield > 0 ? width - 1 : width);
        int end = left + hpWidth;
        ctx.fill(left, top, end, top + 4, TEAM[unit.enemy() ? 1 : 0]);
        ctx.fill(left, top, end, top + 1, 0x7cffffff);
        int shieldEnd = end;
        if (shield > 0) {
            shieldEnd = Math.max(end + 1, left + Math.round((float) width * (hp + shield) / capacity));
            int span = shieldEnd - end;
            ctx.fill(end, top, shieldEnd, top + 4, 0xff31dcff);
            if (span >= 2) ctx.fill(end, top, end + span / 2, top + 4, 0xff3782ff);
            if (span >= 5) ctx.fill(end + span / 3, top, end + span * 2 / 3, top + 4, 0xff27adff);
            ctx.fill(end, top, shieldEnd, top + 1, 0x90cfffff);
        }
        // Keep every 100-HP division visible without erasing a one-pixel shield.
        for (int mark = 100; mark < unit.max(); mark += 100) {
            int x = left + MathHelper.clamp(Math.round((float) width * mark / capacity), 1, width - 2);
            int notch = x >= end && x < shieldEnd ? 2 : 0;
            ctx.fill(x, top + notch, x + 1, top + 4, 0xff000000);
        }
    }

    void drawLabels(DrawContext ctx, View view, List<Unit> last, float progress, int draggedSlot, float time) {
        ctx.getMatrices().translate(0, 0, 200);
        for (Unit u : view.units()) {
            if (view.phase() == Phase.PLAN) {
                if (draggedSlot >= Board.HOME || u.cell() != draggedSlot)
                    planningLabel(ctx, u, Math.round(x(u.cell())), Math.round(y(u.cell())));
                continue;
            }
            Unit prev = previous(last, u);
            float travel = travel(u, progress);
            float px = MathHelper.lerp(travel, x(prev.cell()), x(u.cell()));
            float py = MathHelper.lerp(travel, y(prev.cell()), y(u.cell()));
            if (leaping(u)) py -= 45f * travel * (1 - travel);
            Fighter f = actors[u.id()];
            int hp = time < f.changed ? f.beforeHp : u.hp();
            if (hp > 0) {
                int x = (int) px;
                int y = Math.max(58, (int) (py - step(u.cell()) * (u.piece().form().summon() ? .55f : .76f + .04f * u.piece().stars())));
                ctx.fill(x - 24, y, x + 24, y + 8, 0xff1c1613);
                int shield = time < f.shieldChanged ? f.beforeShield : u.shield();
                healthBar(ctx, u, hp, shield, x - 22, x + 22, y + 2);
                if (view.phase() == Phase.FIGHT && u.goal() > 0) {
                    ctx.fill(x - 24, y + 8, x + 24, y + 12, 0xff1c1613);
                    if (u.ringTicks() > 0) {
                        ctx.fill(x - 22, y + 8, x - 22 + 44 * u.ringTicks() / 100, y + 10, 0xff25ecff);
                    } else {
                        for (int n = 0; n < u.goal(); n++) {
                            ctx.fill(x - 22 + n * 44 / u.goal(), y + 8, x - 23 + (n + 1) * 44 / u.goal(),
                                    y + 10, n < u.charge() ? 0xff69c4ff : 0xff5c5551);
                        }
                    }
                }
                for (int j = 0; j < u.piece().stars(); j++) {
                    int sx = x - 27 - j * 6;
                    ctx.fill(sx - 4, y, sx + 3, y + 8, 0xff271909);
                    ctx.fill(sx - 3, y + 3, sx + 2, y + 5, 0xffffce39);
                    ctx.fill(sx - 2, y + 1, sx + 1, y + 7, 0xffffe544);
                }
                if (u.bindLockTicks() > 0) {
                    ctx.fill(x + 13, y - 6, x + 23, y - 1, u.stun() > 0 ? 0xff8dc3fe : 0xff544888);
                }
                if (u.markedTicks() > 0) {
                    ctx.fill(x - 4, y - 10, x + 4, y - 7, 0xffff5263);
                    ctx.fill(x - 2, y - 7, x + 2, y - 5, 0xffff985c);
                }
                if (SkillEffects.taunted(u, progress)) {
                    int remaining = Math.round(44f * (u.tauntTicks() - progress * Board.STEP_TICKS) / Board.TAUNT_TICKS);
                    int barY = u.bindLockTicks() > 0 || u.markedTicks() > 0 ? y + 12 : y - 4;
                    ctx.fill(x - 23, barY, x + 23, barY + 4, 0xff142635);
                    ctx.fill(x - 22, barY + 1, x - 22 + remaining, barY + 3, 0xff49e1ff);
                    ctx.fill(x + 25, y - 4, x + 34, y + 10, 0xff19374a);
                    ctx.fill(x + 28, y - 2, x + 31, y + 4, 0xffffce51);
                    ctx.fill(x + 28, y + 5, x + 31, y + 8, 0xffffce51);
                }
                if (f.skill && time - f.attack < .60f) {
                    String title = I18n.translate(u.piece().form().skill.translationKey);
                    int pixels = MinecraftClient.getInstance().textRenderer.getWidth(title);
                    float scale = Math.min(1.42f, 72f / Math.max(1, pixels));
                    int half = Math.round(pixels * scale * .5f) + 4;
                    int top = Math.max(49, y - (u.markedTicks() > 0 ? 27 : 21));
                    ctx.fill(x - half, top, x + half, top + 16, 0xdc191322);
                    TableScreen.label(ctx, title, x, top + 2, scale, 0xffff95, true);
                }
            }
            float elapsed = time - f.changed;
            if (elapsed >= 0 && elapsed < .49f) {
                boolean heal = f.healthChange > 0;
                int x = (int) px + (u.id() % 2 == 0 ? 26 : -26);
                int y = (int) (py - 29 - elapsed * 48);
                TableScreen.label(ctx, (heal ? "+" : "") + f.healthChange, x, y, 1.7f, heal ? 0xb6ff87 : 0xfff1b0, true);
            }
        }
    }

    private static boolean leaping(Unit u) {
        return u.skill() && u.piece().form() == Form.JUMPER;
    }

    static float travel(Unit u, float progress) {
        return leaping(u) ? Math.min(1, progress / .68f) : progress;
    }

    private static Unit previous(List<Unit> last, Unit unit) {
        return last.size() > unit.id() && !isBlink(unit) ? last.get(unit.id()) : unit;
    }

    private static boolean isBlink(Unit unit) {
        return unit.piece().form() == Form.SPIRIT && unit.skill();
    }
}
