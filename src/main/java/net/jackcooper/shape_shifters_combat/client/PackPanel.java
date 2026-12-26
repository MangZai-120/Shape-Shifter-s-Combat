package net.jackcooper.shape_shifters_combat.client;

import static net.jackcooper.shape_shifters_combat.client.TableScreen.GOLD;
import static net.jackcooper.shape_shifters_combat.client.TableScreen.INK;
import static net.jackcooper.shape_shifters_combat.client.TableScreen.MINT;
import static net.jackcooper.shape_shifters_combat.client.TableScreen.MUTED;
import static net.jackcooper.shape_shifters_combat.client.TableScreen.RED;
import static net.jackcooper.shape_shifters_combat.client.TableScreen.SURFACE;
import static net.jackcooper.shape_shifters_combat.client.TableScreen.tr;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import net.jackcooper.shape_shifters_combat.Wire.Lobby;
import net.jackcooper.shape_shifters_combat.Wire.Mode;
import net.jackcooper.shape_shifters_combat.client.ClientPacks.Cached;
import net.jackcooper.shape_shifters_combat.client.ClientPacks.Offer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.Items;

/** The lobby owns input. A confirmation always refers to the offer or file shown on screen. */
final class PackPanel {
    private enum Page { CLOSED, DETAILS, DOWNLOADS, DELETE, LAYERS, SOURCES, SUBMIT, SERVER }

    private final TableScreen table;
    private Page page = Page.CLOSED;
    private boolean available, host, changed, overlay;
    private Offer offer;
    private int filePage, layerPage;
    private Cached removal;
    private String file;
    private List<String> layers = List.of();
    private final Set<Integer> excluded = new HashSet<>();

    PackPanel(TableScreen table) { this.table = table; }

    static boolean ready() { return ClientPacks.ready() && !ClientPacks.busy(); }

    boolean active() { return page != Page.CLOSED; }

    void update(Lobby lobby) {
        available = lobby != null && lobby.seconds() < 0;
        host = available && lobby.me() == 0 && (lobby.mode() == Mode.PRIVATE || lobby.mode() == Mode.MASTER);
        if (!available) page = Page.CLOSED;
        else if (!host && editing()) page = Page.DETAILS;
    }

    private boolean editing() {
        return page == Page.LAYERS || page == Page.SOURCES || page == Page.SUBMIT || page == Page.SERVER;
    }

    boolean takePrompt() {
        Offer next = ClientPacks.offer();
        if (!Objects.equals(offer, next)) {
            changed = offer != null;
            offer = next;
            if (editing()) page = Page.DETAILS;
        }
        return ClientPacks.takePrompt() && available;
    }

    String entry() {
        if (ClientPacks.busy()) return tr("packs.progress", ClientPacks.progress());
        if (!ClientPacks.error().isEmpty()) return tr("packs.error");
        return tr(ready() ? "packs.entry" : "packs.sync");
    }

    void show() {
        if (available) page = Page.DETAILS;
    }

    void back() {
        page = switch (page) {
            case DELETE -> Page.DOWNLOADS;
            case SUBMIT -> file.isEmpty() ? Page.LAYERS : Page.SOURCES;
            case SOURCES -> overlay ? Page.LAYERS : Page.DETAILS;
            case DOWNLOADS, LAYERS, SERVER -> Page.DETAILS;
            default -> Page.CLOSED;
        };
    }

    private void files(boolean sources) {
        ClientPacks.refreshFiles();
        filePage = 0;
        page = sources ? Page.SOURCES : Page.DOWNLOADS;
    }

    private void configure(boolean overlay) {
        this.overlay = overlay;
        excluded.clear();
        if (!overlay) {
            files(true);
            return;
        }
        layers = List.copyOf(ClientPacks.serverLayers());
        excluded.addAll(ClientPacks.excluded());
        layerPage = 0;
        page = Page.LAYERS;
    }

    private boolean canUpload() {
        return host && ClientPacks.allowRooms() && !ClientPacks.busy()
                && (!overlay || layers.equals(ClientPacks.serverLayers()));
    }

    void draw(DrawContext c) {
        c.fill(0, 0, 1080, 608, 0x99000000);
        if (editing() && page != Page.SERVER && !canUpload()) page = Page.DETAILS;
        switch (page) {
            case DETAILS -> details(c);
            case DOWNLOADS, SOURCES -> files(c);
            case LAYERS -> layers(c);
            case DELETE, SUBMIT, SERVER -> confirm(c);
            default -> { }
        }
    }

