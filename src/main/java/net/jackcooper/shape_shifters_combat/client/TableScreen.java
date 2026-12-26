package net.jackcooper.shape_shifters_combat.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.jackcooper.shape_shifters_combat.ShapeShiftersCombat;
import net.jackcooper.shape_shifters_combat.Wire;
import net.jackcooper.shape_shifters_combat.Wire.Directory;
import net.jackcooper.shape_shifters_combat.Wire.Guest;
import net.jackcooper.shape_shifters_combat.Wire.Lobby;
import net.jackcooper.shape_shifters_combat.Wire.Phase;
import net.jackcooper.shape_shifters_combat.Wire.Seat;
import net.jackcooper.shape_shifters_combat.Wire.Unit;
import net.jackcooper.shape_shifters_combat.Wire.View;
import net.jackcooper.shape_shifters_combat.game.Board;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.jackcooper.shape_shifters_combat.game.Card;
import net.jackcooper.shape_shifters_combat.game.Catalog;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.jackcooper.shape_shifters_combat.game.Piece;
import net.jackcooper.shape_shifters_combat.game.RoomSettings;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;

final class TableScreen extends Screen {
    static final int INK = 0x262626, PAPER = 0x383838, MINT = 0x166528, GOLD = 0x804600;
    static final int MUTED = 0x515151, RED = 0x98251b, SURFACE = 0xffffff;
    private static final int[] COST = {0xf2e8cd, 0xf2f2f2, 0x84f47d, 0xabafff, 0xffda5b};
    private static final int SEARCH_X = 526, SEARCH_Y = 188;
    private static final int W = 1080, H = 608;
    private static final int BENCH_X = 229, BENCH_Y = 492, BENCH_STEP = 78, BENCH_HEIGHT = 79;
    private static final int SELL_X = 875, SELL_Y = 542, SELL_W = 176, SELL_H = 43;
    private static final int SHOP_X = 215, SHOP_Y = 56, SHOP_W = 561, SHOP_H = 148;
    private static final int SHOP_Z = 170;
    // Preview models add their own depth on top of the shop, including animated geometry.
    private static final int POPUP_Z = SHOP_Z + 256;
    private static final int LEFT_SELL = 29, DROP_Y = 493, DROP_H = 92;
    private record Grab(int slot, Piece piece, int x, int y) {}
    private record RivalBond(Bond bond, int count, int level, int x, int y, int width) {}
    private record Hit(int x, int y, int w, int h, Runnable run) {
        boolean has(double px, double py) { return px >= x && px < x + w && py >= y && py < y + h; }
    }

    final UUID room;
    private final List<Hit> controls = new ArrayList<>();
    private final long origin = Util.getMeasuringTimeMs();
    private final Court court = new Court();
    private final TablePanels panels = new TablePanels();
    private List<Bond> bondOrder = List.of();
    private final List<RivalBond> rivalBonds = new ArrayList<>(6);
    private int rivalPage, rivalPages;
    private RivalBond hoveredRival;
    private final BattleAudio audio = new BattleAudio();
    final TableMusic music = new TableMusic();
    private Catalog catalog;
    private int bondPage;
    private View game;
    private Lobby lobby;
    private LobbyChat chat;
    private final PackPanel packs = new PackPanel(this);
    private boolean roomOptions;
    private List<Integer> seatOrder = List.of();
    private TextFieldWidget search;
    private int directoryTab;
    private String sentSearch;
    private Guest removeFriend;
    private List<Unit> previous = List.of();
    private long step, fightStarted;
    private long frameTime = Long.MIN_VALUE;
    private int mouseX, mouseY;
    private Grab grab;
    private boolean shop, help, exiting, moved, drafting;
    private final Piece[] offers = new Piece[Board.SHOP_SIZE];
    private boolean shopCached;
    private Card hoveredCard;
    private Piece tooltip;
    private Unit tooltipUnit;
    private Bond hoveredBond;
    private float time;

    TableScreen(Wire.State state, Catalog catalog) {
        super(Text.translatable("shape_shifters_combat.title"));
        this.room = state.room();
        update(state, catalog);
    }

    void update(Wire.State state, Catalog catalog) {
        frameTime = Long.MIN_VALUE;
        if (this.catalog != catalog) {
            this.catalog = catalog;
            bondPage = 0;
            panels.invalidate();
        }
        View next = state.game();
        long now = Util.getMeasuringTimeMs();
        boolean changedView = next != null && (game == null || game.watching() != next.watching());
        boolean unitsChanged = next != null && (changedView || !game.units().equals(next.units()));
        if (next == null || changedView || next.round() != game.round()) {
            court.selectedBond = null;
            rivalPage = 0;
        }
        if (next != null) {
            chat = null;
            search = null;
            roomOptions = false;
            removeFriend = null;
            if (changedView) {
                audio.clear();
                court.upgrades.clear();
                controls.clear();
                panels.invalidate();
                step = 0;
                shop = false;
            }
            if (game == null) WorldFormVoices.stopPlaying();
            for (int i = 0; i < offers.length; i++) {
                Form form = next.spectating() ? null : next.shop()[i];
                if (form == null) offers[i] = null;
                else if (offers[i] == null || offers[i].form() != form) offers[i] = new Piece(form, 1);
            }
            if (game == null || next.phase() != game.phase() || next.round() != game.round() || next.opponent() != game.opponent()
                    || !next.seats().equals(game.seats()) || next.coins() != game.coins() || !next.cards().equals(game.cards())
                    || next.xp() != game.xp() || !Arrays.equals(next.slots(), game.slots())
                    || shopCached && (!Arrays.equals(next.shop(), game.shop())
                    || !Arrays.equals(next.shopHints(), game.shopHints()))) panels.invalidate();
            if (changedView || game.phase() != next.phase() || game.round() != next.round()) {
                grab = null;
                shop = shop && next.phase() == Phase.FIGHT && next.seats().get(next.me()).rank() == 0;
                help = exiting = false;
                drafting = !next.spectating() && !next.offers().isEmpty();
                previous = List.of();
                if (next.phase() == Phase.FIGHT) fightStarted = step = now;
                else if (next.phase() == Phase.PLAN) fightStarted = 0;
                if (client != null && !next.spectating() && next.phase() != Phase.FIGHT) sound(1.35f);
            }
            if (next.offers().isEmpty() && drafting) {
                drafting = false;
                if (next.phase() == Phase.PLAN && next.round() == 1 && next.units().isEmpty()) shop = true;
            }
            if (!changedView && game.phase() == Phase.FIGHT && unitsChanged) {
                previous = game.units();
                step = now;
                if (client != null) audio.onStep(next.units(), step, next.stepTicks());
            }
        }
        boolean refreshCourt = next != null && (unitsChanged || game.phase() != next.phase());
        game = next;
        if (refreshCourt) court.update(next, previous, animationTime(now));
        lobby = state.lobby();
        if (packs.active() && (lobby == null || lobby.seconds() >= 0)) controls.clear();
        packs.update(lobby);
        if (lobby != null && lobby.seconds() >= 0) {
            roomOptions = help = false;
            removeFriend = null;
        }
        if (grab != null && (!canDrag(grab.slot()) || !grab.piece().equals(game.slots()[grab.slot()]))) grab = null;
    }

