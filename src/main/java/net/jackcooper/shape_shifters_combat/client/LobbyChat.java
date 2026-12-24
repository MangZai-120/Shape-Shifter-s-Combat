package net.jackcooper.shape_shifters_combat.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.ChatHudLine;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.option.ChatVisibility;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

/** Display the game's actual chat history and retain the Style of each clickable character. */
final class LobbyChat {
    private static final int X = 161, Y = 315, WIDTH = 320, SPACING = 18, ROWS = 10;
    private static final float SCALE = 1.6f;
    private final MinecraftClient client = MinecraftClient.getInstance();
    private final TextRenderer font = client.textRenderer;
    private final TextFieldWidget input = new TextFieldWidget(font, 0, 0, 200, 18,
            Text.translatable("shape_shifters_combat.hall.chat"));
    private final List<OrderedText> lines = new ArrayList<>();
    private List<ChatHudLine> recent = List.of();
    private int scroll, history;
    private String draft = "";
    private boolean skipOpenKey;

    LobbyChat() {
        input.setMaxLength(256);
        input.setPlaceholder(Text.translatable("shape_shifters_combat.hall.write"));
    }

    boolean focused() { return input.isFocused(); }
    void tick() { input.tick(); }
    void blur() { input.setFocused(false); }
    void invalidate() { recent = List.of(); lines.clear(); }

    private boolean hidden() {
        return client.options.getChatVisibility().getValue() == ChatVisibility.HIDDEN;
    }

    private void update() {
        List<ChatHudLine> messages = client.inGameHud.getChatHud().messages;
        if (messages.equals(recent)) return;
        recent = List.copyOf(messages);
        lines.clear();
        for (ChatHudLine message : messages) {
            List<OrderedText> wrapped = font.wrapLines(message.content(), (int) (WIDTH / SCALE));
            for (int i = wrapped.size() - 1; i >= 0; i--) lines.add(wrapped.get(i));
        }
        scroll = Math.min(scroll, Math.max(0, lines.size() - ROWS));
    }

    void draw(DrawContext c, int mx, int my) {
        Vanilla.slot(c, 151, 304, 342, 238, 0x222326);
        if (hidden()) {
            c.drawText(font, Text.translatable("shape_shifters_combat.hall.hidden"), X, Y, 0xbbbbbb, false);
            return;
        }
        update();
        var m = c.getMatrices();
        m.push();
        m.translate(X, Y, 1);
        m.scale(SCALE, SCALE, 1);
        for (int row = 0; row < ROWS; row++) {
            int line = scroll + ROWS - 1 - row;
            if (line < lines.size()) c.drawText(font, lines.get(line), 0, (int) (row * SPACING / SCALE), 0xffffff, true);
        }
        m.pop();
        if (lines.size() > ROWS) {
            int height = Math.max(9, SPACING * ROWS * ROWS / lines.size());
            int y = Y + (ROWS * SPACING - height) * (lines.size() - ROWS - scroll) / (lines.size() - ROWS);
            c.fill(484, y, 487, y + height, 0xffbababa);
        }
        m.push();
        m.translate(X, 502, 1);
        m.scale(SCALE, SCALE, 1);
        input.render(c, (int) ((mx - X) / SCALE), (int) ((my - 502) / SCALE), 0);
        m.pop();
        Style style = styleAt(mx, my);
        if (style != null && style.getHoverEvent() != null) c.drawHoverEvent(font, style, mx, my);
    }

    private Style styleAt(int x, int y) {
        if (x < X || x >= X + WIDTH || y < Y || y >= Y + ROWS * SPACING) return null;
        int line = scroll + ROWS - 1 - (y - Y) / SPACING;
        if (line >= lines.size()) return null;
        return font.getTextHandler().getStyleAt(lines.get(line), (int) ((x - X) / SCALE));
    }

    boolean click(TableScreen screen, int x, int y, int button) {
        blur();
        if (hidden() || x < 151 || x >= 493 || y < 304 || y >= 542) return false;
        if (y >= 497) {
            focus(false);
            input.mouseClicked((x - X) / SCALE, (y - 502) / SCALE, button);
        } else if (button == 0) {
            Style style = styleAt(x, y);
            if (style != null) screen.handleTextClick(style);
        }
        return true;
    }

    boolean scroll(int x, int y, double amount) {
        if (hidden() || x < 151 || x >= 493 || y < 304 || y >= 542) return false;
        scroll = MathHelper.clamp(scroll + (int) Math.signum(amount) * 3, 0, Math.max(0, lines.size() - ROWS));
        return true;
    }

    void focus(boolean fromKey) {
        if (hidden()) return;
        skipOpenKey = fromKey;
        input.setFocused(true);
        history = client.inGameHud.getChatHud().getMessageHistory().size();
    }

    void suggest(String text, boolean replace) {
        focus(false);
        if (replace) input.setText(text);
        else input.write(text);
    }

    boolean key(int key, int code, int mods) {
        skipOpenKey = false;
        if (key == GLFW.GLFW_KEY_ESCAPE) blur();
        else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            String value = input.getText().strip();
            if (!value.isEmpty() && client.getNetworkHandler() != null && !hidden()) {
                client.inGameHud.getChatHud().addToMessageHistory(value);
                if (value.startsWith("/")) client.getNetworkHandler().sendChatCommand(value.substring(1));
                else client.getNetworkHandler().sendChatMessage(value);
            }
            input.setText("");
            scroll = 0;
            blur();
        } else if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN) {
            var messages = client.inGameHud.getChatHud().getMessageHistory();
            if (history == messages.size()) draft = input.getText();
            history = MathHelper.clamp(history + (key == GLFW.GLFW_KEY_UP ? -1 : 1), 0, messages.size());
            input.setText(history == messages.size() ? draft : messages.get(history));
        } else input.keyPressed(key, code, mods);
        return true;
    }

    boolean type(char chr, int mods) {
        if (!skipOpenKey) input.charTyped(chr, mods);
        skipOpenKey = false;
        return true;
    }
}