    private void header(DrawContext c, int y, int height, String title) {
        Vanilla.frame(c, 156, y, 768, height);
        Vanilla.sign(c, 172, y + 16, 736, 62);
        Vanilla.item(c, Items.CHEST, 189, y + 28, 38);
        table.fit(c, title, 241, y + 37, 341, 2.22f, 0xffea98);
    }

    private static String size(int bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1048576) return (bytes + 1023) / 1024 + " KiB";
        return String.format(Locale.ROOT, "%.2f MiB", bytes / 1048576.0);
    }

    private void details(DrawContext c) {
        int top = host ? 40 : 112;
        header(c, top, host ? 528 : 384, tr(changed && !ready() ? "packs.changed" : "packs.title"));
        table.button(c, 685, top + 28, 206, 38, Items.BOOK, tr("packs.manage"), SURFACE, () -> files(false));
        Offer shown = offer;
        String mode = shown == null ? "server" : shown.mode();
        table.fit(c, tr("packs.mode." + mode), 188, top + 94, 360, 1.85f, INK);
        boolean busy = ClientPacks.busy();
        String error = ClientPacks.error();
        String status;
        if (busy) status = ClientPacks.progress() == 100 ? tr("packs.loading") : tr("packs.progress", ClientPacks.progress());
        else if (!ready()) status = tr(error.isEmpty() ? "packs.pending" : "packs.error");
        else status = tr(shown == null ? "packs.default" : "packs.active");
        table.centerFit(c, status, 728, top + 95, 322, 1.75f, ready() ? MINT : GOLD);
        int y = top + 119;
        Vanilla.slot(c, 186, y, 708, 106, 0x353936);
        if (shown == null && !ready()) {
            table.centerFit(c, tr("sync.invalid"), 540, y + 44, 664, 1.85f, 0xffffad);
        } else if (shown == null) {
            table.centerFit(c, tr("packs.no_pack"), 540, y + 26, 664, 1.9f, 0xffea98);
            table.centerFit(c, tr("packs.local"), 540, y + 62, 664, 1.65f, 0xe3e3e3);
        } else {
            table.fit(c, shown.name(), 204, y + 14, 492, 2, 0xffea98);
            table.centerFit(c, size(shown.bytes()), 790, y + 15, 172, 1.76f, 0xffffff);
            table.fit(c, tr("packs.from", shown.source()), 204, y + 45, 666, 1.68f, 0xe3e3e3);
            table.fit(c, "SHA-256   " + shown.hash(), 204, y + 75, 666, 1.5f, 0xb5ddff);
        }
        boolean cached = shown != null && !ready() && !busy && ClientPacks.cached(shown.hash());
        if (!error.isEmpty() && (ready() || shown != null)) table.wrapped(c, error, 188, y + 112, 704, 56, 1.62f, RED, false);
        else if (busy) Vanilla.experience(c, 188, y + 134, 704, ClientPacks.progress() / 100f);
        else if (!ready() && shown != null) {
            table.wrapped(c, tr(cached ? "packs.cached" : "packs.ask"), 188, y + 112, 704, 56, 1.68f, INK, false);
        } else {
            table.wrapped(c, tr(shown == null ? "packs.manage_hint" : "packs.scope"), 188, y + 112, 704, 56, 1.65f, MUTED, false);
        }
        if (shown != null && !ready() && !busy) {
            table.button(c, 188, y + 180, 286, 46, tr("packs.decline"), RED, () -> {
                if (!shown.equals(ClientPacks.offer()) || ready() || ClientPacks.busy()) return;
                ClientPacks.decline();
                back();
            });
            table.button(c, 492, y + 180, 400, 46, Items.EMERALD,
                    tr(cached ? "packs.use_cached" : "packs.accept"), MINT, () -> {
                        if (shown.equals(ClientPacks.offer()) && !ready() && !ClientPacks.busy()) ClientPacks.accept();
                    });
        } else {
            table.button(c, 408, y + 180, 264, 46, tr("guide.back"), MINT, this::back);
        }
        if (!host) return;
        Vanilla.groove(c, 188, 407, 704);
        boolean allowed = ClientPacks.allowRooms();
        table.fit(c, tr(allowed ? "packs.choose" : "packs.disabled"), 188, 426, 704, 1.75f, allowed ? INK : RED);
        table.button(c, 188, 454, 222, 44, tr("packs.mode.server"), SURFACE,
                busy || mode.equals("server") ? null : () -> page = Page.SERVER);
        table.button(c, 429, 454, 222, 44, tr("packs.mode.independent"), GOLD,
                busy || !allowed ? null : () -> configure(false));
        table.button(c, 670, 454, 222, 44, tr("packs.mode.overlay"), GOLD,
                busy || !allowed ? null : () -> configure(true));
        table.wrapped(c, tr("packs.modes"), 188, 506, 704, 43, 1.5f, MUTED, false);
    }

    private int pages() {
        return switch (page) {
            case DOWNLOADS -> (ClientPacks.downloads().size() + 2) / 3;
            case SOURCES -> (ClientPacks.sources().size() + 4) / 5;
            case LAYERS -> (layers.size() + 5) / 6;
            default -> 0;
        };
    }

    void scroll(double amount) {
        int count = Math.max(1, pages());
        int index = page == Page.LAYERS ? layerPage : filePage;
        index = Math.max(0, Math.min(count - 1, index - (int) Math.signum(amount)));
        if (page == Page.LAYERS) layerPage = index;
        else filePage = index;
    }

    private void navigation(DrawContext c, int y) {
        int index = page == Page.LAYERS ? layerPage : filePage;
        int count = Math.max(1, pages());
        table.button(c, 188, y, 116, 38, tr("lobby.prev"), SURFACE, index == 0 ? null : () -> scroll(1));
        table.centerFit(c, (index + 1) + " / " + count, 361, y + 12, 104, 1.7f, INK);
        table.button(c, 418, y, 116, 38, tr("lobby.next"), SURFACE, index + 1 >= count ? null : () -> scroll(-1));
        table.button(c, 706, y, 186, 38, tr("guide.back"), SURFACE, this::back);
    }

    private void files(DrawContext c) {
        boolean sources = page == Page.SOURCES;
        header(c, 40, 528, tr(sources ? "packs.sources" : "packs.downloads"));
        table.button(c, 594, 68, 111, 38, tr("packs.refresh"), SURFACE, ClientPacks::refreshFiles);
        table.button(c, 714, 68, 177, 38, tr("packs.folder"), GOLD, () -> ClientPacks.openFolder(sources));
        String hint = sources ? tr("packs.sources_hint", ClientPacks.maxMiB()) : tr("packs.downloads_hint");
        table.fit(c, hint, 188, 133, 704, 1.65f, MUTED);
        scroll(0);
        if (pages() == 0) table.centerFit(c, tr(sources ? "packs.no_sources" : "packs.empty"), 540, 277, 694, 1.88f, MUTED);
        else if (sources) {
            List<String> names = ClientPacks.sources();
            for (int i = 0; i < 5 && filePage * 5 + i < names.size(); i++) {
                String name = names.get(filePage * 5 + i);
                int y = 159 + 53 * i;
                Vanilla.slot(c, 186, y, 708, 49, 0x414141);
                table.fit(c, name, 200, y + 16, 533, 1.85f, 0xffea98);
                table.button(c, 752, y + 6, 132, 36, tr("packs.select"), MINT, () -> {
                    file = name;
                    page = Page.SUBMIT;
                });
            }
        } else {
            List<Cached> downloads = ClientPacks.downloads();
            for (int i = 0; i < 3 && filePage * 3 + i < downloads.size(); i++) {
                Cached item = downloads.get(filePage * 3 + i);
                int y = 159 + 89 * i;
                boolean used = ClientPacks.inUse(item.hash());
                Vanilla.slot(c, 186, y, 708, 84, used ? 0x365339 : 0x414141);
                table.fit(c, item.name(), 200, y + 10, 395, 1.77f, 0xffea98);
                table.fit(c, size(item.bytes()), 614, y + 11, 123, 1.55f, 0xffffff);
                table.fit(c, tr("packs.from", item.source()), 200, y + 34, 395, 1.51f, 0xe3e3e3);
                table.fit(c, tr(used ? "packs.in_use" : "packs.unused"), 614, y + 34, 123, 1.51f,
                        used ? 0xbaff9a : 0xe3e3e3);
                table.fit(c, "SHA-256   " + item.hash(), 200, y + 58, 678, 1.44f, 0xb5ddff);
                table.button(c, 752, y + 11, 132, 36, tr("packs.delete"), RED,
                        used || ClientPacks.busy() ? null : () -> {
                            removal = item;
                            page = Page.DELETE;
                        });
            }
        }
        if (!ClientPacks.error().isEmpty()) table.wrapped(c, ClientPacks.error(), 188, 429, 704, 57, 1.55f, RED, false);
        navigation(c, 499);
    }

    private void layers(DrawContext c) {
        header(c, 40, 528, tr("packs.layers"));
        table.button(c, 714, 68, 177, 38, tr("packs.check_all"), SURFACE, excluded.isEmpty() ? null : excluded::clear);
        table.fit(c, tr("packs.layers_hint"), 188, 133, 704, 1.58f, MUTED);
        if (layers.isEmpty()) table.centerFit(c, tr("packs.no_layers"), 540, 261, 690, 1.85f, MUTED);
        for (int i = 0; i < 6 && layerPage * 6 + i < layers.size(); i++) {
            int index = layerPage * 6 + i;
            int y = 158 + 41 * i;
            boolean skip = excluded.contains(index);
            Vanilla.slot(c, 186, y, 708, 38, skip ? 0x524646 : 0x365339);
            table.fit(c, (index + 1) + "   " + layers.get(index), 201, y + 11, 529, 1.68f, skip ? 0xdddddd : 0xffffff);
            table.button(c, 743, y + 3, 144, 32, tr(skip ? "packs.excluded" : "packs.included"), skip ? RED : MINT, () -> {
                if (!excluded.remove(index)) excluded.add(index);
            });
        }
        navigation(c, 412);
        table.fit(c, tr("packs.layer_count", layers.size() - excluded.size(), layers.size()), 188, 463, 704, 1.55f, INK);
        table.button(c, 188, 493, 339, 44, tr("packs.layers_only"), SURFACE, () -> {
            file = "";
            page = Page.SUBMIT;
        });
        table.button(c, 553, 493, 339, 44, tr("packs.add_zip"), GOLD, () -> files(true));
    }

    private void confirm(DrawContext c) {
        boolean delete = page == Page.DELETE, server = page == Page.SERVER;
        String title = delete ? "packs.confirm_delete" : server ? "packs.confirm_server" : "packs.confirm_upload";
        Vanilla.frame(c, 194, 120, 692, 368);
        table.centerFit(c, tr(title), 540, 149, 630, 2.25f, INK);
        Vanilla.slot(c, 220, 190, 640, 99, 0x383838);
        String name = delete ? removal.name() : server ? tr("packs.mode.server") : file.isEmpty() ? tr("packs.layers_only") : file;
        table.wrapped(c, name, 540, 196, 602, 49, 1.88f, 0xffea98, true);
        String info = delete ? "SHA-256   " + removal.hash() : server ? tr("packs.restore")
                : overlay ? tr("packs.layer_count", layers.size() - excluded.size(), layers.size()) : tr("packs.mode.independent");
        table.centerFit(c, info, 540, 257, 610, 1.54f, 0xe3e3e3);
        String note = delete ? "packs.delete_hint" : server || file.isEmpty() ? "packs.reset" : "packs.share";
        table.wrapped(c, tr(note), 236, 301, 608, 82, 1.71f, delete ? RED : MUTED, false);
        table.button(c, 230, 408, 246, 46, tr("lobby.cancel"), SURFACE, this::back);
        boolean disabled = ClientPacks.busy() || (delete ? ClientPacks.inUse(removal.hash()) : !host);
        table.button(c, 506, 408, 344, 46, tr(delete ? "packs.delete" : "packs.apply"), delete ? RED : MINT,
                disabled ? null : this::submit);
    }

    private void submit() {
        if (ClientPacks.busy()) return;
        if (page == Page.DELETE) {
            if (!ClientPacks.inUse(removal.hash())) ClientPacks.delete(removal.hash());
            page = Page.DOWNLOADS;
        } else if (host && Objects.equals(offer, ClientPacks.offer())) {
            if (page == Page.SERVER || page == Page.SUBMIT && file.isEmpty() && excluded.isEmpty()) ClientPacks.useServer();
            else if (page == Page.SUBMIT && canUpload()) ClientPacks.upload(file, overlay, Set.copyOf(excluded));
            page = Page.DETAILS;
        }
    }
}