    void promote(List<Wire.Promotion> events) {
        if (game == null) return;
        int stars = 0;
        for (Wire.Promotion event : events) {
            court.upgrades.add(event, game);
            if (!game.spectating() && event.seat() == game.me()) stars = Math.max(stars, event.piece().stars());
        }
        if (stars > 0) {
            client.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.ENTITY_PLAYER_LEVELUP,
                    stars == 3 ? 1.32f : 1.75f, stars == 3 ? .52f : .36f));
        }
    }

    private void sound(float pitch) {
        client.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.UI_BUTTON_CLICK.value(), pitch, .45f));
    }

    private void send(String action) { send(action, 0, 0, ""); }
    private void send(String action, int a, int b, String target) {
        if (("queue".equals(action) || "lobby_ready".equals(action) || "start".equals(action))
                && !PackPanel.ready()) return;
        ClientPlayNetworking.send(Wire.ACTION, Wire.write(new Wire.Command(room, action, a, b, target)));
    }

    private float scale() { return Math.min(width / (float) W, height / (float) H); }
    private int ux(double x) { return (int) ((x - width * .5) / scale() + W * .5); }
    private int uy(double y) { return (int) ((y - height * .5) / scale() + H * .5); }

    @Override public boolean shouldPause() { return false; }

    boolean fighting() { return game != null && game.phase() == Phase.FIGHT; }

    boolean showingPanels() { return game != null && lobby == null; }

    @Override public void removed() {
        court.close();
        panels.close();
        music.close();
        audio.clear();
        Garden.clear();
        super.removed();
    }

    @Override protected void init() {
        frameTime = Long.MIN_VALUE;
        panels.invalidate();
        grab = null;
    }

    void reloadPanels() {
        panels.invalidate();
        if (chat != null) chat.invalidate();
    }

    private int draggedSlot() { return grab != null && moved ? grab.slot() : -1; }

    // Iris may render shadows before the camera. The HUD follows both world passes.
    void beginFrame() {
        frameTime = Util.getMeasuringTimeMs();
    }

    private long frameTime() {
        return frameTime == Long.MIN_VALUE ? Util.getMeasuringTimeMs() : frameTime;
    }

    // A movement step in the original clips lasts 0.30 seconds. Slow their clocks together
    // while leaving the shop, lobby and planning animations at normal speed.
    private float animationTime(long now) {
        if (fightStarted == 0) return (now - origin) * .001f;
        return (fightStarted - origin) * .001f + (now - fightStarted) * .001f * (6f / game.stepTicks());
    }

    private float progress(long now) {
        return Math.min(1, (now - step) / (50f * game.stepTicks()));
    }

    void renderUnits(MatrixStack m, VertexConsumerProvider.Immediate buffers) {
        if (game == null) return;
        if ((game.phase() == Phase.PLAN || fighting() && draggedSlot() >= Board.HOME)
                && (!BoardShaders.shadersEnabled() || BoardShaders.cameraPass())) {
            // The world pass precedes Screen.render. Sample the current pointer before drawing the floor.
            var window = client.getWindow();
            int x = ux((int) (client.mouse.getX() * width / window.getWidth()));
            int y = uy((int) (client.mouse.getY() * height / window.getHeight()));
            int cell = placementCell(hoveredCell(x, y, Board.SIZE));
            Court.drawGrid(m, buffers, cell, previewRange(cell), fighting() ? game.nextBoard() : 0);
        }
        long now = frameTime();
        court.renderWorld(m, buffers, game, previous, progress(now), animationTime(now), draggedSlot(), now);
    }

    @Override public void render(DrawContext ctx, int mx, int my, float delta) {
        int side = (int) Math.ceil((width - W * scale()) * .5);
        int top = (int) Math.ceil((height - H * scale()) * .5);
        if (side > 0) {
            ctx.fill(0, 0, side, height, 0xff181818);
            ctx.fill(width - side, 0, width, height, 0xff181818);
        }
        if (top > 0) {
            ctx.fill(0, 0, width, top, 0xff181818);
            ctx.fill(0, height - top, width, height, 0xff181818);
        }
        var m = ctx.getMatrices();
        m.push();
        // Keep popups inside the GUI depth range at high resolutions.
        m.translate((width - W * scale()) * .5f, (height - H * scale()) * .5f, 60);
        m.scale(scale(), scale(), 1);
        mouseX = ux(mx);
        mouseY = uy(my);
        controls.clear();
        tooltip = null;
        tooltipUnit = null;
        hoveredCard = null;
        hoveredBond = null;
        hoveredRival = null;
        long now = frameTime();
        frameTime = Long.MIN_VALUE;
        time = (now - origin) * .001f;
        if (lobby != null) {
            if (packs.takePrompt()) openPacks();
            if (packs.active()) packs.draw(ctx);
            else drawLobby(ctx);
        } else if (game != null) drawGame(ctx, now);
        m.translate(0, 0, POPUP_Z);
        if (help || exiting) {
            controls.clear();
            ctx.fill(0, 0, W, H, 0xb509151e);
            if (exiting) confirm(ctx);
            else instructions(ctx);
        } else if (hoveredCard != null) {
            panel(ctx, 554, 58, 284, 62);
            Vanilla.item(ctx, cardIcon(hoveredCard), 565, 71, 34);
            fit(ctx, hoveredCard.name.getString(), 608, 66, 215, 1.65f, GOLD);
            wrapped(ctx, hoveredCard.description.getString(), 608, 82, 215, 34, 1.38f, PAPER, false);
        } else if (hoveredRival != null) {
            drawRivalTip(ctx, hoveredRival);
        } else if (hoveredBond != null || tooltip != null) {
            if (hoveredBond != null) drawBondTip(ctx, hoveredBond);
            else drawTip(ctx);
        }
        ctx.draw();
        m.pop();
    }

    static void label(DrawContext ctx, String text, int x, int y, float size, int color, boolean center) {
        var font = MinecraftClient.getInstance().textRenderer;
        var m = ctx.getMatrices();
        m.push();
        m.translate(x, y, 1);
        m.scale(size, size, 1);
        ctx.drawText(font, text, center ? -font.getWidth(text) / 2 : 0, 0, color | 0xff000000, (color & 0xffffff) > 0xa00000);
        m.pop();
    }

    static void pieceName(DrawContext ctx, Piece piece, int x, int y, int width, float size) {
        String name = piece.form().shortName.getString();
        int pixels = MinecraftClient.getInstance().textRenderer.getWidth(name);
        label(ctx, name, x, y, Math.min(size, width / (float) Math.max(1, pixels)), 0xffffff, true);
    }

    private void center(DrawContext c, String text, int x, int y, float size, int color) {
        label(c, text, x, y, size, color, true);
    }

    private void left(DrawContext c, String text, int x, int y, float size, int color) {
        label(c, text, x, y, size, color, false);
    }

    void fit(DrawContext c, String value, int x, int y, int limit, float size, int color) {
        left(c, value, x, y, Math.min(size, limit / (float) Math.max(1, textRenderer.getWidth(value))), color);
    }

    void centerFit(DrawContext c, String text, int x, int y, int limit, float size, int color) {
        center(c, text, x, y, Math.min(size, limit / (float) Math.max(1, textRenderer.getWidth(text))), color);
    }

    void wrapped(DrawContext c, String text, int x, int y, int width, int height, float size, int color, boolean centered) {
        var lines = textRenderer.wrapLines(Text.literal(text), (int) (width / size));
        int spacing = textRenderer.fontHeight + 2;
        float scale = Math.min(size, height / (float) Math.max(1, lines.size() * spacing));
        var matrices = c.getMatrices();
        matrices.push();
        matrices.translate(x, y + (height - lines.size() * spacing * scale) / 2, 1);
        matrices.scale(scale, scale, 1);
        for (var line : lines) {
            c.drawText(textRenderer, line, centered ? -textRenderer.getWidth(line) / 2 : 0, 0,
                    color | 0xff000000, (color & 0xffffff) > 0xa00000);
            matrices.translate(0, spacing, 0);
        }
        matrices.pop();
    }

    private static String seatName(Seat seat) {
        // A disconnected human may also be controlled by a bot. Preserve their player name.
        String name = seat.name();
        return seat.bot() && (name.equals(ShapeShiftersCombat.MASTER_KEY) || name.startsWith("shape_shifters_combat.bot."))
                ? I18n.translate(name) : name;
    }

    private void panel(DrawContext c, int x, int y, int w, int h) {
        Vanilla.frame(c, x, y, w, h);
    }

    private boolean over(int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    void button(DrawContext c, int x, int y, int w, int h, String text, int color, Runnable action) {
        button(c, x, y, w, h, null, text, color, action);
    }

    void button(DrawContext c, int x, int y, int w, int h, Item icon, String text, int color, Runnable action) {
        button(c, x, y, w, h, icon, text, null, color, action);
    }

    private void button(DrawContext c, int x, int y, int w, int h, Item icon, String text, Item suffix, int color, Runnable action) {
        boolean hot = action != null && over(x, y, w, h);
        if (action != null) controls.add(new Hit(x, y, w, h, action));
        Vanilla.button(c, x, y, w, h, hot, action != null);
        int fg = action == null ? 0xaaaaaa : hot ? 0xffffa0 : color == GOLD ? 0xffff72 :
                color == MINT ? 0xbaff9a : color == RED ? 0xffb29c : 0xffffff;
        int art = icon == null ? 0 : Math.min(31, h - 9);
        int after = suffix == null ? 0 : Math.min(23, h - 10);
        int textWidth = Math.max(1, textRenderer.getWidth(text));
        int padding = icon == null ? 14 : 22;
        float size = Math.min(h >= 40 ? 2.05f : 1.65f, (w - padding - art - after) / (float) textWidth);
        if (icon != null) Vanilla.item(c, icon, x + 8, y + (h - art) / 2, art);
        int middle = x + (w + art - after) / 2;
        center(c, text, middle, y + (int) ((h - size * 8) * .5f), size, fg);
        if (suffix != null) Vanilla.item(c, suffix, middle + Math.round(textWidth * size / 2) + 5, y + (h - after) / 2, after);
    }

    private void openPacks() {
        roomOptions = help = false;
        removeFriend = null;
        if (chat != null) chat.blur();
        if (search != null) search.setFocused(false);
        controls.clear();
        packs.show();
    }

    private void drawLobby(DrawContext c) {
        boolean host = lobby.me() == 0;
        int count = lobby.members().size();
        c.fill(0, 0, W, H, 0x68000000);
        panel(c, 124, 42, 832, 524);
        Vanilla.sign(c, 140, 58, 800, 76);
        Vanilla.item(c, ShapeShiftersCombat.BOARD, 164, 66, 56);
        fit(c, tr("title"), 235, 71, 246, 2.6f, 0xffea98);
        fit(c, I18n.translate(lobby.hall() ? "shape_shifters_combat.hall.title" : lobby.master() ? "shape_shifters_combat.lobby.master" : "shape_shifters_combat.lobby.friendly"),
                235, 104, 246, 1.85f, 0xffffff);
        button(c, 495, 77, 175, 38, Items.CHEST, packs.entry(), PackPanel.ready() ? SURFACE : GOLD,
                lobby.seconds() < 0 ? this::openPacks : null);
        button(c, 678, 77, 123, 38, Items.BOOK, I18n.translate("shape_shifters_combat.lobby.guide"), SURFACE, () -> help = true);
        boolean hall = lobby.hall();
        button(c, 809, 77, 114, 38, tr(hall ? "hall.close" : "hall.back"), RED, () -> send(hall ? "leave" : "hall"));
        if (hall) {
            drawHall(c);
            if (removeFriend != null) confirmRemoval(c, removeFriend);
            return;
        }

        Vanilla.item(c, Items.GOLDEN_HELMET, 156, 143, 31);
        left(c, I18n.translate("shape_shifters_combat.lobby.seats"), 194, 151, 2.1f, INK);
        button(c, 304, 143, 89, 32, tr("room.options"), SURFACE, lobby.seconds() < 0 ? () -> roomOptions = true : null);
        left(c, count + (lobby.master() ? " / 7" : " / 8"), 413, 152, 1.95f, INK);
        Vanilla.slot(c, 151, 182, 342, 269, 0x373737);
        for (int i = 0; i < 8; i++) {
            int y = 186 + i * 33;
            boolean human = i < count;
            boolean master = lobby.master() && i == 7;
            String name = human ? lobby.members().get(i)
                    : I18n.translate(master ? ShapeShiftersCombat.MASTER_KEY : "shape_shifters_combat.lobby.bot");
            boolean ready = human && lobby.ready(i);
            int background = ready ? 0xff405f3c : human ? 0xff50493f : i % 2 == 0 ? 0xff595959 : 0xff505050;
            c.fill(155, y, 489, y + 31, background);
            if (human) Vanilla.avatar(c, name, 167, y + 3, 25);
            else Vanilla.item(c, master ? Items.GOLDEN_SHOVEL : Items.ARMOR_STAND, 164, y + 1, 28);
            fit(c, name, 207, y + 8, 173, 1.72f, i == 0 ? 0xffe85b : human ? 0xffffff : 0xe1e1e1);
            String role = i == 0 ? (ready ? "host_ready" : "host_label")
                    : !human ? "npc" : ready ? "ready" : "not_ready";
            centerFit(c, I18n.translate("shape_shifters_combat.lobby." + role), 435, y + 9, 96, 1.55f,
                    ready ? 0xaaff84 : i == 0 ? 0xffe85b : human ? 0xffcf86 : 0xbbbbbb);
        }

        drawDirectory(c, lobby.directory(), host);
        Vanilla.groove(c, 151, 466, 776);
        drawLobbyReady(c, lobby);
        if (roomOptions) drawRoomOptions(c, host);
        if (removeFriend != null) confirmRemoval(c, removeFriend);
    }

    static String tr(String key, Object... args) {
        return I18n.translate("shape_shifters_combat." + key, args);
    }

    private void drawHall(DrawContext c) {
        if (chat == null) chat = new LobbyChat();
        boolean queued = lobby.queued();
        boolean locked = !queued && !PackPanel.ready();
        Vanilla.item(c, queued ? Items.CLOCK : Items.COMPASS, 153, 143, 31);
        fit(c, queued ? tr("queue.count", lobby.queueSize()) : tr("hall.select"), 193, 152, 295, 2, INK);
        button(c, 151, 183, 166, 52, queued ? Items.REDSTONE : Items.IRON_SWORD,
                tr(queued ? "lobby.cancel_match" : "hall.match"), queued ? RED : GOLD,
                queued ? () -> send("unqueue") : locked ? null : () -> send("queue"));
        button(c, 327, 183, 166, 52, Items.OAK_DOOR, tr("hall.private"), MINT, queued ? null : () -> send("room"));
        String status = locked ? tr("packs.queue_locked") : !queued ? tr("hall.rule") : lobby.queueSeconds() == 0 ? tr("queue.need")
                : tr("queue.time", lobby.queueSeconds());
        centerFit(c, status, 322, 247, 338, 1.58f, locked ? RED : queued ? MINT : INK);
        Vanilla.groove(c, 151, 272, 342);
        fit(c, tr("hall.chat"), 153, 281, 226, 1.75f, INK);
        fit(c, tr("hall.enter"), 385, 284, 104, 1.34f, MUTED);
        drawDirectory(c, lobby.directory(), false);
        Vanilla.groove(c, 518, 466, 409);
        String note = lobby.notice().getString();
        fit(c, note.isEmpty() ? tr("hall.friends") : note, 520, 486, 407, 1.7f, INK);
        fit(c, tr("hall.invite_tip"), 520, 518, 407, 1.55f, MUTED);
        chat.draw(c, mouseX, mouseY);
    }

    private String speed(RoomSettings settings) {
        return switch (settings.stepTicks()) {
            case 5 -> "2×";
            case 20 -> "0.5×";
            default -> "1×";
        };
    }

    private String buyTime(RoomSettings settings) {
        int first = settings.planTicks(catalog.rules, true) / 20;
        int later = settings.planTicks(catalog.rules, false) / 20;
        return tr("room.time", first == later ? Integer.toString(first) : first + " / " + later);
    }

    private void drawRoomOptions(DrawContext c, boolean host) {
        controls.clear();
        c.getMatrices().push();
        c.getMatrices().translate(0, 0, 180);
        c.fill(0, 0, W, H, 0x94000000);
        panel(c, 288, 124, 504, 360);
        Vanilla.item(c, Items.COMPARATOR, 314, 149, 32);
        left(c, tr("room.options"), 362, 156, 2.25f, INK);
        fit(c, tr(host ? "room.reset" : "room.readonly"), 316, 191, 448, 1.53f, MUTED);
        RoomSettings settings = lobby.settings();
        String[] values = {speed(settings), tr("room.time", settings.battleSeconds(catalog.rules)), buyTime(settings)};
        String[] labels = {"room.speed","room.duration","room.plan"};
        Item[] icons = {Items.SUGAR, Items.CLOCK, Items.GOLD_INGOT};
        for (int i = 0; i < labels.length; i++) {
            int y = 221 + 54 * i;
            int option = i;
            Vanilla.item(c, icons[i], 314, y + 5, 30);
            fit(c, tr(labels[i]), 354, y + 12, 169, 1.72f, INK);
            Vanilla.slot(c, 578, y, 134, 42, 0x383838);
            centerFit(c, values[i], 645, y + 13, 122, 1.8f, 0xffed9d);
            button(c, 529, y, 41, 42, "<", SURFACE, host ? () -> send("setting", option, -1, "") : null);
            button(c, 720, y, 41, 42, ">", SURFACE, host ? () -> send("setting", option, 1, "") : null);
        }
        centerFit(c, tr("room.timing"), 540, 386, 448, 1.5f, MUTED);
        button(c, 316, 415, 214, 43, Items.CHEST, packs.entry(), GOLD, this::openPacks);
        button(c, 546, 415, 214, 43, tr("guide.back"), MINT, () -> roomOptions = false);
        c.getMatrices().pop();
    }

    private void drawLobbyReady(DrawContext c, Lobby room) {
        boolean host = room.me() == 0;
        boolean ready = room.ready(room.me());
        boolean countdown = room.seconds() >= 0;
        boolean locked = !countdown && !PackPanel.ready();
        boolean waiting = host && !room.guestsReady();
        String notice = room.notice().getString();
        String hint;
        if (countdown) hint = I18n.translate("shape_shifters_combat.lobby.countdown", room.seconds());
        else if (locked) hint = tr("packs.room_locked");
        else if (!notice.isEmpty()) hint = notice;
        else if (host) hint = I18n.translate(waiting ? "shape_shifters_combat.lobby.check_ready" : "shape_shifters_combat.lobby.hint");
        else if (ready) hint = I18n.translate("shape_shifters_combat.lobby.waiting");
        else hint = I18n.translate("shape_shifters_combat.lobby.guest_hint", room.host());
        fit(c, hint, 158, 480, 492, countdown ? 2.1f : 1.7f, locked ? RED : countdown ? MINT : INK);
        int count = room.members().size();
        fit(c, I18n.translate("shape_shifters_combat.lobby.fill", Integer.bitCount(room.readyMask()), count, 8 - count),
                158, 504, 492, 1.48f, MUTED);
        RoomSettings settings = room.settings();
        fit(c, tr("room.summary", speed(settings), tr("room.time", settings.battleSeconds(catalog.rules)), buyTime(settings)),
                158, 527, 492, 1.48f, MUTED);
        if (ready) {
            button(c, 674, 485, 252, 55, countdown ? Items.CLOCK : Items.REDSTONE,
                    I18n.translate(countdown ? "shape_shifters_combat.lobby.cancel_match" : "shape_shifters_combat.hud.unready"),
                    RED, () -> send("lobby_cancel"));
        } else if (host) {
            button(c, 674, 485, 252, 55, Items.DIAMOND_SWORD,
                    I18n.translate(waiting ? "shape_shifters_combat.lobby.wait" : "shape_shifters_combat.lobby.start"),
                    GOLD, locked || waiting ? null : () -> send("start", room.revision(), 0, ""));
        } else {
            button(c, 674, 485, 252, 55, Items.EMERALD, I18n.translate("shape_shifters_combat.hud.ready"),
                    MINT, locked ? null : () -> send("lobby_ready", room.revision(), 0, ""));
        }
    }

    private void query(int tab, int page) {
        directoryTab = tab;
        sentSearch = search.getText();
        send("directory", tab, page, sentSearch);
    }

    private void tab(DrawContext c, int index, Item icon, String label) {
        int x = 518 + index * 138;
        if (index != directoryTab) {
            button(c, x, 143, 132, 33, icon, label, SURFACE, () -> query(index, 0));
            return;
        }
        Vanilla.slot(c, x, 143, 132, 33, 0x424242);
        Vanilla.item(c, icon, x + 8, 147, 24);
        centerFit(c, label, x + 80, 153, 90, 1.65f, 0xffff85);
    }

    private void drawDirectory(DrawContext c, Directory data, boolean host) {
        if (search == null) {
            search = new TextFieldWidget(textRenderer, 0, 0, 160, 16, Text.translatable("shape_shifters_combat.lobby.search"));
            search.setPlaceholder(Text.translatable("shape_shifters_combat.lobby.placeholder"));
            search.setMaxLength(32);
            search.setText(data.search());
            sentSearch = data.search();
            directoryTab = data.tab();
        }
        tab(c, 0, Items.WRITABLE_BOOK, I18n.translate("shape_shifters_combat.lobby.online"));
        tab(c, 1, Items.EMERALD, I18n.translate("shape_shifters_combat.lobby.friends", data.friends()));
        tab(c, 2, Items.PAPER, I18n.translate("shape_shifters_combat.lobby.requests", data.requests()));
        Vanilla.slot(c, 518, 182, 409, 269, 0x383838);
        var m = c.getMatrices();
        m.push();
        m.translate(SEARCH_X, SEARCH_Y, 1);
        m.scale(2, 2, 1);
        search.render(c, (mouseX - SEARCH_X) / 2, (mouseY - SEARCH_Y) / 2, 0);
        m.pop();
        button(c, 852, 188, 68, 32, I18n.translate("shape_shifters_combat.lobby.clear"), SURFACE, search.getText().isEmpty() ? null : () -> {
            search.setText("");
            query(directoryTab, 0);
        });
        if (data.tab() != directoryTab || !data.search().equals(search.getText())) {
            center(c, I18n.translate("shape_shifters_combat.lobby.searching"), 722, 327, 1.65f, 0xdddddd);
            return;
        }
        int visible = data.guests().size();
        for (int i = 0; i < visible; i++) drawGuest(c, data.guests().get(i), 226 + i * 36, host);
        if (data.pages() > 1) {
            button(c, 526, 411, 90, 32, I18n.translate("shape_shifters_combat.lobby.prev"), SURFACE, data.page() == 0 ? null : () -> query(data.tab(), data.page() - 1));
            center(c, (data.page() + 1) + " / " + data.pages(), 724, 421, 1.6f, 0xffffff);
            button(c, 829, 411, 90, 32, I18n.translate("shape_shifters_combat.lobby.next"), SURFACE, data.page() + 1 >= data.pages() ? null : () -> query(data.tab(), data.page() + 1));
        } else if (visible <= 2 && !roomOptions && removeFriend == null && !help) {
            int floor = 366 + visible * 10, size = 112 - visible * 17;
            CombatModels.preview(c, lobbyPiece("frost"), 617, floor, size, 40, time);
            CombatModels.preview(c, lobbyPiece("fox"), 833, floor, size, -40, time + .53f);
            c.draw();
            Vanilla.item(c, Items.IRON_SWORD, 699, floor - 66, 47);
            String line = switch (data.tab()) {
                case 1 -> visible == 0 ? I18n.translate("shape_shifters_combat.lobby.no_friends") : I18n.translate("shape_shifters_combat.lobby.saved");
                case 2 -> visible == 0 ? I18n.translate("shape_shifters_combat.lobby.no_requests") : I18n.translate("shape_shifters_combat.lobby.expires");
                default -> visible == 0 ? I18n.translate("shape_shifters_combat.lobby.alone") : I18n.translate("shape_shifters_combat.lobby.accept_hint");
            };
            if (visible == 0 && !data.search().isBlank()) line = I18n.translate("shape_shifters_combat.lobby.no_matches");
            centerFit(c, line, 722, 398, 377, 1.65f, 0xfff4ad);
            center(c, I18n.translate("shape_shifters_combat.lobby.bots"), 722, 424, 1.48f, 0xd6d6d6);
        }
    }

    private void drawGuest(DrawContext c, Guest guest, int y, boolean host) {
        String target = guest.uuid().toString();
        boolean offline = guest.status() == Wire.GuestStatus.OFFLINE;
        c.fill(524, y, 921, y + 34, over(524, y, 397, 34) ? 0xff667488 : 0xff555555);
        if (offline) Vanilla.item(c, Items.PLAYER_HEAD, 531, y + 3, 28);
        else Vanilla.avatar(c, guest.name(), 532, y + 4, 26);
        fit(c, guest.name(), 568, y + 10, 159, 1.7f, offline ? 0xcccccc : 0xffffff);
        if (guest.relation().equals("incoming")) {
            button(c, 732, y + 1, 88, 32, I18n.translate("shape_shifters_combat.lobby.accept"), MINT, () -> send("acceptfriend", 0, 0, target));
            button(c, 825, y + 1, 95, 32, I18n.translate("shape_shifters_combat.lobby.decline"), RED, () -> send("declinefriend", 0, 0, target));
            return;
        }
        if (directoryTab == 2) {
            center(c, I18n.translate("shape_shifters_combat.lobby.sent"), 776, y + 11, 1.5f, 0xffee98);
            button(c, 825, y + 1, 95, 32, I18n.translate("shape_shifters_combat.lobby.cancel_request"), SURFACE, () -> send("cancelfriend", 0, 0, target));
            return;
        }
        if (guest.relation().equals("friend")) {
            if (directoryTab == 1) button(c, 732, y + 1, 88, 32, I18n.translate("shape_shifters_combat.lobby.remove"), RED, () -> removeFriend = guest);
            else center(c, I18n.translate("shape_shifters_combat.lobby.friend"), 776, y + 11, 1.5f, 0xbaff9a);
        } else if (guest.relation().equals("outgoing")) {
            button(c, 732, y + 1, 88, 32, I18n.translate("shape_shifters_combat.lobby.cancel_request"), SURFACE, () -> send("cancelfriend", 0, 0, target));
        } else {
            button(c, 732, y + 1, 88, 32, I18n.translate("shape_shifters_combat.lobby.add"), SURFACE, () -> send("addfriend", 0, 0, target));
        }
        boolean canInvite = host && guest.relation().equals("friend") && guest.status() == Wire.GuestStatus.AVAILABLE
                && lobby.members().size() < (lobby.master() ? 7 : 8);
        button(c, 825, y + 1, 95, 32, I18n.translate(canInvite ? "shape_shifters_combat.lobby.invite" : guest.status().translationKey),
                MINT, canInvite ? () -> send("invite", 0, 0, guest.name()) : null);
    }

    private void confirmRemoval(DrawContext c, Guest guest) {
        controls.clear();
        c.getMatrices().translate(0, 0, 350);
        c.fill(0, 0, W, H, 0x99000000);
        panel(c, 307, 211, 466, 180);
        center(c, I18n.translate("shape_shifters_combat.lobby.confirm"), 540, 240, 2.3f, INK);
        center(c, guest.name(), 540, 280, 2.1f, RED);
        button(c, 353, 324, 170, 39, I18n.translate("shape_shifters_combat.lobby.cancel"), SURFACE, () -> removeFriend = null);
        button(c, 559, 324, 170, 39, I18n.translate("shape_shifters_combat.lobby.confirm_remove"), RED, () -> {
            send("unfriend", 0, 0, guest.uuid().toString());
            removeFriend = null;
        });
    }

    // Keep floating labels separate from the cached interface and the unit bar atlas.
    @SuppressWarnings("deprecation")
    private void drawGame(DrawContext c, long now) {
        Seat self = game.seats().get(game.me());
        boolean plan = canPlan();
        boolean active = plan && !self.ready();
        float progress = progress(now);
        int hover = hoveredCell(mouseX, mouseY, Board.SIZE);
        int range = previewRange(placementCell(hover));
        c.draw(() -> court.drawLabels(c, game, previous, progress, draggedSlot(), animationTime(now), now));
        if (!drafting && grab == null && !overShop(mouseX, mouseY)) {
            for (Unit u : game.units()) {
                if (u.cell() != hover || u.hp() <= 0) continue;
                tooltip = u.piece();
                tooltipUnit = u;
                break;
            }
        }
        boolean showShop = shop && canShop() && !drafting;
        if (showShop != shopCached) {
            shopCached = showShop;
            panels.invalidate();
        }
        panels.draw(c, () -> drawPanels(c));
        if (!shopCached || !fighting()) Vanilla.item(c, Items.ENCHANTED_BOOK, 28, 81, 28);
        for (int i = 0; i < bondOrder.size(); i++) {
            int y = 115 + 33 * i;
            Bond bond = bondOrder.get(i);
            if (court.selectedBond == bond) {
                c.fill(23, y - 1, 197, y + 29, 0x40247bff);
                c.drawBorder(23, y - 1, 174, 30, 0xff1976e6);
            } else if (over(23, y, 174, 31)) {
                hoveredBond = bond;
                c.drawBorder(26, y, 28, 28, 0xfffefcae);
            }
            controls.add(new Hit(23, y, 174, 31, () -> court.selectedBond = court.selectedBond == bond ? null : bond));
        }
        for (RivalBond entry : rivalBonds) {
            if (grab == null && over(entry.x, entry.y, entry.width, 23)) {
                hoveredRival = entry;
                c.drawBorder(entry.x, entry.y, entry.width, 23, 0xffffde86);
            }
        }
        Vanilla.item(c, Items.CLOCK, 358, 14, 25);
        String stage = switch (game.phase()) {
            case PLAN -> I18n.translate("shape_shifters_combat.hud.plan");
            case FIGHT -> I18n.translate("shape_shifters_combat.hud.fight");
            case RESULT -> I18n.translate("shape_shifters_combat.hud.result_phase");
            case END -> I18n.translate("shape_shifters_combat.hud.end");
        };
        if (game.phase() != Phase.END) stage = I18n.translate("shape_shifters_combat.countdown", stage, game.seconds());
        centerFit(c, stage, 550, 20, 100, 1.78f,
                active && game.seconds() <= 5 ? 0xff987d : 0xffeb76);
        button(c, 14, 14, 97, 38, Items.BOOK, I18n.translate("shape_shifters_combat.hud.rules"), SURFACE, () -> help = true);
        if (!game.spectating()) {
            button(c, 115, 14, 93, 38, Items.OAK_DOOR, tr("hud.leave"), SURFACE, () -> exiting = true);
            if (plan && !game.offers().isEmpty()) {
                button(c, 215, 14, 120, 38, Items.BOOKSHELF, I18n.translate("shape_shifters_combat.hud.perk"), GOLD, this::openDraft);
            }
            for (int i = 0; i < game.cards().size(); i++) {
                int x = 745 + i * 32;
                Card card = game.cards().get(i);
                boolean hot = over(x, 14, 31, 31);
                Vanilla.slot(c, x, 14, 31, 31, hot ? 0xb79649 : 0x4a4245);
                Vanilla.item(c, cardIcon(card), x + 3, 17, 25);
                if (hot) hoveredCard = card;
            }
        }
        if (range > 0 && !shop) {
            c.fill(440, 65, 640, 94, 0xdb13242e);
            centerFit(c, I18n.translate("shape_shifters_combat.hud.range", I18n.translate(grab.piece().form().reach.translationKey), range),
                    540, 73, 190, 1.62f, 0x9bf6ff);
        } else if (plan && !drafting && !shop && grab == null) {
            c.fill(442, 67, 638, 92, 0xab171311);
            centerFit(c, I18n.translate("shape_shifters_combat.hud.hidden"), 540, 73, 185, 1.65f, 0xffedb1);
        }
        if (game.spectating()) drawSpectator(c);
        else dock(c, plan, active, now);
        court.upgrades.draw(c, now, time);
        if (!game.spectating() && (self.rank() > 0 || game.phase() == Phase.END)) {
            controls.clear();
            tooltip = null;
            hoveredBond = null;
            hoveredRival = null;
            c.getMatrices().translate(0, 0, 160);
            panel(c, 334, 185, 412, 217);
            Vanilla.item(c, self.rank() == 1 ? Items.GOLDEN_HELMET : Items.IRON_SWORD, 380, 209, 42);
            centerFit(c, self.rank() == 1 ? I18n.translate("shape_shifters_combat.hud.won") : I18n.translate("shape_shifters_combat.hud.placed", self.rank()), 540, 220, 218, 3.1f, GOLD);
            centerFit(c, I18n.translate("shape_shifters_combat.hud.result", game.round(), game.notice().getString()), 540, 279, 382, 1.8f, PAPER);
            boolean canWatch = self.rank() > 1 && game.phase() != Phase.END
                    && game.seats().stream().anyMatch(seat -> seat.rank() == 0);
            if (canWatch) button(c, 351, 327, 182, 44, Items.SPYGLASS, tr("watch.start"), GOLD,
                    () -> send("watch", -1, 0, ""));
            button(c, canWatch ? 545 : 443, 327, canWatch ? 183 : 194, 44, tr("hud.return"), MINT, () -> send("hall"));
        } else if (drafting && active) {
            drawDraft(c);
        } else {
            if (showShop) {
                c.getMatrices().push();
                c.getMatrices().translate(0, 0, SHOP_Z);
                drawShop(c, range);
                c.getMatrices().pop();
            }
            if (draggedSlot() >= 0) {
                tooltip = null;
                hoveredBond = null;
                hoveredCard = null;
                c.getMatrices().translate(0, 0, 190);
                boolean selling = inSale(mouseX, mouseY);
                int sx = mouseX < W / 2 ? LEFT_SELL : SELL_X;
                int previewX = selling ? sx + SELL_W / 2 : mouseX;
                int previewY = selling ? SELL_Y - 5 : mouseY + 17;
                CombatModels.preview(c, grab.piece().form(), previewX, previewY, selling ? 34 : 64, -25, time);
            }
        }
    }

    private void drawSpectator(DrawContext c) {
        // Panels are cached, but controls are rebuilt each frame. Use seat IDs, never ranking positions.
        for (int row = 0; row < seatOrder.size(); row++) {
            int seat = seatOrder.get(row);
            if (game.seats().get(seat).rank() != 0 || seat == game.watching()) continue;
            int y = 116 + row * 34;
            if (over(869, y, 182, 32)) c.drawBorder(869, y, 182, 32, 0xffffffaf);
            controls.add(new Hit(869, y, 182, 32, () -> send("watch", seat, 0, "")));
        }
        Vanilla.item(c, Items.SPYGLASS, 47, 511, 53);
        fit(c, tr("watch.now", seatName(game.seats().get(game.watching()))), 123, 512, 636, 2.3f, INK);
        fit(c, tr("watch.hint"), 123, 551, 636, 1.73f, MUTED);
        button(c, 819, 514, 214, 50, Items.OAK_DOOR, tr("hud.return"), MINT, () -> send("hall"));
    }

    private void switchSpectator(int direction) {
        int current = seatOrder.indexOf(game.watching());
        if (current < 0) return;
        for (int i = 1; i < seatOrder.size(); i++) {
            int seat = seatOrder.get(Math.floorMod(current + i * direction, seatOrder.size()));
            if (game.seats().get(seat).rank() == 0) {
                send("watch", seat, 0, "");
                return;
            }
        }
    }

    private void ready() {
        grab = null;
        shop = false;
        if (!game.offers().isEmpty()) openDraft();
        else send("ready");
    }

    private void openDraft() {
        grab = null;
        shop = false;
        drafting = true;
    }

    private Form lobbyPiece(String id) {
        Form preferred = catalog.forms.get(ShapeShiftersCombat.MOD_ID + ":" + id);
        return preferred != null ? preferred : catalog.forms.values().iterator().next();
    }

    private static Item cardIcon(Card card) {
        return Registries.ITEM.getOrEmpty(card.icon).orElse(Items.BOOK);
    }

    private void pick(int round, Card card) {
        if (drafting && canEdit() && game.round() == round && game.offers().contains(card)) {
            send("card", round, 0, card.id);
        }
    }

    private void drawDraft(DrawContext c) {
        controls.clear();
        tooltip = null;
        hoveredCard = null;
        hoveredBond = null;
        c.getMatrices().translate(0, 0, 170);
        c.fill(0, 0, W, H, 0x790c0a0b);
        panel(c, 226, 125, 628, 322);
        Vanilla.item(c, Items.ENCHANTED_BOOK, 247, 141, 35);
        left(c, I18n.translate("shape_shifters_combat.draft.title"), 295, 149, 2.28f, INK);
        int round = game.round();
        fit(c, I18n.translate("shape_shifters_combat.draft.time", round, game.seconds()), 593, 152, 230, 1.7f, GOLD);
        Vanilla.groove(c, 245, 183, 588);
        for (int i = 0; i < game.offers().size(); i++) {
            Card card = game.offers().get(i);
            int x = 246 + 198 * i;
            boolean hot = over(x, 200, 192, 179);
            Vanilla.slot(c, x, 200, 192, 179, hot ? 0x584932 : 0x383838);
            if (hot) c.drawBorder(x, 200, 192, 179, 0xffffdf79);
            Vanilla.item(c, cardIcon(card), x + 77, 205, 38);
            centerFit(c, card.type.getString(), x + 96, 246, 170, 1.36f, 0x9bedef);
            centerFit(c, card.name.getString(), x + 96, 267, 176, 2.08f, 0xffe887);
            wrapped(c, card.description.getString(), x + 96, 288, 171, 46, 1.45f, 0xffffff, true);
            Vanilla.button(c, x + 9, 337, 174, 34, hot, true);
            center(c, I18n.translate("shape_shifters_combat.draft.pick", i + 1), x + 96, 347, 1.65f, hot ? 0xffff87 : 0xffffff);
            controls.add(new Hit(x, 200, 192, 179, () -> pick(round, card)));
        }
        fit(c, I18n.translate("shape_shifters_combat.draft.hint"), 248, 404, 419, 1.6f, MUTED);
        button(c, 694, 391, 139, 37, I18n.translate("shape_shifters_combat.draft.later"), SURFACE, () -> drafting = false);
    }

    private void rivalHeader(DrawContext c) {
        Map<Bond, Integer> counts = game.opponentBonds();
        rivalPages = (counts.size() + 5) / 6;
        rivalPage = Math.min(rivalPage, Math.max(0, rivalPages - 1));
        fit(c, tr("bond.rival"), 867, 41, 140, 1.42f, INK);
        if (rivalPages > 1) fit(c, "↕ " + (rivalPage + 1) + "/" + rivalPages, 1009, 41, 44, 1.3f, MUTED);
        if (counts.isEmpty()) {
            centerFit(c, tr("bond.inactive"), 960, 76, 180, 1.5f, MUTED);
            return;
        }
        var page = counts.keySet().stream().sorted(Comparator.comparingInt((Bond b) -> b.level(counts.get(b))).reversed())
                .skip(6L * rivalPage).limit(6).toList();
        int columns = page.size() > 4 ? 3 : Math.min(2, page.size());
        int width = 192 / columns - 2;
        for (int i = 0; i < page.size(); i++) {
            Bond bond = page.get(i);
            int count = counts.get(bond), level = bond.level(count);
            int x = 865 + (width + 2) * (i % columns);
            int y = (page.size() <= 2 ? 71 : 58) + (i / columns) * 26;
            rivalBonds.add(new RivalBond(bond, count, level, x, y, width));
            Vanilla.slot(c, x, y, width, 23, 0x373737);
            Vanilla.item(c, Vanilla.icon(bond), x + 3, y + 3, 17);
            fit(c, bond.name.getString(), x + 22, y + 6, width - 43, 1.35f, bond.color);
            centerFit(c, tr("bond.level", level), x + width - 12, y + 6, 18, 1.25f, 0xffdf79);
        }
    }

    private void drawRivalTip(DrawContext c, RivalBond entry) {
        Bond bond = entry.bond;
        int x = 864, y = 112;
        c.fill(x, y, x + 192, y + 108, 0xff1c1424);
        c.drawBorder(x + 1, y + 1, 190, 106, 0xff804254);
        fit(c, tr("bond.rival_tier", bond.name.getString(), entry.level, entry.count, bond.thresholds),
                x + 8, y + 10, 176, 1.32f, bond.color);
        wrapped(c, bond.description.getString(), x + 8, y + 29, 176, 68, 1.4f, 0xffffff, false);
    }

    private void standings(DrawContext c) {
        rivalBonds.clear();
        rivalPages = 0;
        boolean revealed = game.opponent() >= 0 && (fighting() || game.phase() == Phase.RESULT);
        if (revealed) panel(c, 854, 8, 212, 395);
        if (game.opponent() >= 0) {
            if (!revealed) panel(c, 844, 10, 222, 46);
            Vanilla.item(c, Items.IRON_SWORD, 865, revealed ? 15 : 20, 23);
            fit(c, tr(game.echo() ? "hud.mirror" : "hud.versus", seatName(game.seats().get(game.opponent()))),
                    894, revealed ? 20 : 26, 160, 1.6f, RED);
        }
        if (revealed) rivalHeader(c);
        else {
            panel(c, 854, 71, 212, 332);
            Vanilla.item(c, Items.GOLDEN_HELMET, 868, 80, 29);
            left(c, tr("hud.players"), 905, 87, 1.8f, INK);
            Vanilla.heart(c, 1028, 86, 18);
        }
        Vanilla.slot(c, 865, 112, 190, 279, 0x303030);
        seatOrder = IntStream.range(0, game.seats().size()).boxed().sorted(Comparator.comparingInt(i -> {
            Seat s = game.seats().get(i);
            return s.rank() == 0 ? -s.hp() : s.rank();
        })).toList();
        int y = 116;
        for (int i : seatOrder) {
            court.upgrades.row(i, y);
            Seat s = game.seats().get(i);
            boolean self = i == game.perspective(), other = i == game.opponent();
            int color = self ? 0xafff83 : other ? 0xffb090 : s.hp() <= 0 ? 0xababab : 0xffffff;
            c.fill(869, y, 1051, y + 32, self ? 0xff395538 : other ? 0xff713e38 : 0xff505050);
            if (s.bot()) Vanilla.item(c, s.name().equals(ShapeShiftersCombat.MASTER_KEY) ? Items.GOLDEN_SHOVEL : Items.ARMOR_STAND, 871, y + 3, 24);
            else Vanilla.avatar(c, s.name(), 873, y + 5, 20);
            fit(c, seatName(s), 900, y + 5, 111, 1.48f, color);
            center(c, s.rank() > 0 ? "#" + s.rank() : "" + s.hp(), 1030, y + 5, 1.53f, color);
            c.fill(900, y + 22, 1044, y + 27, 0xff321e1e);
            c.fill(900, y + 22, 900 + 144 * s.hp() / catalog.rules.life, y + 27, self ? 0xff6bd04a : 0xffe05044);
            y += 34;
        }
    }

    private void bonds(DrawContext c) {
        Map<Bond, Integer> counts = Bond.count(game.slots());
        for (Bond bond : catalog.bonds.values()) counts.putIfAbsent(bond, 0);
        panel(c, 14, 71, 194, 59 + Math.min(8, counts.size()) * 33);
        left(c, I18n.translate("shape_shifters_combat.hud.bonds"), 62, 87, 1.79f, INK);
        String common = catalog.bonds.values().iterator().next().thresholds;
        String pages = counts.size() > 8 ? "↕ " + (bondPage + 1) + "/" + ((counts.size() + 7) / 8)
                : catalog.bonds.values().stream().allMatch(b -> b.thresholds.equals(common)) ? common : "";
        fit(c, pages, 148, 89, 49, 1.32f, MUTED);
        int y = 115;
        bondOrder = counts.keySet().stream().sorted(Comparator.comparingInt(b -> -counts.get(b))).skip(bondPage * 8L).limit(8).toList();
        for (Bond bond : bondOrder) {
            int n = counts.get(bond);
            Vanilla.slot(c, 26, y, 28, 28, 0x888888);
            Vanilla.item(c, Vanilla.icon(bond), 28, y + 2, 24);
            fit(c, bond.name.getString(), 64, y + 7, 50, 1.75f, n >= bond.tiers.get(0).count() ? MINT : MUTED);
            int last = bond.tiers.get(bond.tiers.size() - 1).count();
            int step = 76 / last;
            int tier = 0;
            for (int k = 0; k < last; k++) {
                if (k == bond.tiers.get(tier).count()) tier++;
                int sx = 117 + k * step;
                Vanilla.slot(c, sx, y + 6, step - (k + 1 == bond.tiers.get(tier).count() ? 4 : 1), 16,
                        k < n ? bond.color : 0x616161);
            }
            y += 33;
        }
    }

    private void drawPanels(DrawContext c) {
        if (shopCached && !fighting()) shopBackground(c);
        panel(c, 344, 5, 392, 45);
        fit(c, I18n.translate("shape_shifters_combat.hud.round", game.round()), 391, 20, 99, 1.77f, INK);
        Vanilla.slot(c, 495, 13, 110, 29, 0x353535);
        Vanilla.heart(c, 621, 17, 20);
        left(c, game.seats().get(game.perspective()).hp() + " / " + catalog.rules.life, 653, 20, 1.7f, INK);
        standings(c);
        if (shopCached && fighting()) {
            bondOrder = List.of();
            battleShopBackground(c);
        } else bonds(c);
        int deployed = 0;
        for (int i = 0; i < Board.HOME; i++) if (game.slots()[i] != null) deployed++;
        panel(c, 14, 406, 194, 66);
        Vanilla.item(c, Items.IRON_CHESTPLATE, 30, 415, 23);
        if (game.spectating()) {
            fit(c, tr("watch.deployed", deployed), 64, 420, 130, 1.69f, INK);
            Vanilla.item(c, Items.GOLDEN_HELMET, 30, 439, 24);
            fit(c, tr("watch.place", game.seats().get(game.me()).rank()), 64, 444, 130, 1.69f, GOLD);
            panel(c, 12, 481, W - 24, 122);
            return;
        }
        int level = game.seats().get(game.me()).level();
        left(c, I18n.translate("shape_shifters_combat.hud.units", deployed, level), 64, 420, 1.69f, INK);
        Vanilla.item(c, Items.GOLD_INGOT, 30, 439, 24);
        if (game.seats().get(game.me()).rank() == 0) {
            int interest = catalog.rules.interest(game.coins(), game.round() + 1, game.cards());
            fit(c, tr("hud.gold", game.coins()), 59, 444, 65, 1.69f, GOLD);
            fit(c, tr("hud.interest", interest), 129, 444, 68, 1.55f, INK);
        } else {
            fit(c, tr("hud.gold", game.coins()), 64, 444, 132, 1.69f, GOLD);
        }

        panel(c, 12, 481, W - 24, 122);
        left(c, I18n.translate("shape_shifters_combat.hud.level", level), 32, 499, 2, INK);
        left(c, level == Board.MAX_LEVEL ? I18n.translate("shape_shifters_combat.hud.max_level") : I18n.translate("shape_shifters_combat.hud.xp", game.xp(), catalog.rules.xpNeeded(level)), 102, 501, 1.55f, INK);
        Vanilla.experience(c, 31, 522, 169, level == Board.MAX_LEVEL ? 1 : game.xp() / (float) catalog.rules.xpNeeded(level));
        for (int i = 0; i < Board.SLOTS - Board.HOME; i++) {
            Vanilla.slot(c, BENCH_X + i * BENCH_STEP, BENCH_Y, 75, BENCH_HEIGHT, 0x848484);
        }
    }

    private void dock(DrawContext c, boolean plan, boolean active, long now) {
        int level = game.seats().get(game.me()).level();
        if (draggedSlot() < 0) button(c, 29, 545, 173, 38, Items.EXPERIENCE_BOTTLE, I18n.translate("shape_shifters_combat.hud.buy_xp", catalog.rules.xpCost), Items.GOLD_INGOT, SURFACE,
                canShop() && level < Board.MAX_LEVEL ? () -> send("level") : null);
        for (int i = Board.HOME; i < Board.SLOTS; i++) {
            int x = BENCH_X + (i - Board.HOME) * BENCH_STEP;
            Piece p = game.slots()[i];
            boolean hot = over(x, BENCH_Y, 75, BENCH_HEIGHT);
            if (hot || i == draggedSlot()) Vanilla.slot(c, x, BENCH_Y, 75, BENCH_HEIGHT, i == draggedSlot() ? 0x6888a1 : 0xb5b5b5);
            if (p != null && i != draggedSlot()) {
                float progress = court.upgrades.progress(i, p, now);
                float pop = UpgradeEffects.bounce(progress);
                CombatModels.preview(c, p.form(), x + 37, 544 - 6 * pop, 43 + 7 * pop, -27, time + i * .34f);
                UpgradeEffects.glints(c, x + 37, 529, progress, p.stars());
                if (hot && grab == null) {
                    tooltip = p;
                    tooltipUnit = null;
                }
                for (int n = 0; n < p.stars(); n++) c.fill(x + 5 + n * 8, 497, x + 11 + n * 8, 503, 0xffffda5a);
                c.fill(x + 2, 551, x + 73, 569, 0xff353535);
                pieceName(c, p, x + 37, 554, 66, 1.48f);
            }
        }
        c.draw();
        boolean dragging = draggedSlot() >= 0;
        if (dragging) {
            dropZone(c, LEFT_SELL);
            dropZone(c, SELL_X);
        } else {
            button(c, 875, 493, 176, 42, Items.CHEST,
                    I18n.translate(shop ? "shape_shifters_combat.hud.hide_shop" : "shape_shifters_combat.hud.shop"),
                    GOLD, canShop() ? () -> shop = !shop : null);
            Vanilla.slot(c, SELL_X, SELL_Y, SELL_W, SELL_H, 0x555555);
            Vanilla.item(c, Items.GOLD_INGOT, SELL_X + 9, SELL_Y + 8, 27);
            centerFit(c, I18n.translate(fighting() ? "shape_shifters_combat.hud.bench_sell" : "shape_shifters_combat.hud.drop"),
                    SELL_X + 103, SELL_Y + 14, 125, 1.68f, canShop() ? 0xffffff : 0xbdbdbd);
        }
        boolean choose = active && !game.offers().isEmpty();
        String action = choose ? "shape_shifters_combat.hud.choose" : !plan ? "shape_shifters_combat.hud.auto"
                : active ? "shape_shifters_combat.hud.ready" : "shape_shifters_combat.hud.unready";
        button(c, 867, 418, 187, 47, choose ? Items.BOOK : Items.DIAMOND_SWORD,
                I18n.translate(action), MINT, plan ? this::ready : null);
        String notice = game.notice().getString();
        String msg = dragging ? I18n.translate(fighting() ? "shape_shifters_combat.hud.drag_next" : "shape_shifters_combat.hud.drag",
                grab.piece().form().name.getString())
                : !notice.isBlank() ? notice : fighting() ? I18n.translate("shape_shifters_combat.hud.buy_hint")
                : !plan ? "" : !active ? I18n.translate("shape_shifters_combat.hud.waiting")
                : game.units().isEmpty() ? I18n.translate("shape_shifters_combat.hud.deploy_hint")
                : I18n.translate("shape_shifters_combat.hud.controls");
        centerFit(c, msg, 540, 578, 606, 1.52f, notice.isBlank() ? INK : GOLD);
        if (game.phase() == Phase.RESULT) {
            panel(c, 368, 229, 344, 68);
            centerFit(c, notice, 540, 252, 316, 2.25f, GOLD);
        }
    }

    private void dropZone(DrawContext c, int x) {
        boolean hot = over(x, DROP_Y, SELL_W, DROP_H);
        Vanilla.slot(c, x, DROP_Y, SELL_W, DROP_H, hot ? 0x9d372b : 0x714336);
        if (!hot) Vanilla.item(c, Items.GOLD_INGOT, x + 72, DROP_Y + 12, 32);
        int price = grab.piece().value() + game.saleBonus();
        String label = I18n.translate(hot ? "shape_shifters_combat.hud.release" : "shape_shifters_combat.hud.sell", price);
        centerFit(c, label, x + SELL_W / 2, DROP_Y + 57, SELL_W - 16, 1.85f, hot ? 0xffff90 : 0xffecd6);
    }

    // Prices, ownership, probabilities and labels reuse the existing panel framebuffer.
    private void shopBackground(DrawContext c) {
        panel(c, SHOP_X, SHOP_Y, SHOP_W, SHOP_H);
        int level = game.seats().get(game.me()).level();
        Vanilla.slot(c, 225, 65, 309, 28, 0x353535);
        fit(c, I18n.translate("shape_shifters_combat.hud.level", level), 232, 74, 40, 1.35f, 0xffffff);
        for (int tier = 1; tier <= 4; tier++) {
            int x = 278 + (tier - 1) * 64;
            fit(c, I18n.translate("shape_shifters_combat.shop.chance", tier, catalog.rules.shopChance(level, tier)),
                    x, 74, 60, 1.26f, COST[tier]);
        }
        boolean space = false;
        for (int i = Board.HOME; i < Board.SLOTS; i++) {
            if (game.slots()[i] == null) { space = true; break; }
        }
        for (int i = 0; i < offers.length; i++) drawOffer(c, i, space);
    }

    private void drawShop(DrawContext c, int range) {
        if (fighting()) {
            drawBattleShop(c, range);
            return;
        }
        if (range > 0) {
            c.fill(227, 67, 532, 91, 0xff353535);
            String reach = I18n.translate(grab.piece().form().reach.translationKey);
            centerFit(c, I18n.translate("shape_shifters_combat.hud.range", reach, range), 380, 73, 293, 1.65f, 0x9bf6ff);
        }
        button(c, 539, 64, 89, 30, Items.TRIPWIRE_HOOK,
                I18n.translate(game.lock() ? "shape_shifters_combat.shop.unlock" : "shape_shifters_combat.shop.lock"),
                game.lock() ? MINT : SURFACE, () -> send("lock"));
        if (game.freeRolls() > 0) {
            button(c, 632, 64, 104, 30, Items.COMPASS, I18n.translate("shape_shifters_combat.shop.free", game.freeRolls()),
                    MINT, () -> send("roll"));
        } else {
            button(c, 632, 64, 104, 30, null, I18n.translate("shape_shifters_combat.shop.roll", catalog.rules.rerollCost), Items.GOLD_INGOT, GOLD,
                    () -> send("roll"));
        }
        button(c, 739, 64, 28, 30, "×", SURFACE, () -> shop = false);
        for (int i = 0; i < offers.length; i++) {
            Piece offer = offers[i];
            if (offer == null) continue;
            int x = 225 + i * 109;
            boolean hot = grab == null && over(x, 98, 105, 97);
            if (hot) {
                c.drawBorder(x + 1, 99, 103, 95, 0xffffffcd);
                tooltip = offer;
                tooltipUnit = null;
            }
            CombatModels.preview(c, offer.form(), x + 26, 162, 38, hot ? time * 53 : -29, time + i * .4f);
            buyControl(x, 98, 105, 97, i, offer);
        }
        c.draw();
    }

    private void buyControl(int x, int y, int width, int height, int index, Piece offer) {
        controls.add(new Hit(x, y, width, height, () -> send("buy", index, 0, offer.form().id)));
    }

    // During a fight either team can occupy the top rows. Dock over the bonds instead.
    private void battleShopBackground(DrawContext c) {
        panel(c, 14, 71, 194, 326);
        int level = game.seats().get(game.me()).level();
        Vanilla.slot(c, 23, 111, 176, 23, 0x353535);
        for (int tier = 1; tier <= 4; tier++) {
            centerFit(c, catalog.rules.shopChance(level, tier) + "%", 45 + (tier - 1) * 44, 117, 40, 1.3f, COST[tier]);
        }
        for (int i = 0; i < offers.length; i++) {
            int y = 138 + i * 50;
            Piece p = offers[i];
            Vanilla.slot(c, 23, y, 176, 48, p == null ? 0x656565 : 0x373737);
            if (p == null) {
                center(c, I18n.translate("shape_shifters_combat.shop.sold"), 111, y + 17, 1.48f, 0xdddddd);
                continue;
            }
            Form form = p.form();
            fit(c, displayName(form), 69, y + 7, 85, 1.43f, COST[form.price]);
            Vanilla.item(c, Items.GOLD_INGOT, 157, y + 5, 18);
            left(c, Integer.toString(form.price), 180, y + 8, 1.35f, game.coins() >= form.price ? 0xffff81 : 0xff9183);
            int hint = game.shopHints()[i];
            String bonds = form.clan.name.getString() + " · " + form.role.name.getString();
            fit(c, bonds, 69, y + 28, hint > 0 ? 68 : 120, 1.2f, 0xeeeeee);
            if (hint > 0) {
                centerFit(c, offerBadge(hint), 168, y + 28, 51, 1.28f, offerAccent(hint));
                if (hint > 1) c.drawBorder(23, y, 176, 48, 0xff000000 | offerAccent(hint));
            }
        }
    }

    private void drawBattleShop(DrawContext c, int range) {
        button(c, 23, 80, 62, 28, I18n.translate(game.lock() ? "shape_shifters_combat.shop.unlock" : "shape_shifters_combat.shop.lock"),
                game.lock() ? MINT : SURFACE, () -> send("lock"));
        boolean free = game.freeRolls() > 0;
        String roll = free ? I18n.translate("shape_shifters_combat.shop.free", game.freeRolls())
                : I18n.translate("shape_shifters_combat.shop.roll", catalog.rules.rerollCost);
        button(c, 88, 80, 80, 28, null, roll, free ? null : Items.GOLD_INGOT, free ? MINT : GOLD, () -> send("roll"));
        button(c, 171, 80, 28, 28, "×", SURFACE, () -> shop = false);
        if (range > 0) {
            c.fill(25, 113, 197, 132, 0xff353535);
            String reach = I18n.translate(grab.piece().form().reach.translationKey);
            centerFit(c, I18n.translate("shape_shifters_combat.hud.range", reach, range), 111, 117, 164, 1.3f, 0x9bf6ff);
        }
        for (int i = 0; i < offers.length; i++) {
            Piece offer = offers[i];
            if (offer == null) continue;
            int y = 138 + i * 50;
            boolean hot = grab == null && over(23, y, 176, 48);
            if (hot) {
                c.drawBorder(24, y + 1, 174, 46, 0xffffffcd);
                tooltip = offer;
                tooltipUnit = null;
            }
            CombatModels.preview(c, offer.form(), 46, y + 42, 34, hot ? time * 53 : -29, time + i * .4f);
            buyControl(23, y, 176, 48, i, offer);
        }
        c.draw();
    }

    private static String displayName(Form form) {
        String name = form.name.getString();
        return form.grade.isEmpty() ? name : form.grade + " · " + name;
    }

    private static String offerBadge(int hint) {
        return hint > 1 ? I18n.translate("shape_shifters_combat.shop.promote", hint)
                : I18n.translate("shape_shifters_combat.shop.owned");
    }

    private static int offerAccent(int hint) {
        return hint == 3 ? 0xffd34e : hint == 2 ? 0x78edff : 0xaaff93;
    }

    private void drawOffer(DrawContext c, int index, boolean space) {
        int x = 225 + index * 109;
        Piece offer = offers[index];
        Vanilla.slot(c, x, 98, 105, 97, offer == null ? 0x656565 : 0x373737);
        if (offer == null) {
            center(c, I18n.translate("shape_shifters_combat.shop.sold"), x + 52, 141, 1.55f, 0xd3d3d3);
            return;
        }
        Form form = offer.form();
        int hint = game.shopHints()[index];
        boolean merge = hint >= 2;
        boolean affordable = game.coins() >= form.price;
        boolean fits = space || merge;
        int accent = offerAccent(hint);
        c.fill(x + 2, 100, x + 103, 103, 0xff000000 | COST[form.price]);
        centerFit(c, displayName(form), x + 52, 106, 96, 1.36f, COST[form.price]);
        centerFit(c, I18n.translate(form.reach.translationKey), x + 75, 122, 49, 1.16f, 0xffefb8);
        centerFit(c, form.clan.name.getString(), x + 75, 137, 49, 1.18f, form.clan.color);
        centerFit(c, form.role.name.getString(), x + 75, 151, 49, 1.18f, form.role.color);
        Vanilla.button(c, x + 4, 166, 97, 25, false, affordable && fits);
        int coinX = hint > 0 ? 7 : 30;
        Vanilla.item(c, Items.GOLD_INGOT, x + coinX, 168, 20);
        left(c, Integer.toString(form.price), x + coinX + 22, 173, 1.46f, affordable ? 0xffff81 : 0xff9183);
        if (hint > 0) {
            String badge = offerBadge(hint);
            c.fill(x + 43, 169, x + 98, 188, 0xff2c3031);
            centerFit(c, badge, x + 70, 173, 51, 1.36f, accent);
            if (merge) c.drawBorder(x, 98, 105, 97, 0xff000000 | accent);
        }
    }

    private static String extraStats(Form form) {
        String interval = form.attackIntervalSteps == 3 ? "" : tr("unit.interval", form.attackIntervalSteps);
        if (form.summon() || form.shopWeight == 1) return interval;
        return (interval.isEmpty() ? "" : interval + "  ·  ") + tr("unit.weight", form.shopWeight);
    }

    // The tooltip uses the opposite sidebar in battle, leaving player portraits visible.
    private void shopTip(DrawContext c, Form form, boolean showBind, boolean showMark) {
        int x = 26, width = 170;
        c.fill(14, 71, 208, 397, 0xff1c1424);
        c.drawBorder(16, 73, 190, 322, 0xff684499);
        centerFit(c, displayName(form), 111, 86, width, 1.85f, COST[form.price]);
        centerFit(c, I18n.translate("shape_shifters_combat.unit.stats", tooltip.hp(), tooltip.power(),
                I18n.translate(form.reach.translationKey), form.range), 111, 111, width, 1.25f, 0xffffff);
        String extra = extraStats(form);
        int gap = extra.isEmpty() ? 0 : 14;
        if (!extra.isEmpty()) centerFit(c, extra, 111, 128, width, 1.25f, 0xb5ddff);
        c.fill(x, 133 + gap, x + width, 134 + gap, 0xff6c587b);
        int goal = tooltipUnit == null ? form.charge() : tooltipUnit.goal();
        String name = form.ability.name.getString();
        fit(c, goal == 0 ? name : I18n.translate("shape_shifters_combat.unit.charge", name, goal),
                x, 146 + gap, width, 1.46f, 0xffda65);
        wrapped(c, form.ability.description.getString(), x, 164 + gap, width, 81 - gap, 1.36f, 0xffedb2, false);
        if (form.summon()) {
            wrapped(c, I18n.translate("shape_shifters_combat.unit.excluded"), x, 251, width, 54, 1.33f, 0xc3c3c3, false);
        } else {
            shopBond(c, form.clan, 250);
            shopBond(c, form.role, 301);
        }
        if (showBind) {
            boolean rooted = tooltipUnit.stun() > 0;
            int ticks = rooted ? tooltipUnit.stun() * Board.STEP_TICKS : tooltipUnit.bindLockTicks();
            fit(c, I18n.translate(rooted ? "shape_shifters_combat.unit.rooted" : "shape_shifters_combat.unit.root_protection", ticks / 20f),
                    x, 354, width, 1.26f, 0x97e4ff);
        }
        if (showMark) fit(c, I18n.translate("shape_shifters_combat.unit.exposed", tooltipUnit.markedTicks() / 20f),
                x, 373, width, 1.26f, 0xff9481);
    }

    private void shopBond(DrawContext c, Bond bond, int top) {
        fit(c, bond.name.getString(), 26, top, 170, 1.3f, bond.color);
        wrapped(c, bond.description.getString(), 26, top + 14, 170, 34, 1.25f, 0xd4ccdb, false);
    }

    private void drawBondTip(DrawContext c, Bond bond) {
        Set<Form> field = new LinkedHashSet<>();
        Set<Form> bench = new LinkedHashSet<>();
        Set<Form> missing = new LinkedHashSet<>();
        for (Form f : catalog.forms.values()) {
            if (bond.includes(f)) missing.add(f);
        }
        // Scan the board first, so a duplicate in reserve never counts toward the next tier.
        int slots = game.spectating() ? Board.HOME : game.slots().length;
        for (int i = 0; i < slots; i++) {
            Piece p = game.slots()[i];
            if (p != null && missing.remove(p.form())) (i < Board.HOME ? field : bench).add(p.form());
        }
        int count = field.size();
        int next = bond.next(count);
        String progress = next == 0 ? I18n.translate("shape_shifters_combat.bond.highest") : I18n.translate("shape_shifters_combat.bond.need", next - count, next);
        List<String> deployed = bondLines(field);
        List<String> reserved = game.spectating() ? List.of() : bondLines(bench);
        List<String> absent = game.spectating() ? List.of() : bondLines(missing);
        int room = Math.max(1, 15 - deployed.size() - reserved.size());
        if (absent.size() > room) {
            absent = new ArrayList<>(absent.subList(0, room));
            absent.set(room - 1, absent.get(room - 1) + " …");
        }
        int height = 123 + 22 * (deployed.size() + reserved.size() + absent.size());
        int x = 226, y = Math.max(60, Math.min(471 - height, mouseY - 54));
        c.fill(x, y, x + 418, y + height, 0xff100010);
        c.drawBorder(x + 2, y + 2, 414, height - 4, 0xff5522aa);
        fit(c, I18n.translate("shape_shifters_combat.bond.count", bond.name.getString(), count), x + 15, y + 14, 135, 1.9f, bond.color);
        fit(c, progress, x + 156, y + 16, 246, 1.62f, 0xffdd79);
        fit(c, bond.description.getString(), x + 15, y + 44, 388, 1.55f, 0xffffff);
        fit(c, I18n.translate("shape_shifters_combat.bond.hint", bond.thresholds), x + 15, y + 69, 388, 1.4f, 0xc0b9c6);
        c.fill(x + 15, y + 91, x + 403, y + 92, 0xff594866);
        int line = bondGroup(c, x, y + 103, I18n.translate("shape_shifters_combat.bond.field"), deployed, 0x9dff8c);
        if (game.spectating()) return;
        line = bondGroup(c, x, line, I18n.translate("shape_shifters_combat.bond.bench"), reserved, 0x88dfff);
        bondGroup(c, x, line, I18n.translate("shape_shifters_combat.bond.missing"), absent, 0xffb1a5);
    }

    private List<String> bondLines(Set<Form> forms) {
        if (forms.isEmpty()) return List.of(I18n.translate("shape_shifters_combat.bond.none"));
        List<String> lines = new ArrayList<>();
        String line = "";
        for (Form f : forms) {
            String name = f.name.getString();
            String next = line.isEmpty() ? name : line + I18n.translate("shape_shifters_combat.bond.separator") + name;
            if (!line.isEmpty() && textRenderer.getWidth(next) * 1.52f > 310) {
                lines.add(line);
                line = name;
            } else line = next;
        }
        lines.add(line);
        return lines;
    }

    private int bondGroup(DrawContext c, int x, int y, String title, List<String> lines, int color) {
        fit(c, title, x + 15, y, 70, 1.52f, color);
        for (String line : lines) {
            fit(c, line, x + 91, y, 310, 1.52f, 0xffffff);
            y += 22;
        }
        return y;
    }

    private void drawTip(DrawContext c) {
        Form f = tooltip.form();
        boolean inBattle = game.phase() == Phase.FIGHT && tooltipUnit != null;
        boolean showBind = inBattle && tooltipUnit.bindLockTicks() > 0;
        boolean showMark = inBattle && tooltipUnit.markedTicks() > 0;
        if (shop && canShop()) {
            c.getMatrices().push();
            if (fighting()) {
                c.getMatrices().translate(884, 0, 0);
                c.getMatrices().scale(.87f, 1, 1);
            }
            shopTip(c, f, showBind, showMark);
            c.getMatrices().pop();
            return;
        }
        String extra = extraStats(f);
        int gap = extra.isEmpty() ? 0 : 22;
        int height = 166 + gap + (showBind ? 24 : 0) + (showMark ? 24 : 0);
        int x = Math.max(10, Math.min(674, mouseX - 185));
        int y = mouseY > Math.max(210, height + 18) ? mouseY - height - 18 : mouseY + 29;
        c.fill(x, y, x + 396, y + height, 0xfa100010);
        c.drawBorder(x + 2, y + 2, 392, height - 4, 0xff5522aa);
        fit(c, I18n.translate("shape_shifters_combat.unit.name", displayName(f), tooltip.stars()),
                x + 14, y + 13, 249, 1.85f, COST[f.price]);
        fit(c, f.summon() ? I18n.translate("shape_shifters_combat.unit.summon") : f.clan.name.getString() + " / " + f.role.name.getString(),
                x + 273, y + 16, 110, 1.45f, 0x85ff99);
        fit(c, I18n.translate("shape_shifters_combat.unit.stats", tooltip.hp(), tooltip.power(), I18n.translate(f.reach.translationKey), f.range),
                x + 14, y + 38, 366, 1.6f, 0xffffff);
        String skill = f.ability.name.getString();
        int goal = tooltipUnit == null ? f.charge() : tooltipUnit.goal();
        if (goal > 0) skill = I18n.translate("shape_shifters_combat.unit.charge", skill, goal);
        wrapped(c, skill + "   " + f.ability.description.getString(), x + 14, y + 59, 366, 48, 1.43f, 0xffda65, false);
        if (f.summon()) {
            fit(c, I18n.translate("shape_shifters_combat.unit.excluded"), x + 14, y + 118, 366, 1.42f, 0xc3c3c3);
        } else {
            bondEffect(c, f.clan, x + 14, y + 112);
            bondEffect(c, f.role, x + 14, y + 136);
        }
        if (!extra.isEmpty()) fit(c, extra, x + 14, y + 162, 366, 1.4f, 0xb5ddff);
        if (showBind) {
            boolean rooted = tooltipUnit.stun() > 0;
            int ticks = rooted ? tooltipUnit.stun() * Board.STEP_TICKS : tooltipUnit.bindLockTicks();
            String key = rooted ? "shape_shifters_combat.unit.rooted" : "shape_shifters_combat.unit.root_protection";
            fit(c, I18n.translate(key, ticks / 20f), x + 14, y + 162 + gap, 366, 1.4f, 0x97e4ff);
        }
        if (showMark) {
            fit(c, I18n.translate("shape_shifters_combat.unit.exposed", tooltipUnit.markedTicks() / 20f),
                    x + 14, y + height - 28, 366, 1.4f, 0xff9481);
        }
    }

    private void bondEffect(DrawContext c, Bond bond, int x, int y) {
        fit(c, bond.name.getString() + "   " + bond.description.getString(), x, y, 366, 1.35f, 0xc3c3c3);
    }

    private void instructions(DrawContext c) {
        panel(c, 208, 62, 664, 475);
        left(c, I18n.translate("shape_shifters_combat.guide.title"), 245, 94, 2.7f, GOLD);
        String[] lines = {
            I18n.translate("shape_shifters_combat.guide.pair"),
            I18n.translate("shape_shifters_combat.guide.life", catalog.rules.life, catalog.rules.lossDamage, catalog.rules.damageInterval),
            I18n.translate("shape_shifters_combat.guide.drag"),
            I18n.translate("shape_shifters_combat.guide.deploy"),
            I18n.translate("shape_shifters_combat.guide.shop"),
            I18n.translate("shape_shifters_combat.guide.upgrade"),
            I18n.translate("shape_shifters_combat.guide.range"),
            I18n.translate("shape_shifters_combat.guide.effects"),
            I18n.translate("shape_shifters_combat.guide.bonds"),
            I18n.translate("shape_shifters_combat.guide.income", catalog.rules.roundGold, catalog.rules.winGold, catalog.rules.lossRerolls),
            catalog.rules.interestCap == 0 ? tr("guide.interest_off")
                    : tr("guide.interest", catalog.rules.interestPer, catalog.rules.interestAmount, catalog.rules.interestCap),
            I18n.translate("shape_shifters_combat.guide.perks", catalog.rules.draftRounds.stream().map(String::valueOf).collect(Collectors.joining(" / "))),
            I18n.translate("shape_shifters_combat.guide.level", catalog.rules.roundXp, catalog.rules.xpPerBuy, catalog.rules.xpCost, Board.MAX_LEVEL, Board.MAX_LEVEL),
            I18n.translate("shape_shifters_combat.guide.fight", game != null ? game.battleSeconds() : lobby.settings().battleSeconds(catalog.rules)),
            I18n.translate("shape_shifters_combat.guide.mirror"),
            I18n.translate("shape_shifters_combat.guide.world")
        };
        for (int i = 0; i < lines.length; i++) fit(c, lines[i], 245, 132 + i * 21, 594, 1.65f, i % 2 == 0 ? PAPER : MUTED);
        button(c, 450, 473, 180, 40, I18n.translate("shape_shifters_combat.guide.back"), MINT, () -> help = false);
    }

    private void confirm(DrawContext c) {
        panel(c, 307, 211, 466, 180);
        center(c, I18n.translate("shape_shifters_combat.guide.leave"), 540, 241, 2.3f, PAPER);
        centerFit(c, I18n.translate("shape_shifters_combat.guide.warning"), 540, 284, 423, 1.6f, MUTED);
        button(c, 353, 324, 170, 39, I18n.translate("shape_shifters_combat.guide.stay"), MINT, () -> exiting = false);
        button(c, 559, 324, 170, 39, I18n.translate("shape_shifters_combat.guide.confirm"), RED, () -> send("hall"));
    }

    private int placementCell(int hover) {
        if ((!canEdit() && !(fighting() && draggedSlot() >= Board.HOME)) || drafting || help || exiting) return -1;
        int cell = grab != null && !moved ? grab.slot() : hover;
        return cell < Board.HOME ? cell : -1;
    }

    private int previewRange(int cell) {
        return grab != null && cell >= 0 ? grab.piece().form().range : 0;
    }

    private int hoveredCell(double x, double y, int count) {
        int tile = Court.cellAt(x, y, count);
        if (grab != null || (tile >= 0 && tile < Board.HOME && game.slots()[tile] != null)) return tile;
        for (Unit unit : game.units()) {
            int i = unit.cell();
            if (i >= count || unit.hp() <= 0) continue;
            double lift = Court.y(i) - y;
            if (lift > 0 && lift < Court.step(i) * .6 && Math.abs(x - Court.x(i)) < Court.step(i) * .24) return i;
        }
        return tile;
    }

    private int slot(double x, double y) {
        if (y >= BENCH_Y && y < BENCH_Y + BENCH_HEIGHT && x >= BENCH_X
                && x < BENCH_X + (Board.SLOTS - Board.HOME) * BENCH_STEP)
            return Board.HOME + (int) ((x - BENCH_X) / BENCH_STEP);
        return hoveredCell(x, y, Board.HOME);
    }

    private static boolean inSale(int x, int y) {
        return y >= DROP_Y && y < DROP_Y + DROP_H &&
                ((x >= SELL_X && x < SELL_X + SELL_W) || (x >= LEFT_SELL && x < LEFT_SELL + SELL_W));
    }

    private boolean overShop(int x, int y) {
        if (!shop || !canShop()) return false;
        if (fighting()) return x >= 14 && x < 208 && y >= 71 && y < 397;
        return x >= SHOP_X && x < SHOP_X + SHOP_W && y >= SHOP_Y && y < SHOP_Y + SHOP_H;
    }

    private boolean canDrag(int slot) {
        return canEdit() || slot >= Board.HOME && fighting() && canShop();
    }

    private boolean canPlan() {
        return game != null && !game.spectating() && game.phase() == Phase.PLAN && game.seats().get(game.me()).rank() == 0;
    }

    private boolean canEdit() {
        return canPlan() && !game.seats().get(game.me()).ready();
    }

    private boolean canShop() {
        return canEdit() || fighting() && !game.spectating() && game.seats().get(game.me()).rank() == 0;
    }

    private boolean canSearch() {
        return lobby != null && !packs.active() && !roomOptions && !help && removeFriend == null && search != null;
    }

    @Override public void tick() {
        super.tick();
        audio.tick();
        if (chat != null) chat.tick();
        if (canSearch()) {
            search.tick();
            if (!search.getText().equals(sentSearch)) query(directoryTab, 0);
        }
    }

    @Override protected void insertText(String text, boolean replace) {
        if (chat != null && canSearch()) chat.suggest(text, replace);
    }

    @Override public boolean charTyped(char chr, int modifiers) {
        if (packs.active()) return true;
        if (chat != null && chat.focused() && canSearch()) return chat.type(chr, modifiers);
        if (canSearch() && search.isFocused()) return search.charTyped(chr, modifiers);
        return super.charTyped(chr, modifiers);
    }

    @Override public boolean mouseScrolled(double mx, double my, double amount) {
        if (packs.active()) {
            packs.scroll(amount);
            controls.clear();
            return true;
        }
        if (canSearch() && chat != null && chat.scroll(ux(mx), uy(my), amount)) return true;
        if (game != null && !help && !exiting && rivalPages > 1 && amount != 0
                && ux(mx) >= 854 && ux(mx) < 1066 && uy(my) >= 39 && uy(my) < 110) {
            rivalPage = Math.floorMod(rivalPage + (amount < 0 ? 1 : -1), rivalPages);
            panels.invalidate();
            return true;
        }
        if (game != null && !help && !drafting && !exiting && !bondOrder.isEmpty() && catalog.bonds.size() > 8
                && ux(mx) >= 14 && ux(mx) < 208 && uy(my) >= 71 && uy(my) < 397 && amount != 0) {
            bondPage = Math.floorMod(bondPage + (amount < 0 ? 1 : -1), (catalog.bonds.size() + 7) / 8);
            panels.invalidate();
            return true;
        }
        if (!canSearch() || amount == 0 || ux(mx) < 518 || ux(mx) >= 927 || uy(my) < 182 || uy(my) >= 451)
            return super.mouseScrolled(mx, my, amount);
        Directory data = lobby.directory();
        int next = data.page() + (amount < 0 ? 1 : -1);
        if (next >= 0 && next < data.pages()) query(directoryTab, next);
        return true;
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        int x = ux(mx), y = uy(my);
        if (grab != null) {
            grab = null;
            return true;
        }
        if (canSearch()) {
            if (chat != null && chat.click(this, x, y, button)) {
                search.setFocused(false);
                return true;
            }
            double sx = (x - SEARCH_X) / 2d, sy = (y - SEARCH_Y) / 2d;
            boolean inside = search.isMouseOver(sx, sy);
            search.setFocused(inside);
            if (inside) {
                search.mouseClicked(sx, sy, button);
                return true;
            }
        }
        if (button == 0) {
            for (int i = controls.size() - 1; i >= 0; i--) {
                Hit hit = controls.get(i);
                if (hit.has(x, y)) {
                    sound(1);
                    if (packs.active()) controls.clear();
                    hit.run.run();
                    return true;
                }
            }
        }
        if (lobby != null || exiting || help || drafting) return true;
        if (overShop(x, y) || button != 0 || game == null) return true;
        int at = slot(x, y);
        if (at < 0 || at < Board.HOME && game.slots()[at] == null) court.selectedBond = null;
        if (at >= 0 && canDrag(at) && game.slots()[at] != null) {
            grab = new Grab(at, game.slots()[at], x, y);
            moved = false;
        }
        return true;
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button == 0 && grab != null && !moved
                && Math.hypot(ux(mx) - grab.x(), uy(my) - grab.y()) >= 4) {
            moved = true;
        }
        return true;
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        if (button != 0 || grab == null) return true;
        Grab held = grab;
        int x = ux(mx), y = uy(my);
        int to = slot(x, y);
        grab = null;
        if (!moved || !canDrag(held.slot()) || !held.piece().equals(game.slots()[held.slot()])) return true;
        if (inSale(x, y)) {
            send("sell", held.slot(), held.piece().stars(), held.piece().form().id);
            sound(.9f);
        } else if (to >= 0 && to != held.slot() && (!fighting() || to < Board.HOME)) {
            send(fighting() ? "reserve" : "move", held.slot(), to, catalog.dragTarget(game.round(), held.piece()));
            sound(1.2f);
        }
        return true;
    }

    @Override public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (packs.active()) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                packs.back();
                controls.clear();
            }
            return true;
        }
        if (roomOptions) {
            if (key == GLFW.GLFW_KEY_ESCAPE) roomOptions = false;
            return true;
        }
        if (lobby != null && removeFriend != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) removeFriend = null;
            return true;
        }
        if (canSearch()) {
            if (chat != null) {
                if (chat.focused()) return chat.key(key, scanCode, modifiers);
                if (!search.isFocused() && (client.options.chatKey.matchesKey(key, scanCode)
                        || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
                    chat.focus(client.options.chatKey.matchesKey(key, scanCode));
                    return true;
                }
            }
            if (key == GLFW.GLFW_KEY_F && hasControlDown()) {
                search.setFocused(true);
                search.setCursorToEnd();
                search.setSelectionEnd(0);
                return true;
            }
            if (search.isFocused()) {
                if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)
                    search.setFocused(false);
                else search.keyPressed(key, scanCode, modifiers);
                return true;
            }
        }
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (exiting || help) exiting = help = false;
            else if (drafting) drafting = false;
            else if (grab != null) grab = null;
            else if (court.selectedBond != null) court.selectedBond = null;
            else if (shop) shop = false;
            else if (lobby != null && lobby.hall()) send("leave");
            else if (game != null && game.phase() == Phase.END) send("hall");
            else close();
            return true;
        }
        if (help || exiting) return true;
        if (game != null && game.spectating() && (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT)) {
            switchSpectator(key == GLFW.GLFW_KEY_LEFT ? -1 : 1);
            return true;
        }
        if (drafting && key >= GLFW.GLFW_KEY_1 && key <= GLFW.GLFW_KEY_3) {
            int index = key - GLFW.GLFW_KEY_1;
            if (index < game.offers().size()) pick(game.round(), game.offers().get(index));
            return true;
        }
        if (canShop() && key == GLFW.GLFW_KEY_D) {
            grab = null;
            drafting = false;
            shop = !shop;
            return true;
        }
        if (canPlan() && key == GLFW.GLFW_KEY_SPACE) {
            ready();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }
}
