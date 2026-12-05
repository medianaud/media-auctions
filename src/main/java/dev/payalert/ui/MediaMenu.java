package dev.payalert.ui;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Media Auctions menu (single file): the menu tabs, the settings switches (Opts) and the
 * donation effects (Effects). PayAlert.java connects to it through the hooks below.
 */
public class MediaMenu extends Screen {
    // ---------- hooks ----------
    public record AuctionRequest(ItemStack item, double minBid, long durationMs) {
    }

    public static Consumer<AuctionRequest> onStartAuction;
    public static Supplier<Map<String, Double>> donors;
    public static Runnable onLinkToggle, onLiveToggle, onEndAuction;
    public static Supplier<String> liveStatus;

    /** Call once at startup so the saved on/off switches apply before the menu is ever opened. */
    public static void loadOptions() {
        Theme.load();
    }

    private static final Map<String, Double> DONORS = new LinkedHashMap<>();

    public static synchronized void addDonation(String name, double amount) {
        DONORS.merge(name, amount, Double::sum);
    }

    // free, non-redeemable entertainment points (memory only)
    private static int points = 1000;
    private static final int BET = 100;

    // ---------- layout / state ----------
    private static final String[] TABS = {"Dashboard", "Auctions", "Coinflip", "Wheels", "Block Gamble",
            "Leaderboard", "Live Integration", "Settings"};
    private static final String[] TZ_LABELS = {"Local time", "UTC", "UK (London)", "Europe (Paris)",
            "US East (New York)", "US West (Los Angeles)", "Japan (Tokyo)", "Australia (Sydney)"};
    private static final String[] TZ_IDS = {null, "UTC", "Europe/London", "Europe/Paris",
            "America/New_York", "America/Los_Angeles", "Asia/Tokyo", "Australia/Sydney"};
    private static final String[] BG_NAMES = {"Dirt", "Iron Ore", "Iron Block", "Emerald Block", "Diamond Block",
            "Wither Skull", "Spawner", "Mace", "Trident"};
    private static ItemStack[] BG_ITEMS;
    private static final int SIDEBAR = 128;
    private static final String[] PRESETS = {"100M", "250M", "500M", "1B", "5B", "10B", "25B", "50B", "100B", "1T"};

    private record Hit(int x, int y, int w, int h, Runnable r) {
    }

    private final List<Hit> hits = new ArrayList<>();
    private int tab = 0;
    private float underline = 0;
    private final float[] hover = new float[TABS.length];
    private final long opened = System.currentTimeMillis();
    private int dragging = -1;
    private int px, py, pw, ph, cx, cy, cr, cb;

    // auctions
    private int step = 0;
    private ItemStack picked = ItemStack.EMPTY;
    private EditBox search, minBox, minutesBox, secondsBox, userBox, nameBox, maxBox, mwMinBox, mwSecBox, viewerBox;
    private String lastQuery = null, auctionMsg = "";
    private final List<Integer> filtered = new ArrayList<>();
    private int scroll = 0, gridX, gridY, gridCols = 1, gridRows = 1, hoverIdx = -1;
    private static List<ItemStack> ALL;
    private static List<String> NAMES;

    // coinflip
    private long coinStart = 0;
    private boolean coinTails, coinDone = true;
    private String coinMsg = "";

    // wheel
    private int wheelPick = 0; // 1 = X, 2 = V
    private long wheelStart = 0;
    private double wheelFinal = 0;
    private boolean wheelGreen, wheelDone = true;
    private String wheelMsg = "";

    // leaderboard / live
    private boolean preview = false;
    private int wheelMode = 0; // 0 = solo, 1 = multiplayer
    private long mwStart = 0;
    private double mwFinal = 0;
    private int mwWinner = -1;
    private boolean mwDone = true;
    private String mwMsg = "";
    private int bgHost, bgViewer, bgHostWins, bgViewerWins;
    private long bgStart = 0;
    private boolean bgDone = true;
    private String bgMsg = "";
    private long lbStart = 0;
    private String liveMsg = "";

    public MediaMenu() {
        super(Component.literal("Media Auctions"));
        Theme.load();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        String s = search == null ? "" : search.getValue();
        String m = minBox == null ? "100M" : minBox.getValue();
        String mi = minutesBox == null ? "5" : minutesBox.getValue();
        String se = secondsBox == null ? "0" : secondsBox.getValue();
        String u = userBox == null ? Theme.username : userBox.getValue();
        search = box("Search", s, 40);
        search.setHint(Component.literal("Search every item and block..."));
        minBox = box("Minimum bid", m, 16);
        minutesBox = box("Minutes", mi, 4);
        secondsBox = box("Seconds", se, 4);
        userBox = box("Username", u, 40);
        maxBox = box("Max players", maxBox == null ? "10" : maxBox.getValue(), 3);
        mwMinBox = box("Minutes", mwMinBox == null ? "2" : mwMinBox.getValue(), 3);
        mwSecBox = box("Seconds", mwSecBox == null ? "0" : mwSecBox.getValue(), 3);
        viewerBox = box("Viewer name", viewerBox == null ? "Viewer" : viewerBox.getValue(), 20);
        nameBox = box("Display name", Opts.displayName, 20);
        nameBox.setResponder(v -> {
            Opts.displayName = v;
            Theme.save();
        });
    }

    private EditBox box(String name, String value, int max) {
        EditBox b = new EditBox(font, 0, 0, 100, 16, Component.literal(name));
        b.setMaxLength(max);
        b.setValue(value);
        addWidget(b);
        return b;
    }

    private void setTab(int t) {
        tab = t;
        if (t == 5) lbStart = System.currentTimeMillis();
        setFocused(null);
    }

    // ================= render =================

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt); // blurred Minecraft background
        hits.clear();
        for (EditBox b : new EditBox[]{search, minBox, minutesBox, secondsBox, userBox, nameBox, maxBox, mwMinBox, mwSecBox, viewerBox}) {
            b.visible = false;
            b.active = false;
        }

        float open = Gfx.ease((System.currentTimeMillis() - opened) / (260f / Theme.anim));
        pw = Math.min(width - 24, 660);
        ph = Math.min(height - 24, 380);
        px = (width - pw) / 2;
        py = (height - ph) / 2 + (int) ((1 - open) * 14);
        cx = px + SIDEBAR + 16;
        cy = py + 16;
        cr = px + pw - 16;
        cb = py + ph - 12;
        float speed = Math.min(1f, 0.22f * Theme.anim);
        int accent = Theme.accent();

        Gfx.panel(g, px, py, pw, ph, 8, Gfx.fade(Theme.panel(), open), Gfx.fade(Gfx.withAlpha(accent, 90), open));

        g.drawString(font, "Media", px + 14, py + 12, Gfx.fade(Theme.text(), open));
        g.drawString(font, "Auctions", px + 14 + font.width("Media "), py + 12, Gfx.fade(accent, open));
        if (Opts.nameInMenu && !Opts.displayName.isEmpty()) {
            g.drawString(font, Opts.displayName, px + pw - 14 - font.width(Opts.displayName), py + 12, Gfx.fade(accent, open));
        }
        if (underline == 0) underline = itemY(tab);
        underline += (itemY(tab) - underline) * speed;
        Gfx.rounded(g, px + 8, (int) underline, SIDEBAR - 12, 22, 5, Gfx.fade(Gfx.withAlpha(accent, 70), open));
        g.fill(px + 8, (int) underline + 4, px + 10, (int) underline + 18, Gfx.fade(accent, open));
        for (int i = 0; i < TABS.length; i++) {
            int iy = itemY(i);
            boolean over = mx >= px + 8 && mx < px + SIDEBAR - 4 && my >= iy && my < iy + 22;
            hover[i] += ((over ? 1f : 0f) - hover[i]) * speed;
            if (hover[i] > 0.02f) {
                Gfx.rounded(g, px + 8, iy, SIDEBAR - 12, 22, 5, Gfx.fade(Theme.card(), hover[i] * open));
            }
            g.drawString(font, TABS[i], px + 18, iy + 7, Gfx.fade(i == tab ? Theme.text() : Theme.subText(), open));
            final int idx = i;
            hits.add(new Hit(px + 8, iy, SIDEBAR - 12, 22, () -> setTab(idx)));
        }
        g.fill(px + SIDEBAR, py + 8, px + SIDEBAR + 1, py + ph - 8, Gfx.fade(Theme.card(), open));

        switch (tab) {
            case 0 -> dashboard(g, mx, my, open);
            case 1 -> auctions(g, mx, my, pt, open);
            case 2 -> coinflip(g, mx, my, open);
            case 3 -> wheel(g, mx, my, open);
            case 4 -> blockGamble(g, mx, my, open);
            case 5 -> leaderboard(g, mx, my, open, "Leaderboard");
            case 6 -> live(g, mx, my, pt, open);
            default -> settings(g, mx, my, open);
        }
    }

    private int itemY(int i) {
        return py + 40 + i * 25;
    }

    private void heading(GuiGraphics g, String lead, String accentWord, String sub, float open) {
        g.pose().pushMatrix();
        g.pose().translate((float) cx, (float) cy);
        g.pose().scale(1.5f, 1.5f);
        g.drawString(font, lead, 0, 0, Gfx.fade(Theme.text(), open));
        g.drawString(font, accentWord, font.width(lead), 0, Gfx.fade(Theme.accent(), open));
        g.pose().popMatrix();
        g.drawString(font, sub, cx, cy + 20, Gfx.fade(Theme.subText(), open));
    }

    private void button(GuiGraphics g, int x, int y, int w, int h, String label, boolean sel, float open,
                        int mx, int my, Runnable r) {
        boolean over = mx >= x && mx < x + w && my >= y && my < y + h;
        int rgb = Theme.ACCENTS[Theme.accentIndex];
        int fill = sel ? Gfx.withAlpha(rgb, over ? 210 : 150) : (over ? Gfx.withAlpha(rgb, 70) : Theme.card());
        Gfx.panel(g, x, y, w, h, 5, Gfx.fade(fill, open), Gfx.fade(Gfx.withAlpha(rgb, over || sel ? 210 : 80), open));
        g.drawCenteredString(font, label, x + w / 2, y + (h - 8) / 2, Gfx.fade(Theme.text(), open));
        hits.add(new Hit(x, y, w, h, r));
    }

    private void place(GuiGraphics g, EditBox b, int x, int y, int w, int mx, int my, float pt) {
        b.setX(x);
        b.setY(y);
        b.setWidth(w);
        b.visible = true;
        b.active = true;
        b.render(g, mx, my, pt);
    }

    private void center(GuiGraphics g, String s, int y, int color, float open) {
        g.drawCenteredString(font, s, (cx + cr) / 2, y, Gfx.fade(color, open));
    }

    private void pointsLine(GuiGraphics g, float open) {
        center(g, "Entertainment points: " + points + "  (free, not redeemable, bet " + BET + ")",
                cb - 8, Theme.subText(), open);
    }

    // ================= dashboard =================

    private void dashboard(GuiGraphics g, int mx, int my, float open) {
        heading(g, "Welcome to ", "Media Auctions", "Pick a section to open it.", open);
        String[] sub = {"", "Pick an item, set the bid and the time", "Spin the coin, 50/50",
                "Solo wheel and multiplayer wheel", "Nine blocks, host wins ties", "Podium of the top donors",
                "Choose Twitch, TikTok or YouTube", "Switches, effects, name, IP, clock, colors"};
        int y = cy + 40;
        for (int i = 1; i < TABS.length; i++) {
            final int idx = i;
            boolean over = mx >= cx && mx < cr && my >= y && my < y + 26;
            int border = Gfx.withAlpha(Theme.ACCENTS[Theme.accentIndex], over ? 190 : 50);
            Gfx.panel(g, cx, y, cr - cx, 26, 5, Gfx.fade(over ? Gfx.withAlpha(Theme.ACCENTS[Theme.accentIndex], 50) : Theme.card(), open), Gfx.fade(border, open));
            g.drawString(font, TABS[i], cx + 10, y + 4, Gfx.fade(Theme.text(), open));
            g.drawString(font, sub[i], cx + 10, y + 14, Gfx.fade(Theme.subText(), open));
            g.drawString(font, ">", cr - 14, y + 9, Gfx.fade(Theme.subText(), open));
            hits.add(new Hit(cx, y, cr - cx, 26, () -> setTab(idx)));
            y += 29;
        }
    }

    // ================= auctions =================

    private static void loadItems() {
        if (ALL != null) return;
        ALL = new ArrayList<>();
        NAMES = new ArrayList<>();
        for (Item it : BuiltInRegistries.ITEM) {
            ItemStack s = new ItemStack(it);
            if (s.isEmpty()) continue;
            ALL.add(s);
            NAMES.add(s.getHoverName().getString().toLowerCase(Locale.ROOT));
        }
    }

    private void auctions(GuiGraphics g, int mx, int my, float pt, float open) {
        if (step == 0) {
            heading(g, "", "Auctions", "First pick an item.", open);
            button(g, (cx + cr) / 2 - 70, cy + 100, 140, 30, "Pick an item", true, open, mx, my, () -> {
                loadItems();
                lastQuery = null;
                scroll = 0;
                step = 1;
            });
            center(g, "Then you can set the minimum bid and the duration.", cy + 136, Theme.subText(), open);
            button(g, (cx + cr) / 2 - 70, cy + 162, 140, 24, "End current auction", false, open, mx, my, () -> {
                if (onEndAuction != null) {
                    onEndAuction.run();
                    auctionMsg = "Auction ended.";
                } else {
                    auctionMsg = "Not connected: add the onEndAuction hook in PayAlert.java.";
                }
            });
            center(g, auctionMsg, cy + 194, 0xFFFFC857, open);
            return;
        }
        if (step == 1) {
            heading(g, "Pick an ", "item", "Every Minecraft item and block. Click one to select it.", open);
            place(g, search, cx, cy + 38, 220, mx, my, pt);
            button(g, cr - 60, cy + 36, 60, 20, "Back", false, open, mx, my, () -> step = 0);
            String q = search.getValue().trim().toLowerCase(Locale.ROOT);
            if (!q.equals(lastQuery)) {
                lastQuery = q;
                filtered.clear();
                for (int i = 0; i < ALL.size(); i++) if (NAMES.get(i).contains(q)) filtered.add(i);
                scroll = 0;
            }
            gridX = cx;
            gridY = cy + 64;
            gridCols = Math.max(1, (cr - cx) / 18);
            gridRows = Math.max(1, (cb - 14 - gridY) / 18);
            int totalRows = (filtered.size() + gridCols - 1) / gridCols;
            scroll = Math.max(0, Math.min(scroll, Math.max(0, totalRows - gridRows)));
            hoverIdx = -1;
            for (int r = 0; r < gridRows; r++) {
                for (int c = 0; c < gridCols; c++) {
                    int idx = (scroll + r) * gridCols + c;
                    if (idx >= filtered.size()) break;
                    int x = gridX + c * 18, y = gridY + r * 18;
                    if (mx >= x && mx < x + 18 && my >= y && my < y + 18) {
                        hoverIdx = idx;
                        g.fill(x, y, x + 18, y + 18, Gfx.fade(Gfx.withAlpha(Theme.ACCENTS[Theme.accentIndex], 90), open));
                    }
                    g.renderItem(ALL.get(filtered.get(idx)), x + 1, y + 1);
                }
            }
            String info = hoverIdx >= 0 ? ALL.get(filtered.get(hoverIdx)).getHoverName().getString()
                    : filtered.size() + " items. Scroll to see more.";
            g.drawString(font, info, cx, cb - 8, Gfx.fade(Theme.subText(), open));
            return;
        }
        // step 2: form
        heading(g, "", "Auctions", "Set the minimum bid and the time.", open);
        Gfx.panel(g, cx, cy + 38, cr - cx, 30, 5, Gfx.fade(Theme.card(), open), Gfx.fade(Gfx.withAlpha(Theme.ACCENTS[Theme.accentIndex], 80), open));
        g.renderItem(picked, cx + 8, cy + 45);
        g.drawString(font, picked.getHoverName().getString(), cx + 32, cy + 49, Gfx.fade(Theme.text(), open));
        button(g, cr - 90, cy + 44, 82, 18, "Change item", false, open, mx, my, () -> step = 1);

        g.drawString(font, "Minimum bid", cx, cy + 80, Gfx.fade(Theme.text(), open));
        place(g, minBox, cx + 90, cy + 76, 100, mx, my, pt);
        for (int i = 0; i < PRESETS.length; i++) {
            final String p = PRESETS[i];
            int bx = cx + (i % 5) * 58, by = cy + 100 + (i / 5) * 22;
            button(g, bx, by, 54, 18, p, false, open, mx, my, () -> minBox.setValue(p));
        }
        g.drawString(font, "Duration", cx, cy + 156, Gfx.fade(Theme.text(), open));
        place(g, minutesBox, cx + 90, cy + 152, 40, mx, my, pt);
        g.drawString(font, "min", cx + 134, cy + 156, Gfx.fade(Theme.subText(), open));
        place(g, secondsBox, cx + 164, cy + 152, 40, mx, my, pt);
        g.drawString(font, "sec", cx + 208, cy + 156, Gfx.fade(Theme.subText(), open));
        button(g, cx, cy + 184, 120, 24, "Start auction", true, open, mx, my, this::startAuction);
        g.drawString(font, auctionMsg, cx, cy + 216, Gfx.fade(0xFFFFC857, open));
    }

    private void startAuction() {
        double min = parseAmount(minBox.getValue());
        long mins, secs;
        try {
            mins = Long.parseLong(minutesBox.getValue().trim());
            secs = Long.parseLong(secondsBox.getValue().trim());
        } catch (NumberFormatException e) {
            mins = -1;
            secs = -1;
        }
        long total = mins * 60 + secs;
        if (!(min > 0) || mins < 0 || secs < 0 || total <= 0 || total > 86400) {
            auctionMsg = "Use a bid like 100M and a time above 0 (max 24h).";
            return;
        }
        if (onStartAuction == null) {
            auctionMsg = "Not connected: add the onStartAuction hook in PayAlert.java.";
            return;
        }
        onStartAuction.accept(new AuctionRequest(picked.copy(), min, total * 1000));
        onClose();
    }

    static double parseAmount(String raw) {
        String s = raw.replace(",", "").replace("$", "").trim().toUpperCase(Locale.ROOT);
        double mult = 1;
        if (s.endsWith("K")) mult = 1e3;
        else if (s.endsWith("M")) mult = 1e6;
        else if (s.endsWith("B")) mult = 1e9;
        else if (s.endsWith("T")) mult = 1e12;
        if (mult > 1) s = s.substring(0, s.length() - 1);
        try {
            return Double.parseDouble(s) * mult;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ================= coinflip =================

    private void coinflip(GuiGraphics g, int mx, int my, float open) {
        heading(g, "", "Coinflip", "Heads is the opponent, tails is you. Fair 50/50.", open);
        long now = System.currentTimeMillis();
        float t = coinStart == 0 ? 1f : Math.min(1f, (now - coinStart) / 2400f);
        if (coinStart != 0 && t >= 1f && !coinDone) {
            coinDone = true;
            if (coinTails) {
                points += BET;
                coinMsg = "TAILS - YOU WIN! +" + BET + " points";
            } else {
                points = Math.max(0, points - BET);
                coinMsg = "HEADS - OPPONENT WINS  -" + BET + " points";
            }
        }
        double total = (6 + (coinTails ? 1 : 0)) * Math.PI;
        double ang = coinStart == 0 ? 0 : total * Gfx.ease(t);
        float c = (float) Math.cos(ang);
        int ccx = (cx + cr) / 2;
        int bob = coinStart != 0 && t < 1f ? -(int) (Math.sin(t * Math.PI) * 36) : 0;
        String me = Minecraft.getInstance().getUser().getName();
        center(g, "Heads: Opponent      Tails: " + me, cy + 40, Theme.subText(), open);
        drawCoin(g, ccx, cy + 120 + bob, 40, c, open);
        boolean spinning = coinStart != 0 && t < 1f;
        button(g, ccx - 45, cy + 184, 90, 24, spinning ? "..." : "Spin", true, open, mx, my, () -> {
            if (coinStart != 0 && !coinDone) return;
            coinStart = System.currentTimeMillis();
            coinTails = ThreadLocalRandom.current().nextBoolean();
            coinDone = false;
            coinMsg = "";
        });
        center(g, "50% / 50%", cy + 214, Theme.subText(), open);
        center(g, coinMsg, cy + 232, 0xFFFFD34D, open);
        pointsLine(g, open);
    }

    private void drawCoin(GuiGraphics g, int x, int y, int r, float cosA, float open) {
        float sx = Math.max(0.06f, Math.abs(cosA));
        for (int pass = 0; pass < 2; pass++) {
            int rr = pass == 0 ? r : r - 4;
            int color = pass == 0 ? 0xFFB8860B : (cosA >= 0 ? 0xFFFFD34D : 0xFFE9B93A);
            for (int dy = -rr; dy <= rr; dy++) {
                int hw = (int) (Math.sqrt((double) rr * rr - (double) dy * dy) * sx);
                g.fill(x - hw, y + dy, x + hw, y + dy + 1, Gfx.fade(color, open));
            }
        }
        if (sx > 0.5f) {
            g.drawCenteredString(font, cosA >= 0 ? "HEADS" : "TAILS", x, y - 4, Gfx.fade(0xFF7A5A00, open));
        }
    }

    // ================= wheel =================

    private void wheel(GuiGraphics g, int mx, int my, float open) {
        button(g, cr - 176, cy + 4, 84, 18, "Solo", wheelMode == 0, open, mx, my, () -> wheelMode = 0);
        button(g, cr - 88, cy + 4, 88, 18, "Multiplayer", wheelMode == 1, open, mx, my, () -> wheelMode = 1);
        if (wheelMode == 1) {
            multiWheel(g, mx, my, open);
            return;
        }
        heading(g, "", "Wheels", "Pick X or V, then spin. V pays 2X, X pays 0X.", open);
        long now = System.currentTimeMillis();
        float t = wheelStart == 0 ? 1f : Math.min(1f, (now - wheelStart) / 3500f);
        if (wheelStart != 0 && t >= 1f && !wheelDone) {
            wheelDone = true;
            boolean won = (wheelGreen && wheelPick == 2) || (!wheelGreen && wheelPick == 1);
            String landed = wheelGreen ? "V (2X)" : "X (0X)";
            if (won) {
                points += BET;
                wheelMsg = "Landed on " + landed + " - YOU WIN 2X! +" + BET + " points";
            } else {
                points = Math.max(0, points - BET);
                wheelMsg = "Landed on " + landed + " - you lose -" + BET + " points";
            }
        }
        double theta = wheelStart == 0 ? 0 : wheelFinal * Gfx.ease(t);
        int ccx = (cx + cr) / 2, wy = cy + 128, r = 62;
        drawWheel(g, ccx, wy, r, theta, open);
        // pointer
        for (int i = 0; i < 10; i++) {
            g.fill(ccx - (9 - i), wy - r - 12 + i, ccx + (9 - i), wy - r - 11 + i, Gfx.fade(0xFFFFFFFF, open));
        }
        boolean spinning = wheelStart != 0 && !wheelDone;
        button(g, ccx - 56, cy + 200, 36, 22, "X", wheelPick == 1, open, mx, my, () -> wheelPick = 1);
        button(g, ccx + 20, cy + 200, 36, 22, "V", wheelPick == 2, open, mx, my, () -> wheelPick = 2);
        button(g, ccx - 45, cy + 228, 90, 22, spinning ? "..." : "Spin", true, open, mx, my, () -> {
            if (spinning) return;
            if (wheelPick == 0) {
                wheelMsg = "Pick X or V first.";
                return;
            }
            wheelGreen = ThreadLocalRandom.current().nextBoolean();
            wheelFinal = (5 + 0) * Math.PI * 2 + (wheelGreen ? Math.PI : 0);
            wheelStart = System.currentTimeMillis();
            wheelDone = false;
            wheelMsg = "";
        });
        center(g, wheelMsg, cy + 258, 0xFFFFD34D, open);
        pointsLine(g, open);
    }

    private void drawWheel(GuiGraphics g, int x, int y, int r, double theta, float open) {
        double cs = Math.cos(theta), sn = Math.sin(theta);
        int green = Gfx.fade(0xFF2FA84F, open), red = Gfx.fade(0xFFC93A3A, open);
        for (int dy = -r; dy <= r; dy++) {
            int hw = (int) Math.sqrt((double) r * r - (double) dy * dy);
            int xs;
            if (Math.abs(sn) < 1e-6) xs = cs * dy >= 0 ? -hw : hw;
            else xs = (int) Math.max(-hw, Math.min(hw, dy * cs / sn));
            // left segment [-hw, xs], right segment [xs, hw]
            int leftPositive = sn > 0 ? 1 : 0;
            if (Math.abs(sn) < 1e-6) {
                boolean positive = cs * dy > 0;
                g.fill(x - hw, y + dy, x + hw, y + dy + 1, positive ? green : red);
            } else {
                g.fill(x - hw, y + dy, x + xs, y + dy + 1, leftPositive == 1 ? green : red);
                g.fill(x + xs, y + dy, x + hw, y + dy + 1, leftPositive == 1 ? red : green);
            }
        }
        g.drawCenteredString(font, "V 2X", x + (int) (-sn * r * 0.5), y + (int) (cs * r * 0.5) - 4, Gfx.fade(0xFFFFFFFF, open));
        g.drawCenteredString(font, "X 0X", x + (int) (sn * r * 0.5), y - (int) (cs * r * 0.5) - 4, Gfx.fade(0xFFFFFFFF, open));
    }

    // ================= multiplayer wheel =================

    /** Viewers join by typing !join in the live chat while joining is open. */
    public static final class Multi {
        static final List<String> NAMES = new ArrayList<>();
        static volatile boolean joining;
        static volatile long joinEnd;
        static volatile int max = 10;

        private Multi() {
        }

        public static void onChat(String name, String message) {
            if (!joining || message == null || !message.trim().equalsIgnoreCase("!join")) return;
            synchronized (NAMES) {
                if (NAMES.contains(name) || NAMES.size() >= max) return;
                NAMES.add(name);
                if (NAMES.size() >= max) joining = false;
            }
        }
    }

    private static int toInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static final int[] PALETTE = {0xE0524D, 0x4D9BE0, 0x56C26A, 0xE0B34D, 0xA866E0, 0x4DD0C8, 0xE066A8, 0x9AA3B2};

    private void multiWheel(GuiGraphics g, int mx, int my, float open) {
        long now = System.currentTimeMillis();
        if (Multi.joining && now >= Multi.joinEnd) Multi.joining = false;
        heading(g, "Multiplayer ", "Wheel", "Viewers type !join in your live chat while joining is open.", open);
        g.drawString(font, "Max players", cx, cy + 46, Gfx.fade(Theme.text(), open));
        place(g, maxBox, cx + 100, cy + 42, 40, mx, my, 0f);
        g.drawString(font, "Join time", cx, cy + 70, Gfx.fade(Theme.text(), open));
        place(g, mwMinBox, cx + 100, cy + 66, 36, mx, my, 0f);
        g.drawString(font, "min", cx + 140, cy + 70, Gfx.fade(Theme.subText(), open));
        place(g, mwSecBox, cx + 166, cy + 66, 36, mx, my, 0f);
        g.drawString(font, "sec", cx + 206, cy + 70, Gfx.fade(Theme.subText(), open));
        button(g, cx, cy + 92, 108, 20, Multi.joining ? "Joining..." : "Open joining", true, open, mx, my, () -> {
            int max = Math.max(2, Math.min(100, toInt(maxBox.getValue(), 10)));
            long secs = Math.max(5, toInt(mwMinBox.getValue(), 2) * 60L + toInt(mwSecBox.getValue(), 0));
            synchronized (Multi.NAMES) {
                Multi.NAMES.clear();
            }
            Multi.max = max;
            Multi.joinEnd = System.currentTimeMillis() + secs * 1000;
            Multi.joining = true;
            mwStart = 0;
            mwWinner = -1;
            mwDone = true;
            mwMsg = "";
        });
        button(g, cx + 112, cy + 92, 96, 20, "Test viewer", false, open, mx, my, () -> {
            synchronized (Multi.NAMES) {
                if (Multi.NAMES.size() < Math.max(2, toInt(maxBox.getValue(), 10))) {
                    Multi.NAMES.add("TestViewer" + (Multi.NAMES.size() + 1));
                }
            }
        });
        button(g, cx + 212, cy + 92, 52, 20, "Clear", false, open, mx, my, () -> {
            Multi.joining = false;
            synchronized (Multi.NAMES) {
                Multi.NAMES.clear();
            }
            mwStart = 0;
            mwWinner = -1;
            mwMsg = "";
        });
        List<String> names;
        synchronized (Multi.NAMES) {
            names = new ArrayList<>(Multi.NAMES);
        }
        String status = Multi.joining
                ? String.format(Locale.ROOT, "Joining closes in %d:%02d   (%d/%d)", Math.max(0, (Multi.joinEnd - now) / 60000),
                Math.max(0, ((Multi.joinEnd - now) / 1000) % 60), names.size(), Multi.max)
                : "Joining is closed (" + names.size() + " players)";
        g.drawString(font, status, cx, cy + 120, Gfx.fade(Theme.subText(), open));

        float t = mwStart == 0 ? 1f : Math.min(1f, (now - mwStart) / 4000f);
        if (mwStart != 0 && t >= 1f && !mwDone) {
            mwDone = true;
            mwMsg = "Winner: " + (mwWinner >= 0 && mwWinner < names.size() ? names.get(mwWinner) : "?");
        }
        double rot = mwStart == 0 ? 0 : mwFinal * Gfx.ease(t);
        int wx = cx + 120, wy = cy + 196, r = 56;
        drawSectors(g, wx, wy, r, rot, Math.max(1, names.size()), names.isEmpty(), open);
        for (int i = 0; i < 10; i++) {
            g.fill(wx - (9 - i), wy - r - 12 + i, wx + (9 - i), wy - r - 11 + i, Gfx.fade(0xFFFFFFFF, open));
        }
        boolean spinning = mwStart != 0 && !mwDone;
        button(g, wx - 55, cy + 262, 110, 22, spinning ? "..." : "Spin", true, open, mx, my, () -> {
            if (spinning || Multi.joining) {
                if (Multi.joining) mwMsg = "Wait for joining to close.";
                return;
            }
            if (names.size() < 2) {
                mwMsg = "Need at least 2 players.";
                return;
            }
            mwWinner = ThreadLocalRandom.current().nextInt(names.size());
            double center = (mwWinner + 0.5) * Math.PI * 2 / names.size();
            double offset = ((-Math.PI / 2 - center) % (Math.PI * 2) + Math.PI * 2) % (Math.PI * 2);
            mwFinal = 5 * Math.PI * 2 + offset;
            mwStart = System.currentTimeMillis();
            mwDone = false;
            mwMsg = "";
        });
        g.drawCenteredString(font, mwMsg, wx, cy + 292, Gfx.fade(0xFFFFD34D, open));
        g.drawString(font, "Players (" + names.size() + ")", cx + 310, cy + 40, Gfx.fade(Theme.accent(), open));
        for (int i = 0; i < Math.min(14, names.size()); i++) {
            int y = cy + 54 + i * 13;
            g.fill(cx + 310, y + 1, cx + 318, y + 9, Gfx.fade(0xFF000000 | PALETTE[i % PALETTE.length], open));
            boolean win = mwDone && mwStart != 0 && i == mwWinner;
            g.drawString(font, font.plainSubstrByWidth(names.get(i), 150), cx + 324, y,
                    Gfx.fade(win ? 0xFFFFD34D : Theme.text(), open));
        }
    }

    private void drawSectors(GuiGraphics g, int x, int y, int r, double rot, int n, boolean empty, float open) {
        double two = Math.PI * 2;
        for (int dy = -r; dy < r; dy += 3) {
            for (int dx = -r; dx < r; dx += 3) {
                if (dx * dx + dy * dy > r * r) continue;
                int color = 0xFF3A3F4B;
                if (!empty) {
                    double a = Math.atan2(dy, dx) - rot;
                    a = ((a % two) + two) % two;
                    int idx = Math.min(n - 1, (int) (a / two * n));
                    color = 0xFF000000 | PALETTE[idx % PALETTE.length];
                }
                g.fill(x + dx, y + dy, x + dx + 3, y + dy + 3, Gfx.fade(color, open));
            }
        }
    }

    // ================= block gamble =================

    private ItemStack[] bgItems() {
        if (BG_ITEMS == null) {
            BG_ITEMS = new ItemStack[]{new ItemStack(Items.DIRT), new ItemStack(Items.IRON_ORE),
                    new ItemStack(Items.IRON_BLOCK), new ItemStack(Items.EMERALD_BLOCK),
                    new ItemStack(Items.DIAMOND_BLOCK), new ItemStack(Items.WITHER_SKELETON_SKULL),
                    new ItemStack(Items.SPAWNER), new ItemStack(Items.MACE), new ItemStack(Items.TRIDENT)};
        }
        return BG_ITEMS;
    }

    private void bigItem(GuiGraphics g, ItemStack stack, int x, int y) {
        g.pose().pushMatrix();
        g.pose().translate((float) x, (float) y);
        g.pose().scale(3f, 3f);
        g.renderItem(stack, 0, 0);
        g.pose().popMatrix();
    }

    private void blockGamble(GuiGraphics g, int mx, int my, float open) {
        heading(g, "Block ", "Gamble", "Host and viewer each get a block from 1 to 9. Highest wins, a tie goes to the host.", open);
        ItemStack[] it = bgItems();
        for (int i = 0; i < 9; i++) {
            int x = cx + i * 55;
            Gfx.panel(g, x, cy + 38, 50, 38, 4, Gfx.fade(Theme.card(), open), Gfx.fade(Gfx.withAlpha(Theme.ACCENTS[Theme.accentIndex], 70), open));
            g.renderItem(it[i], x + 17, cy + 41);
            g.drawCenteredString(font, "" + (i + 1), x + 25, cy + 63, Gfx.fade(Theme.text(), open));
        }
        StringBuilder l1 = new StringBuilder(), l2 = new StringBuilder();
        for (int i = 0; i < 9; i++) (i < 5 ? l1 : l2).append(i + 1).append(" ").append(BG_NAMES[i]).append("   ");
        g.drawString(font, l1.toString(), cx, cy + 82, Gfx.fade(Theme.subText(), open));
        g.drawString(font, l2.toString(), cx, cy + 94, Gfx.fade(Theme.subText(), open));

        long now = System.currentTimeMillis();
        float t = bgStart == 0 ? 1f : Math.min(1f, (now - bgStart) / 2600f);
        if (bgStart != 0 && t >= 1f && !bgDone) {
            bgDone = true;
            if (bgHost >= bgViewer) {
                bgHostWins++;
                bgMsg = bgHost == bgViewer ? "Same block: the HOST wins!" : "HOST wins!";
            } else {
                bgViewerWins++;
                bgMsg = "VIEWER wins!";
            }
        }
        boolean hostShown = bgStart == 0 || t >= 0.6f, viewerShown = bgStart == 0 || t >= 0.9f;
        int hostIdx = hostShown ? bgHost : (int) ((now / 90) % 9);
        int viewerIdx = viewerShown ? bgViewer : (int) ((now / 90 + 4) % 9);
        int hx = cx + 40, vx = cx + 300, py2 = cy + 120;
        Gfx.panel(g, hx, py2, 130, 92, 6, Gfx.fade(Theme.card(), open), Gfx.fade(Theme.accent(), open));
        Gfx.panel(g, vx, py2, 130, 92, 6, Gfx.fade(Theme.card(), open), Gfx.fade(Theme.accent(), open));
        g.drawCenteredString(font, "HOST", hx + 65, py2 + 6, Gfx.fade(Theme.accent(), open));
        g.drawCenteredString(font, "VIEWER", vx + 65, py2 + 6, Gfx.fade(Theme.accent(), open));
        bigItem(g, it[hostIdx], hx + 41, py2 + 22);
        bigItem(g, it[viewerIdx], vx + 41, py2 + 22);
        if (hostShown) g.drawCenteredString(font, (hostIdx + 1) + " " + BG_NAMES[hostIdx], hx + 65, py2 + 76, Gfx.fade(Theme.text(), open));
        if (viewerShown) g.drawCenteredString(font, (viewerIdx + 1) + " " + BG_NAMES[viewerIdx], vx + 65, py2 + 76, Gfx.fade(Theme.text(), open));
        boolean rolling = bgStart != 0 && !bgDone;
        button(g, cx + 182, py2 + 20, 110, 26, rolling ? "..." : "Roll", true, open, mx, my, () -> {
            if (rolling) return;
            bgHost = ThreadLocalRandom.current().nextInt(9);
            bgViewer = ThreadLocalRandom.current().nextInt(9);
            bgStart = System.currentTimeMillis();
            bgDone = false;
            bgMsg = "";
        });
        g.drawCenteredString(font, "vs", cx + 237, py2 + 60, Gfx.fade(Theme.subText(), open));
        g.drawString(font, "Viewer name", cx + 300, py2 + 100, Gfx.fade(Theme.text(), open));
        place(g, viewerBox, cx + 370, py2 + 96, 110, mx, my, 0f);
        center(g, bgMsg.isEmpty() ? " " : (bgDone ? bgMsg : ""), py2 + 124, 0xFFFFD34D, open);
        center(g, "Host wins: " + bgHostWins + "     Viewer wins: " + bgViewerWins + "     (free game, no points or prizes)",
                py2 + 142, Theme.subText(), open);
        center(g, "The host edge is shown on purpose: the host wins about 56% of rolls because ties go to the host.",
                py2 + 156, Theme.subText(), open);
    }

    // ================= leaderboard / top donators =================

    private static String money(double v) {
        if (v >= 1e12) return fmt(v / 1e12) + "T";
        if (v >= 1e9) return fmt(v / 1e9) + "B";
        if (v >= 1e6) return fmt(v / 1e6) + "M";
        if (v >= 1e3) return fmt(v / 1e3) + "K";
        return fmt(v);
    }

    private static String fmt(double d) {
        return d == Math.floor(d) ? "" + (long) d : String.format(Locale.ROOT, "%.1f", d);
    }

    private void leaderboard(GuiGraphics g, int mx, int my, float open, String title) {
        heading(g, "", title, preview ? "PREVIEW DATA - not real donations." : "Real donations received while the mod is running.", open);
        button(g, cr - 120, cy + 4, 120, 18, preview ? "Preview: ON" : "Preview: OFF", preview, open, mx, my, () -> preview = !preview);
        List<Map.Entry<String, Double>> rows = new ArrayList<>();
        if (preview) {
            rows.add(Map.entry("PlayerOne", 5.0e9));
            rows.add(Map.entry("PlayerTwo", 2.5e9));
            rows.add(Map.entry("PlayerThree", 1.0e9));
            rows.add(Map.entry("PlayerFour", 5.0e8));
            rows.add(Map.entry("PlayerFive", 1.0e8));
        } else {
            if (donors != null) {
                rows.addAll(new LinkedHashMap<>(donors.get()).entrySet());
            } else {
                synchronized (MediaMenu.class) {
                    rows.addAll(DONORS.entrySet());
                }
            }
            rows.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        }
        if (rows.isEmpty()) {
            center(g, "No donations yet. They appear here when someone pays you.", cy + 120, Theme.subText(), open);
            return;
        }
        int ccx = (cx + cr) / 2, base = cy + 232;
        int[] heights = {92, 64, 40};
        float k = Gfx.ease((System.currentTimeMillis() - lbStart) / 900f);
        int[] xs = {ccx - 36, ccx - 36 - 76, ccx - 36 + 76}; // gold middle, silver left, bronze right
        int[] colors = {0xFFE8B923, 0xFFC0C6CF, 0xFFCD7F32};
        for (int i = 0; i < 3 && i < rows.size(); i++) {
            var e = rows.get(i);
            int top = base - (int) (heights[i] * k);
            g.fill(xs[i], top, xs[i] + 72, base, Gfx.fade(colors[i], open));
            g.fill(xs[i], top, xs[i] + 72, top + 3, Gfx.fade(0xFFFFFFFF, open));
            g.drawCenteredString(font, "" + (i + 1), xs[i] + 36, top + 10, Gfx.fade(0xFF3A2A00, open));
            g.drawCenteredString(font, money(e.getValue() * k), xs[i] + 36, top - 26, Gfx.fade(colors[i], open));
            g.drawCenteredString(font, font.plainSubstrByWidth(e.getKey(), 80), xs[i] + 36, top - 14, Gfx.fade(Theme.text(), open));
        }
        for (int i = 3; i < 5 && i < rows.size(); i++) {
            var e = rows.get(i);
            int y = base + 10 + (i - 3) * 16;
            g.drawString(font, (i + 1) + ".  " + font.plainSubstrByWidth(e.getKey(), 120) + "   " + money(e.getValue()),
                    ccx - 70, y, Gfx.fade(Theme.text(), open));
        }
    }

    // ================= live integration =================

    private void live(GuiGraphics g, int mx, int my, float pt, float open) {
        heading(g, "Live ", "Integration", "First pick your platform, then enter your username.", open);
        String[] plats = {"Twitch", "TikTok", "YouTube"};
        for (int i = 0; i < 3; i++) {
            final String p = plats[i];
            button(g, cx + i * 100, cy + 48, 94, 26, p, Theme.platform.equals(p), open, mx, my, () -> Theme.platform = p);
        }
        g.drawString(font, "Username", cx, cy + 92, Gfx.fade(Theme.text(), open));
        place(g, userBox, cx, cy + 104, 220, mx, my, pt);
        button(g, cx, cy + 130, 90, 22, "Save", true, open, mx, my, () -> {
            Theme.username = userBox.getValue().trim();
            Theme.save();
            liveMsg = "Saved: " + Theme.platform + " / " + Theme.username;
        });
        g.drawString(font, liveMsg, cx, cy + 160, Gfx.fade(0xFF2FD65F, open));
        if (Theme.platform.equals("TikTok") && onLinkToggle != null) {
            g.drawString(font, liveStatus != null ? liveStatus.get() : "", cx, cy + 184, Gfx.fade(Theme.text(), open));
            button(g, cx, cy + 198, 130, 22, "Link / Unlink TikTok", false, open, mx, my, onLinkToggle);
            button(g, cx + 138, cy + 198, 130, 22, "Start / End live", false, open, mx, my, onLiveToggle);
            g.drawString(font, "TikTok connects through the TikFinity desktop app.", cx, cy + 228, Gfx.fade(Theme.subText(), open));
        } else {
            g.drawString(font, "Twitch and YouTube connectors are not built yet; your choice is only saved.", cx, cy + 184, Gfx.fade(Theme.subText(), open));
        }
    }

    // ================= settings =================

    private int sliderX() {
        return cx + 150;
    }

    private int settingsPage = 0;

    private void settings(GuiGraphics g, int mx, int my, float open) {
        heading(g, "", "Settings", "Changes apply instantly and are saved automatically.", open);
        button(g, cr - 206, cy + 4, 60, 18, "Look", settingsPage == 0, open, mx, my, () -> settingsPage = 0);
        button(g, cr - 142, cy + 4, 64, 18, "Effects", settingsPage == 1, open, mx, my, () -> settingsPage = 1);
        button(g, cr - 74, cy + 4, 74, 18, "Display", settingsPage == 2, open, mx, my, () -> settingsPage = 2);
        if (settingsPage == 1) {
            effectSettings(g, mx, my, open);
            return;
        }
        if (settingsPage == 2) {
            displaySettings(g, mx, my, open);
            return;
        }
        int top = cy + 44;
        int accent = Theme.accent();
        g.drawString(font, "Accent color", cx, top + 4, Gfx.fade(Theme.text(), open));
        for (int i = 0; i < Theme.ACCENTS.length; i++) {
            final int idx = i;
            int sx = sliderX() + i * 24;
            if (i == Theme.accentIndex) Gfx.rounded(g, sx - 2, top - 2, 20, 20, 5, Gfx.fade(0xFFFFFFFF, open));
            Gfx.rounded(g, sx, top, 16, 16, 4, Gfx.fade(0xFF000000 | Theme.ACCENTS[i], open));
            hits.add(new Hit(sx, top, 16, 16, () -> {
                Theme.accentIndex = idx;
                Theme.save();
            }));
        }
        slider(g, "Glass transparency", top + 34, (Theme.glass - 0.25f) / 0.70f, open, accent);
        slider(g, "Animation speed", top + 68, (Theme.anim - 0.5f) / 1.5f, open, accent);
        g.drawString(font, "Theme", cx, top + 108, Gfx.fade(Theme.text(), open));
        Gfx.panel(g, sliderX(), top + 102, 80, 20, 5, Gfx.fade(Theme.card(), open),
                Gfx.fade(Gfx.withAlpha(Theme.ACCENTS[Theme.accentIndex], 150), open));
        g.drawCenteredString(font, Theme.dark ? "Dark" : "Light", sliderX() + 40, top + 108, Gfx.fade(Theme.text(), open));
        hits.add(new Hit(sliderX(), top + 102, 80, 20, () -> {
            Theme.dark = !Theme.dark;
            Theme.save();
        }));
    }

    private void toggle(GuiGraphics g, int x, int y, int w, String label, boolean on, float open, int mx, int my, Runnable r) {
        button(g, x, y, w, 20, label + ": " + (on ? "ON" : "OFF"), on, open, mx, my, () -> {
            r.run();
            Theme.save();
        });
    }

    private void displaySettings(GuiGraphics g, int mx, int my, float open) {
        int y = cy + 40;
        g.drawString(font, "Your name", cx, y + 5, Gfx.fade(Theme.text(), open));
        place(g, nameBox, cx + 90, y, 200, mx, my, 0f);
        y += 30;
        toggle(g, cx, y, 240, "Name in the menu", Opts.nameInMenu, open, mx, my, () -> Opts.nameInMenu = !Opts.nameInMenu);
        y += 24;
        toggle(g, cx, y, 240, "Name on screen", Opts.nameOnScreen, open, mx, my, () -> Opts.nameOnScreen = !Opts.nameOnScreen);
        y += 24;
        toggle(g, cx, y, 240, "Server IP on screen", Opts.ipOnScreen, open, mx, my, () -> Opts.ipOnScreen = !Opts.ipOnScreen);
        y += 24;
        toggle(g, cx, y, 240, "Clock on screen", Opts.clockOnScreen, open, mx, my, () -> Opts.clockOnScreen = !Opts.clockOnScreen);
        toggle(g, cx + 250, y, 240, "24-hour clock", Opts.clock24h, open, mx, my, () -> Opts.clock24h = !Opts.clock24h);
        y += 24;
        button(g, cx, y, 490, 20, "Time zone: " + TZ_LABELS[Opts.tzIndex] + "  (click to change)", false, open, mx, my, () -> {
            Opts.tzIndex = (Opts.tzIndex + 1) % TZ_IDS.length;
            Theme.save();
        });
        g.drawString(font, "Streaming? Turn the IP off before you go live.", cx, y + 30, Gfx.fade(Theme.subText(), open));
    }

    private void effectSettings(GuiGraphics g, int mx, int my, float open) {
        int y = cy + 40, col2 = cx + 250, w = 240;
        toggle(g, cx, y, w, "Comments on screen", Opts.commentsOn, open, mx, my, () -> Opts.commentsOn = !Opts.commentsOn);
        toggle(g, col2, y, w, "Gifts on screen", Opts.giftBannerOn, open, mx, my, () -> Opts.giftBannerOn = !Opts.giftBannerOn);
        y += 24;
        toggle(g, cx, y, w, "Gift effects", Opts.giftEffectsOn, open, mx, my, () -> Opts.giftEffectsOn = !Opts.giftEffectsOn);
        toggle(g, col2, y, w, "Donation effects", Opts.payEffectsOn, open, mx, my, () -> Opts.payEffectsOn = !Opts.payEffectsOn);
        y += 30;
        g.drawString(font, "How crazy the effects are", cx, y + 6, Gfx.fade(Theme.text(), open));
        String[] lv = {"1x", "10x", "100x", "1000x"};
        for (int i = 0; i < 4; i++) {
            final int lvl = i;
            button(g, cx + 190 + i * 76, y, 70, 20, lv[i], Opts.craziness == i, open, mx, my, () -> {
                Opts.craziness = lvl;
                Theme.save();
            });
        }
        y += 30;
        g.drawString(font, "Donation effects by amount (Test plays one, changes no stats)", cx, y, Gfx.fade(Theme.subText(), open));
        String[] names = {"100M-499M Bombs", "500M-999M Earth", "1B-9.9B Black hole", "10B-99B Planets", "100B-999B Ninja", "1T+ Everything"};
        double[] amounts = {1e8, 5e8, 1e9, 1e10, 1e11, 1e12};
        for (int i = 0; i < 6; i++) {
            final int tier = i + 1;
            final double amt = amounts[i];
            int x = cx + (i % 2) * 250, yy = y + 14 + (i / 2) * 24;
            toggle(g, x, yy, 178, names[i], Opts.tierOn[tier], open, mx, my, () -> Opts.tierOn[tier] = !Opts.tierOn[tier]);
            button(g, x + 182, yy, 52, 20, "Test", false, open, mx, my, () -> {
                onClose();
                Effects.preview(amt);
            });
        }
        g.drawString(font, "10M-99M: corner card only, no effect.  Doughnut freezes you for 5 seconds.",
                cx, y + 14 + 3 * 24 + 4, Gfx.fade(Theme.subText(), open));
        toggle(g, cx, y + 14 + 3 * 24 + 22, 490, "Reduced motion (no shake, no screen flashes)", Opts.reducedMotion, open, mx, my,
                () -> Opts.reducedMotion = !Opts.reducedMotion);
    }

    private void slider(GuiGraphics g, String label, int y, float v, float open, int accent) {
        g.drawString(font, label, cx, y + 2, Gfx.fade(Theme.text(), open));
        int x = sliderX(), w = 150;
        Gfx.rounded(g, x, y + 5, w, 4, 2, Gfx.fade(Theme.card(), open));
        Gfx.rounded(g, x, y + 5, (int) (w * v), 4, 2, Gfx.fade(accent, open));
        Gfx.rounded(g, x + (int) (w * v) - 4, y + 1, 8, 12, 4, Gfx.fade(0xFFFFFFFF, open));
    }

    // ================= input =================

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x(), my = event.y();
        if (event.button() == 0) {
            for (int i = hits.size() - 1; i >= 0; i--) {
                Hit h = hits.get(i);
                if (mx >= h.x() && mx < h.x() + h.w() && my >= h.y() && my < h.y() + h.h()) {
                    h.r().run();
                    return true;
                }
            }
            if (tab == 1 && step == 1 && mx >= gridX && mx < gridX + gridCols * 18
                    && my >= gridY && my < gridY + gridRows * 18) {
                int idx = (scroll + (int) ((my - gridY) / 18)) * gridCols + (int) ((mx - gridX) / 18);
                if (idx >= 0 && idx < filtered.size()) {
                    picked = ALL.get(filtered.get(idx)).copy();
                    step = 2;
                    auctionMsg = "";
                    return true;
                }
            }
            if (tab == 7 && settingsPage == 0) {
                int top = cy + 44;
                if (my >= top + 30 && my < top + 52) dragging = 0;
                else if (my >= top + 64 && my < top + 86) dragging = 1;
                if (dragging >= 0 && mx >= sliderX() - 6 && mx <= sliderX() + 156) {
                    applySlider(mx);
                    return true;
                }
                dragging = -1;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double sx, double sy) {
        if (tab == 1 && step == 1) {
            scroll = Math.max(0, scroll - (int) Math.signum(sy) * 2);
            return true;
        }
        return super.mouseScrolled(x, y, sx, sy);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (dragging >= 0) {
            applySlider(event.x());
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging >= 0) {
            dragging = -1;
            Theme.save();
            return true;
        }
        return super.mouseReleased(event);
    }

    private void applySlider(double mx) {
        float v = Math.max(0f, Math.min(1f, (float) ((mx - sliderX()) / 150.0)));
        if (dragging == 0) Theme.glass = 0.25f + v * 0.70f;
        else if (dragging == 1) Theme.anim = 0.5f + v * 1.5f;
    }

    // ================= HUD: name tag and server IP =================

    public static void hud(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        var font = mc.font;
        int y = 6;
        int rim = Gfx.withAlpha(Theme.ACCENTS[Theme.accentIndex], 200);
        if (Opts.nameOnScreen && !Opts.displayName.isEmpty()) {
            Gfx.panel(g, 6, y, font.width(Opts.displayName) + 14, 16, 5, 0xCC141420, rim);
            g.drawString(font, Opts.displayName, 13, y + 4, 0xFFFFFFFF);
            y += 20;
        }
        if (Opts.clockOnScreen) {
            ZoneId zone = TZ_IDS[Opts.tzIndex] == null ? ZoneId.systemDefault() : ZoneId.of(TZ_IDS[Opts.tzIndex]);
            String time = ZonedDateTime.now(zone).format(DateTimeFormatter.ofPattern(Opts.clock24h ? "HH:mm" : "h:mm a", Locale.ENGLISH));
            Gfx.panel(g, 6, y, font.width(time) + 14, 16, 5, 0xCC141420, rim);
            g.drawString(font, time, 13, y + 4, 0xFFFFE9A8);
            y += 20;
        }
        if (Opts.ipOnScreen) {
            var sd = mc.getCurrentServer();
            String ip = sd != null ? sd.ip : "Singleplayer";
            Gfx.panel(g, 6, y, font.width(ip) + 14, 16, 5, 0xCC141420, rim);
            g.drawString(font, ip, 13, y + 4, 0xFFB8E8FF);
        }
    }

    // ================= Notes: floating chat and gift cards =================

    public static final class Notes {
        public static String hint = "Del";
        private static final List<Note> LIST = new ArrayList<>();

        private static final class Note {
            boolean chat;
            String name, text;
            long born;
        }

        public static void add(boolean chat, String name, String text) {
            Note n = new Note();
            n.chat = chat;
            n.name = name;
            n.text = text;
            n.born = System.currentTimeMillis();
            synchronized (LIST) {
                LIST.add(n);
                while (LIST.size() > 6) LIST.remove(0);
            }
        }

        /** Pops the newest card (bound to a key, default Delete). */
        public static void pop() {
            synchronized (LIST) {
                if (!LIST.isEmpty()) LIST.remove(LIST.size() - 1);
            }
        }

        public static void render(GuiGraphics g) {
            long now = System.currentTimeMillis();
            var font = Minecraft.getInstance().font;
            int w = g.guiWidth(), y = 60;
            synchronized (LIST) {
                LIST.removeIf(n -> now - n.born > 10000);
                for (int i = 0; i < LIST.size(); i++) {
                    Note n = LIST.get(i);
                    float age = (now - n.born) / 1000f;
                    float in = Gfx.ease(age / 0.35f);
                    float a = Math.min(1f, Math.max(0f, (10f - age) / 0.5f));
                    int cw = 190, ch = 26;
                    int x = (int) (w - (cw + 8) * in);
                    int yy = y + (int) (Math.sin(age * 2.2 + i) * 2);
                    int color = n.chat ? 0xFFB58CFF : 0xFFFFD34D;
                    Gfx.panel(g, x, yy, cw, ch, 5, Gfx.fade(0xE0141420, a), Gfx.fade(color, a));
                    g.drawString(font, font.plainSubstrByWidth(n.chat ? n.name : "Gift", 174), x + 8, yy + 4, Gfx.fade(color, a));
                    g.drawString(font, font.plainSubstrByWidth(n.text, 174), x + 8, yy + 14, Gfx.fade(0xFFFFFFFF, a));
                    y += ch + 4;
                }
                if (!LIST.isEmpty()) {
                    g.drawString(font, "Press [" + hint + "] to pop", w - 110, y, 0x99FFFFFF);
                }
            }
        }
    }

    // ================= Opts: switches the rest of the mod reads =================

    public static final class Opts {
        public static boolean commentsOn = true;     // live comments on screen
        public static boolean giftBannerOn = true;   // "X sent a gift" banner on screen
        public static boolean giftEffectsOn = true;  // galaxy, doughnut freeze, rose, hearts
        public static boolean payEffectsOn = true;   // donation effects by amount
        public static int craziness = 0;             // 0..3 = 1x, 10x, 100x, 1000x
        public static String displayName = "";       // your name, shown in the menu and/or on screen
        public static boolean nameInMenu = true, nameOnScreen = true, ipOnScreen = false;
        public static boolean clockOnScreen = false, clock24h = true, reducedMotion = false;
        public static int tzIndex = 0;
        // index = effect tier (0 is the corner card, which is always on)
        public static boolean[] tierOn = {true, true, true, true, true, true, true};

        private Opts() {
        }
    }

    // ================= Effects: donation effects by amount =================
    // 10M-99M corner card only | 100M-499M bombs | 500M-999M Earth + meteors | 1B-9.9B black hole
    // 10B-99B planets crash | 100B-999B ninja domain | 1T everything

    public static final class Effects {
        /** 0 = small boom, 1 = big boom, 2 = thunder, 3 = card ding. PayAlert plays the sounds. */
        public static java.util.function.IntConsumer sound = s -> {
        };
        private static final java.util.ArrayDeque<Job> QUEUE = new java.util.ArrayDeque<>();
        private static Job cur;
        private static final float[] END = {4f, 6.5f, 10f, 9f, 10f, 11f, 14f};

        private static final class Job {
            String player, amount;
            int tier, fired;
            long start;
        }

        public static int tierOf(double v) {
            return v >= 1e12 ? 6 : v >= 1e11 ? 5 : v >= 1e10 ? 4 : v >= 1e9 ? 3 : v >= 5e8 ? 2 : v >= 1e8 ? 1 : 0;
        }

        /** Real payment. fullEffects false = only the corner card. */
        public static void trigger(String player, double v, boolean fullEffects) {
            queue(player, v, fullEffects, false);
        }

        /** Panic key: stops every donation effect right now. */
        public static void stopAll() {
            QUEUE.clear();
            cur = null;
        }

        /** Test button: ignores the on/off switches. Changes no stats. */
        public static void preview(double v) {
            queue("TestPlayer", v, true, true);
        }

        private static void queue(String player, double v, boolean full, boolean force) {
            Job j = new Job();
            j.player = player;
            j.amount = "$" + money(v);
            int t = tierOf(v);
            if (!full || (!force && (!Opts.payEffectsOn || !Opts.tierOn[t]))) t = 0;
            j.tier = t;
            QUEUE.add(j);
        }

        private static void fire(int bit, boolean cond, int snd) {
            if (cond && (cur.fired & (1 << bit)) == 0) {
                cur.fired |= 1 << bit;
                sound.accept(snd);
            }
        }

        private static int argb(int a, int rgb) {
            return (Math.max(0, Math.min(255, a)) << 24) | rgb;
        }

        public static void render(GuiGraphics g) {
            if (cur == null) {
                cur = QUEUE.poll();
                if (cur == null) return;
                cur.start = System.nanoTime();
                if (cur.tier == 0) sound.accept(3);
            }
            float t = (System.nanoTime() - cur.start) / 1e9f;
            float end = END[cur.tier];
            if (t > end) {
                cur = null;
                return;
            }
            int w = g.guiWidth(), h = g.guiHeight(), cx = w / 2, cy = h / 2;
            if (cur.tier > 0) {
                float sh = shake(t) * (1 + Opts.craziness * 0.5f);
                g.pose().pushMatrix();
                g.pose().translate((float) Math.sin(t * 71) * sh, (float) Math.cos(t * 53) * sh);
                switch (cur.tier) {
                    case 1 -> {
                        bombs(g, t, w, h);
                        if (t > 3f) bigText(g, t - 3f, cx, cy);
                    }
                    case 2 -> earth(g, t, w, h, cx, cy);
                    case 3 -> {
                        blackHole(g, t, 4f, cx, cy, w, h);
                        fire(0, t >= 4f, 1);
                        if (t > 4f) {
                            rings(g, t - 4f, cx, cy, w, 2);
                            bigText(g, t - 4f, cx, cy);
                        }
                    }
                    case 4 -> {
                        planets(g, t, 5f, cx, cy, w, h);
                        fire(0, t >= 5f, 1);
                        fire(1, t >= 5f, 2);
                        if (t > 5f) {
                            rings(g, t - 5f, cx, cy, w, 3);
                            bigText(g, t - 5f, cx, cy);
                        }
                    }
                    case 5 -> {
                        domain(g, t, w, h, cx, cy);
                        fire(0, t >= 5f, 1);
                        fire(1, t >= 5f, 2);
                        if (t > 5f) {
                            if (!Opts.reducedMotion) g.fill(0, 0, w, h, argb((int) (170 * Math.max(0, 1 - (t - 5f) / 0.4f)), 0xFFFFFF));
                            rings(g, t - 5f, cx, cy, w, 3);
                            bigText(g, t - 5f, cx, cy + h / 5);
                        }
                    }
                    default -> everything(g, t, w, h, cx, cy);
                }
                g.pose().popMatrix();
            }
            if (cur.tier >= 2) {
                int bar = (int) (h * 0.09f * Gfx.ease(Math.min(t / 0.6f, Math.max(0, (end - t) / 0.6f))));
                g.fill(0, 0, w, bar, 0xFF000000);
                g.fill(0, h - bar, w, h, 0xFF000000);
            }
            card(g, t, w, end);
        }

        private static float shake(float t) {
            if (Opts.reducedMotion) return 0;
            float[] at;
            float amp;
            switch (cur.tier) {
                case 1 -> {
                    at = new float[]{1.0f, 1.6f, 2.2f, 2.8f, 3.4f};
                    amp = 3;
                }
                case 2 -> {
                    at = new float[]{2f, 3f, 4f, 6.5f};
                    amp = 5;
                }
                case 3 -> {
                    at = new float[]{4f};
                    amp = 12;
                }
                case 4 -> {
                    at = new float[]{5f};
                    amp = 14;
                }
                case 5 -> {
                    at = new float[]{5f};
                    amp = 9;
                }
                default -> {
                    at = new float[]{4f};
                    amp = 18;
                }
            }
            float s = 0;
            for (float a : at) {
                float d = t - a;
                if (d > 0 && d < 1f) s = Math.max(s, amp * (1 - d));
            }
            return s;
        }

        // ---------- shared drawing ----------

        private static void circle(GuiGraphics g, float x, float y, float r, int color) {
            int radius = (int) r;
            for (int dy = -radius; dy < radius; dy += 2) {
                float mid = dy + 1;
                int half = (int) Math.sqrt(Math.max(0, radius * radius - mid * mid));
                g.fill((int) x - half, (int) y + dy, (int) x + half, (int) y + dy + 2, color);
            }
        }

        private static void explosion(GuiGraphics g, float s, float x, float y, float max, int sparks, boolean flash) {
            float p = Math.min(1, s / 1.4f);
            float out = 1 - (1 - p) * (1 - p) * (1 - p);
            int alpha = (int) (255 * (1 - p));
            if (flash && !Opts.reducedMotion && s < 0.35f) g.fill(0, 0, g.guiWidth(), g.guiHeight(), argb((int) (170 * (1 - s / 0.35f)), 0xFFF2CC));
            if (alpha <= 0) return;
            circle(g, x, y - p * max * 0.15f, max * 0.45f * out, argb(alpha / 2, 0x333333));
            circle(g, x, y, max * 0.55f * out, argb(alpha / 2, 0xFF4500));
            circle(g, x, y, max * 0.38f * out, argb(alpha * 2 / 3, 0xFFA500));
            circle(g, x, y, max * 0.2f * out, argb(alpha, 0xFFF4B0));
            java.util.Random rnd = new java.util.Random(sparks);
            for (int i = 0; i < sparks; i++) {
                double a = rnd.nextFloat() * Math.PI * 2;
                float d = max * out * (0.2f + rnd.nextFloat() * 0.8f);
                int px = (int) (x + Math.cos(a) * d);
                int py = (int) (y + Math.sin(a) * d + p * p * max * 0.25f);
                int size = 2 + rnd.nextInt(4);
                g.fill(px, py, px + size, py + size, argb(alpha, i % 2 == 0 ? 0xFFD23F : 0xFF5A1F));
            }
        }

        private static void meteor(GuiGraphics g, float p, float tx, float ty, float r, int w, int h) {
            float x = tx + (1 - p) * w * 0.55f;
            float y = ty - (1 - p) * (ty + h * 0.25f);
            for (int i = 12; i > 0; i--) {
                int color = i > 6 ? 0x66FF2A00 : 0xBBFF9A00;
                circle(g, x + i * r * 0.35f, y - i * r * 0.45f, r * (1 - i / 16f), color);
            }
            circle(g, x, y, r, 0xFFFF7A00);
            circle(g, x, y, r * 0.75f, 0xFF4A2E22);
            circle(g, x - r * 0.25f, y - r * 0.2f, r * 0.22f, 0xFF2A1810);
        }

        private static void rings(GuiGraphics g, float s, int cx, int cy, int w, int count) {
            for (int k = 0; k < count; k++) {
                float p = (s - k * 0.22f) / 1.1f;
                if (p <= 0 || p >= 1) continue;
                float radius = p * w * 0.7f;
                for (int i = 0; i < 180; i++) {
                    double a = i * Math.PI / 90;
                    int x = (int) (cx + Math.cos(a) * radius), y = (int) (cy + Math.sin(a) * radius * 0.65f);
                    g.fill(x - 2, y - 2, x + 3, y + 3, argb((int) (230 * (1 - p)), 0xFFFFFF));
                }
            }
        }

        private static void space(GuiGraphics g, float t, int w, int h, int tint) {
            g.fill(-40, -40, w + 40, h + 40, argb((int) (210 * Math.min(1, t)), tint));
            java.util.Random rnd = new java.util.Random(99);
            for (int i = 0; i < 200; i++) {
                int x = rnd.nextInt(w), y = rnd.nextInt(h);
                g.fill(x, y, x + 1, y + 1, 0xCCFFFFFF);
            }
        }

        private static void bigText(GuiGraphics g, float s, int cx, int cy) {
            float p = Math.min(1, s / 0.4f);
            float q = p - 1;
            float scale = 1 + 2.7f * q * q * q + 1.7f * q * q;
            scale *= 1 + 0.08f * (float) Math.sin(s * 12);
            if (scale <= 0.05f) return;
            var font = Minecraft.getInstance().font;
            g.pose().pushMatrix();
            g.pose().translate((float) cx, (float) cy);
            g.pose().rotate((float) Math.sin(s * 9) * 0.07f);
            g.pose().scale(scale * 3, scale * 3);
            g.drawCenteredString(font, cur.player, 0, -10, 0xFFFFFFFF);
            g.drawCenteredString(font, cur.amount, 0, 2, 0xFF55FF55);
            g.pose().popMatrix();
        }

        /** Top-right corner card, used by every tier (and alone for 10M-99M). */
        private static void card(GuiGraphics g, float t, int w, float end) {
            float in = Math.min(1, t / 0.45f);
            float out = Math.max(0, (t - (end - 0.45f)) / 0.45f);
            float shown = (1 - (1 - in) * (1 - in) * (1 - in)) * (1 - out * out * out);
            int width = 160, height = 36;
            int x = (int) (w - (width + 8) * shown), y = 8;
            var font = Minecraft.getInstance().font;
            g.fill(x, y, x + width, y + height, 0xE6141420);
            g.fill(x, y, x + 3, y + height, 0xFF55FF55);
            g.fill(x + 3, y + height - 2, x + 3 + (int) ((width - 3) * (1 - t / end)), y + height, 0xFF55FF55);
            g.drawString(font, cur.player + " paid you", x + 10, y + 8, 0xFFFFFFFF);
            g.drawString(font, cur.amount, x + 10, y + 20, 0xFF55FF55);
        }

        // ---------- 100M - 499M: bombs ----------

        private static void bombs(GuiGraphics g, float t, int w, int h) {
            int n = 5 * (1 + Opts.craziness);
            java.util.Random r = new java.util.Random(11);
            for (int i = 0; i < n; i++) {
                float bx = w * (0.1f + 0.8f * r.nextFloat()), by = h * (0.3f + 0.55f * r.nextFloat());
                float s = t - (0.2f + i * (3f / n));
                if (s < 0) continue;
                if (s < 0.5f) {
                    float p = s / 0.5f;
                    float y = by - (1 - p * p) * h * 0.9f;
                    float rad = h * 0.035f;
                    circle(g, bx, y, rad, 0xFF1A1A1F);
                    circle(g, bx - rad * 0.3f, y - rad * 0.3f, rad * 0.3f, 0x66FFFFFF);
                    g.fill((int) bx - 1, (int) (y - rad * 1.5f), (int) bx + 1, (int) (y - rad * 0.8f), 0xFF8B6B3A);
                    circle(g, bx, y - rad * 1.6f, 3 + (int) (Math.sin(t * 40) * 1.5), 0xFFFFB300);
                } else {
                    fire(Math.min(i, 29), true, 0);
                    explosion(g, s - 0.5f, bx, by, h * 0.2f, 25, false);
                }
            }
        }

        // ---------- 500M - 999M: Earth, 3 meteors, mega meteor ----------

        private static void earth(GuiGraphics g, float t, int w, int h, int cx, int cy) {
            space(g, t, w, h, 0x02030C);
            float er = h * 0.2f * Math.min(1, 0.4f + t / 1.2f);
            float split = t > 6.5f ? Math.min(1, (t - 6.5f) / 1.6f) * w * 0.14f : 0;
            if (t < 6.5f) circle(g, cx, cy, er * 1.08f, 0x3355AAFF);
            int ocean = 0xFF2F6FD0;
            for (int dy = -(int) er; dy < (int) er; dy++) {
                int hw = (int) Math.sqrt(Math.max(0, er * er - (float) dy * dy));
                if (split <= 0) {
                    g.fill(cx - hw, cy + dy, cx + hw, cy + dy + 1, ocean);
                } else {
                    g.fill(cx - hw - (int) split, cy + dy, cx - (int) split, cy + dy + 1, ocean);
                    g.fill(cx + (int) split, cy + dy, cx + hw + (int) split, cy + dy + 1, ocean);
                }
            }
            if (split > 0) {
                int edge = 4 + (int) (split * 0.05f);
                g.fill(cx - (int) split - edge, cy - (int) er, cx - (int) split, cy + (int) er, argb(220, 0xFF6A00));
                g.fill(cx + (int) split, cy - (int) er, cx + (int) split + edge, cy + (int) er, argb(220, 0xFF6A00));
            }
            java.util.Random lr = new java.util.Random(5);
            for (int i = 0; i < 8; i++) {
                double a = lr.nextDouble() * Math.PI * 2;
                float d = er * 0.62f * lr.nextFloat();
                float lx = (float) Math.cos(a) * d, ly = (float) Math.sin(a) * d;
                float lrad = er * (0.1f + 0.12f * lr.nextFloat());
                float off = split > 0 ? (lx < 0 ? -split : split) : 0;
                circle(g, cx + lx + off, cy + ly, lrad, 0xFF3FA34D);
            }
            float[] hitT = {2f, 3f, 4f};
            for (int k = 0; k < 3; k++) {
                double a = -0.9 + k * 1.0;
                float px = cx + (float) Math.cos(a) * er, py = cy + (float) Math.sin(a) * er;
                float s = t - hitT[k];
                if (s > -0.6f && s < 0) {
                    meteor(g, 1 + s / 0.6f, px, py, h * 0.022f, w, h);
                } else if (s >= 0 && t < 6.5f) {
                    fire(k, true, 0);
                    explosion(g, s, px, py, h * 0.1f, 18, false);
                    java.util.Random cr = new java.util.Random(70 + k);
                    for (int c = 0; c < 10; c++) {
                        double ca = a + (cr.nextDouble() - 0.5) * 1.4;
                        float d = s * h * (0.15f + 0.3f * cr.nextFloat());
                        float x = px + (float) Math.cos(ca) * d, y = py + (float) Math.sin(ca) * d + s * s * h * 0.08f;
                        int al = (int) (255 * Math.max(0, 1 - s / 2.2f));
                        g.fill((int) x, (int) y, (int) x + 4, (int) y + 4, argb(al, c % 2 == 0 ? 0x2F6FD0 : 0x3FA34D));
                    }
                }
            }
            float mt = 6.5f;
            if (t > 4.7f && t < mt) {
                float p = (t - 4.7f) / (mt - 4.7f);
                meteor(g, p * p, cx, cy, h * 0.13f, w, h);
            }
            if (t >= mt) {
                fire(10, true, 1);
                fire(11, true, 2);
                explosion(g, t - mt, cx, cy, w * 0.9f, 320, true);
                rings(g, t - mt, cx, cy, w, 2);
            }
            if (t > mt + 0.4f) bigText(g, t - mt - 0.4f, cx, cy);
        }

        // ---------- 1B - 9.9B: black hole ----------

        private static void blackHole(GuiGraphics g, float t, float hit, int cx, int cy, int w, int h) {
            if (t >= hit) {
                explosion(g, t - hit, cx, cy, w * 0.8f, 300, true);
                return;
            }
            float grow = Math.min(1, t / 1.2f);
            float collapse = Math.min(1, (hit - t) / 0.35f);
            float r = h * (0.14f + 0.12f * t / hit) * grow * collapse;
            g.fill(-40, -40, w + 40, h + 40, argb((int) (200 * grow), 0x05000A));
            circle(g, cx, cy, r * 1.6f, 0x448A2BE2);
            circle(g, cx, cy, r * 1.3f, 0x998A2BE2);
            circle(g, cx, cy, r * 1.1f, 0xEEFFB347);
            circle(g, cx, cy, r, 0xFF000000);
            java.util.Random rnd = new java.util.Random(7);
            for (int i = 0; i < 450; i++) {
                float life = (rnd.nextFloat() + t * (0.4f + t * 0.12f)) % 1f;
                float dist = r + (1 - life) * w * 0.55f;
                double a = rnd.nextFloat() * Math.PI * 2 + life * 7 + t;
                int x = (int) (cx + Math.cos(a) * dist);
                int y = (int) (cy + Math.sin(a) * dist * 0.5f);
                g.fill(x, y, x + 2, y + 2, argb((int) (255 * life), i % 3 == 0 ? 0xFFFFFF : 0xC07BFF));
            }
            int[] blocks = {0xFF5D9B3A, 0xFF8A5A32, 0xFF8F8F8F, 0xFF5CE0E6, 0xFFF2D13D, 0xFFD9361E};
            for (int i = 0; i < 36; i++) {
                float life = (rnd.nextFloat() + t * 0.55f) % 1f;
                float dist = (1 - life) * w * 0.6f;
                double a = rnd.nextFloat() * Math.PI * 2 + life * 5;
                int size = (int) (h * 0.03f * (1 - life)) + 1;
                g.pose().pushMatrix();
                g.pose().translate(cx + (float) Math.cos(a) * dist, cy + (float) Math.sin(a) * dist * 0.6f);
                g.pose().rotate(life * 12);
                g.fill(-size, -size, size, size, blocks[i % blocks.length]);
                g.pose().popMatrix();
            }
        }

        // ---------- 10B - 99B: all planets crash into each other ----------

        private static void planets(GuiGraphics g, float t, float hit, int cx, int cy, int w, int h) {
            int[] colors = {0x9E9E9E, 0xE8B96B, 0x2E7DDB, 0xC1440E, 0xD8A47F, 0xE3C98B, 0x7AD7E0, 0x3F54BA};
            float[] sizes = {0.035f, 0.055f, 0.065f, 0.045f, 0.14f, 0.12f, 0.085f, 0.08f};
            g.fill(-40, -40, w + 40, h + 40, argb((int) (210 * Math.min(1, t * 2)), 0x02020C));
            java.util.Random rnd = new java.util.Random(99);
            for (int i = 0; i < 200; i++) {
                int x = rnd.nextInt(w), y = rnd.nextInt(h);
                g.fill(x, y, x + 1, y + 1, 0xCCFFFFFF);
            }
            if (t < hit) {
                float p = (float) Math.pow(t / hit, 2.5);
                for (int i = 0; i < colors.length; i++) {
                    double a = i * Math.PI * 2 / colors.length + t * 0.8 + p * 4;
                    float dist = (1 - p) * h * 0.65f;
                    float x = cx + (float) Math.cos(a) * dist * 1.4f;
                    float y = cy + (float) Math.sin(a) * dist * 0.75f;
                    float r = h * sizes[i];
                    circle(g, x, y, r, 0xFF000000 | colors[i]);
                    circle(g, x - r * 0.3f, y - r * 0.3f, r * 0.35f, 0x55FFFFFF);
                }
            } else {
                for (int i = 0; i < 9; i++) {
                    float s = t - hit - 0.2f - i * 0.25f;
                    if (s > 0) explosion(g, s, w * rnd.nextFloat(), h * rnd.nextFloat(), h * 0.55f, 70 + i, false);
                }
                explosion(g, t - hit, cx, cy, w * 0.85f, 350, true);
                float s = t - hit;
                for (int i = 0; i < 40; i++) {
                    double a = rnd.nextFloat() * Math.PI * 2;
                    float d = s * w * (0.12f + rnd.nextFloat() * 0.3f);
                    circle(g, cx + (float) Math.cos(a) * d, cy + (float) Math.sin(a) * d,
                            h * 0.01f + rnd.nextInt(6), 0xFF000000 | colors[i % colors.length]);
                }
            }
        }

        // ---------- 100B - 999B: ninja domain (an original ninja, not an existing character) ----------

        private static void shuriken(GuiGraphics g, float x, float y, float r, float rot) {
            g.pose().pushMatrix();
            g.pose().translate(x, y);
            g.pose().rotate(rot);
            int ri = Math.max(2, (int) r);
            for (int k = 0; k < 2; k++) {
                g.pose().pushMatrix();
                g.pose().rotate(k * 0.7854f);
                g.fill(-ri, -1, ri, 1, 0xFFD5DAE3);
                g.fill(-1, -ri, 1, ri, 0xFFD5DAE3);
                g.pose().popMatrix();
            }
            g.fill(-1, -1, 1, 1, 0xFF30343C);
            g.pose().popMatrix();
        }

        private static void ninja(GuiGraphics g, float x, float y, float scale) {
            int skin = 0xFFF0C9A0, suit = 0xFF1E2A55, dark = 0xFF16204A;
            g.pose().pushMatrix();
            g.pose().translate(x, y);
            g.pose().scale(scale, scale);
            g.fill(-10, 12, -1, 34, dark);
            g.fill(1, 12, 10, 34, dark);
            g.fill(-11, 34, -1, 38, 0xFF111111);
            g.fill(1, 34, 11, 38, 0xFF111111);
            g.fill(-11, -20, 11, 12, suit);
            g.fill(-14, -17, -2, -11, suit);   // forearms crossed up to the hand seal
            g.fill(2, -17, 14, -11, suit);
            g.fill(-2, -28, 0, -16, skin);     // two raised fingers
            g.fill(1, -28, 3, -16, skin);
            circle(g, 0, -30, 10, skin);
            g.fill(-10, -34, 10, -28, 0xFF2C3E73);
            g.fill(-5, -33, 5, -29, 0xFFBFC7D5);
            g.fill(-4, -26, -2, -24, 0xFF111111);
            g.fill(2, -26, 4, -24, 0xFF111111);
            g.pose().popMatrix();
        }

        private static void domain(GuiGraphics g, float t, int w, int h, int cx, int cy) {
            float grow = Math.min(1, t / 2f);
            float R = Math.max(w, h) * 0.8f * (1 - (1 - grow) * (1 - grow) * (1 - grow));
            g.fill(-40, -40, w + 40, h + 40, argb((int) (170 * grow), 0x120022));
            circle(g, cx, cy, R * 0.9f, argb((int) (120 * grow), 0x3B0A6B));
            circle(g, cx, cy, R * 0.55f, argb((int) (150 * grow), 0x1A0030));
            for (int i = 0; i < 28; i++) {
                g.pose().pushMatrix();
                g.pose().translate((float) cx, (float) cy);
                g.pose().rotate(i * 0.2244f + t * 0.6f);
                g.fill((int) (R * 0.15f), -1, (int) (R * 0.85f), 1, argb((int) (150 * grow), i % 2 == 0 ? 0xFF2A55 : 0xB58CFF));
                g.pose().popMatrix();
            }
            int n = 10 + Opts.craziness * 4;
            for (int i = 0; i < n; i++) {
                double a = i * Math.PI * 2 / n + t * 1.4;
                float rx = h * 0.42f * grow;
                shuriken(g, cx + (float) Math.cos(a) * rx * 1.5f, cy + (float) Math.sin(a) * rx * 0.7f, h * 0.03f, t * 8 + i);
            }
            ninja(g, cx, cy + h * 0.12f, h / 120f * Math.min(1, 0.4f + grow));
            if (t > 1.5f && t < 5f) {
                var font = Minecraft.getInstance().font;
                float pulse = 1 + 0.06f * (float) Math.sin(t * 8);
                g.pose().pushMatrix();
                g.pose().translate((float) cx, h * 0.12f);
                g.pose().scale(2.5f * pulse, 2.5f * pulse);
                g.drawCenteredString(font, "SHADOW DOMAIN", 0, 0, argb(255, 0xFF4D6D));
                g.pose().popMatrix();
            }
        }

        // ---------- 1T: everything ----------

        private static void everything(GuiGraphics g, float t, int w, int h, int cx, int cy) {
            domain(g, Math.min(t, 4.9f), w, h, cx, cy);
            int n = 10 + Opts.craziness * 8;
            java.util.Random r = new java.util.Random(23);
            for (int i = 0; i < n; i++) {
                float x = w * (0.05f + 0.9f * r.nextFloat()), y = h * (0.35f + 0.6f * r.nextFloat());
                float s = t - (0.5f + 11.5f * i / n);
                if (s > -0.6f && s < 0) meteor(g, 1 + s / 0.6f, x, y, h * 0.03f, w, h);
                else if (s >= 0 && s < 1.6f) explosion(g, s, x, y, h * 0.16f, 20, false);
            }
            if (t >= 2.5f && t < 4f) {
                float p = (t - 2.5f) / 1.5f;
                float y = -h * 0.1f + p * p * (cy + h * 0.35f);
                g.fill(cx - 14, (int) y - 30, cx - 8, (int) y - 18, 0xFF2B2F36);
                g.fill(cx + 8, (int) y - 30, cx + 14, (int) y - 18, 0xFF2B2F36);
                g.fill(cx - 8, (int) y - 26, cx + 8, (int) y + 10, 0xFF4B5563);
                circle(g, cx, y + 10, 8, 0xFF4B5563);
                circle(g, cx, y - 26, 8, 0xFF4B5563);
                circle(g, cx, y - 8, 4, 0xFFFFD34D);
            }
            if (t >= 4f) {
                float s = t - 4f;
                fire(0, true, 1);
                fire(1, true, 2);
                if (s < 0.6f && !Opts.reducedMotion) g.fill(0, 0, w, h, argb((int) (230 * (1 - s / 0.6f)), 0xFFFFFF));
                float base = cy + h * 0.38f, grow = Math.min(1, s / 2f);
                int a = (int) (255 * Math.min(1, Math.max(0, (14f - t) / 2f)));
                float stemH = h * 0.5f * grow, stemW = h * 0.06f * (0.6f + 0.4f * grow);
                g.fill((int) (cx - stemW), (int) (base - stemH), (int) (cx + stemW), (int) base, argb(a, 0xC4571A));
                float cr = h * 0.2f * grow, capY = base - stemH;
                circle(g, cx - cr * 0.8f, capY + cr * 0.2f, cr * 0.6f, argb(a, 0xA8431A));
                circle(g, cx + cr * 0.8f, capY + cr * 0.2f, cr * 0.6f, argb(a, 0xA8431A));
                circle(g, cx, capY, cr, argb(a, 0xE0651F));
                circle(g, cx, capY - cr * 0.1f, cr * 0.7f, argb(a, 0xFFA02E));
                circle(g, cx, capY - cr * 0.2f, cr * 0.4f, argb(a, 0xFFE08A));
                circle(g, cx, base, h * 0.14f * grow + 4, argb(a, 0xFF8A1F));
                rings(g, s, cx, (int) base, w, 3);
                int cn = Math.min(360, 120 * (1 + Opts.craziness));
                java.util.Random cr2 = new java.util.Random(31);
                int[] cols = {0xFF4D6D, 0xFFD23F, 0x4DE1C1, 0x6FC8FF, 0xB58CFF, 0xFFFFFF};
                for (int i = 0; i < cn; i++) {
                    float x = w * cr2.nextFloat(), sp = h * (0.25f + 0.4f * cr2.nextFloat()), y0 = -h * cr2.nextFloat();
                    int y = (int) (y0 + s * sp);
                    if (y < -6 || y > h) continue;
                    int xx = (int) (x + Math.sin(s * 3 + i) * 14);
                    g.fill(xx, y, xx + 4, y + 2 + i % 3, 0xFF000000 | cols[i % cols.length]);
                }
                if (s > 0.4f) bigText(g, s - 0.4f, cx, cy - h / 4);
            }
        }
    }

    // ================= Theme: colours and saved settings =================

    static final class Theme {
        static final int[] ACCENTS = {0x8B5CF6, 0x3B82F6, 0x10B981, 0xF59E0B, 0xEF4444, 0xEC4899};
        static int accentIndex = 0;
        static float glass = 0.72f;
        static float anim = 1f;
        static boolean dark = true;
        static String platform = "TikTok";
        static String username = "";

        private Theme() {
        }

        static int accent() {
            return 0xFF000000 | ACCENTS[accentIndex];
        }

        static int panel() {
            return ((int) (glass * 255) << 24) | (dark ? 0x0E0B16 : 0xF3F0FA);
        }

        static int card() {
            return dark ? 0x22FFFFFF : 0x1A000000;
        }

        static int text() {
            return dark ? 0xFFFFFFFF : 0xFF1A1426;
        }

        static int subText() {
            return dark ? 0xFFA9A3B8 : 0xFF5B5470;
        }

        private static Path file() {
            return FabricLoader.getInstance().getConfigDir().resolve("mediaauctions-ui.properties");
        }

        static void load() {
            Path f = file();
            if (!Files.exists(f)) return;
            Properties p = new Properties();
            try (var in = Files.newInputStream(f)) {
                p.load(in);
                accentIndex = Math.max(0, Math.min(ACCENTS.length - 1, Integer.parseInt(p.getProperty("accent", "0"))));
                glass = clamp(Float.parseFloat(p.getProperty("glass", "0.72")), 0.25f, 0.95f);
                anim = clamp(Float.parseFloat(p.getProperty("anim", "1")), 0.5f, 2f);
                dark = Boolean.parseBoolean(p.getProperty("dark", "true"));
                platform = p.getProperty("platform", "TikTok");
                Opts.commentsOn = Boolean.parseBoolean(p.getProperty("comments", "true"));
                Opts.giftBannerOn = Boolean.parseBoolean(p.getProperty("giftBanner", "true"));
                Opts.giftEffectsOn = Boolean.parseBoolean(p.getProperty("giftEffects", "true"));
                Opts.payEffectsOn = Boolean.parseBoolean(p.getProperty("payEffects", "true"));
                Opts.craziness = Math.max(0, Math.min(3, Integer.parseInt(p.getProperty("craziness", "0"))));
                Opts.displayName = p.getProperty("displayName", "");
                Opts.nameInMenu = Boolean.parseBoolean(p.getProperty("nameInMenu", "true"));
                Opts.nameOnScreen = Boolean.parseBoolean(p.getProperty("nameOnScreen", "true"));
                Opts.ipOnScreen = Boolean.parseBoolean(p.getProperty("ipOnScreen", "false"));
                Opts.clockOnScreen = Boolean.parseBoolean(p.getProperty("clockOnScreen", "false"));
                Opts.clock24h = Boolean.parseBoolean(p.getProperty("clock24h", "true"));
                Opts.reducedMotion = Boolean.parseBoolean(p.getProperty("reducedMotion", "false"));
                Opts.tzIndex = Math.max(0, Math.min(TZ_IDS.length - 1, Integer.parseInt(p.getProperty("tzIndex", "0"))));
                for (int i = 1; i < Opts.tierOn.length; i++) {
                    Opts.tierOn[i] = Boolean.parseBoolean(p.getProperty("tier" + i, "true"));
                }
                username = p.getProperty("username", "");
            } catch (IOException | NumberFormatException e) {
                System.err.println("[donutpayalert] could not read UI settings: " + e);
            }
        }

        static void save() {
            Properties p = new Properties();
            p.setProperty("accent", "" + accentIndex);
            p.setProperty("glass", "" + glass);
            p.setProperty("anim", "" + anim);
            p.setProperty("dark", "" + dark);
            p.setProperty("platform", platform);
            p.setProperty("comments", "" + Opts.commentsOn);
            p.setProperty("giftBanner", "" + Opts.giftBannerOn);
            p.setProperty("giftEffects", "" + Opts.giftEffectsOn);
            p.setProperty("payEffects", "" + Opts.payEffectsOn);
            p.setProperty("craziness", "" + Opts.craziness);
            p.setProperty("displayName", Opts.displayName);
            p.setProperty("nameInMenu", "" + Opts.nameInMenu);
            p.setProperty("nameOnScreen", "" + Opts.nameOnScreen);
            p.setProperty("ipOnScreen", "" + Opts.ipOnScreen);
            p.setProperty("clockOnScreen", "" + Opts.clockOnScreen);
            p.setProperty("clock24h", "" + Opts.clock24h);
            p.setProperty("reducedMotion", "" + Opts.reducedMotion);
            p.setProperty("tzIndex", "" + Opts.tzIndex);
            for (int i = 1; i < Opts.tierOn.length; i++) p.setProperty("tier" + i, "" + Opts.tierOn[i]);
            p.setProperty("username", username);
            try (var out = Files.newOutputStream(file())) {
                p.store(out, "Media Auctions UI");
            } catch (IOException e) {
                System.err.println("[donutpayalert] could not save UI settings: " + e);
            }
        }

        private static float clamp(float v, float lo, float hi) {
            return Math.max(lo, Math.min(hi, v));
        }
    }

    // ================= Gfx: cheap drawing helpers (fill only) =================

    static final class Gfx {
        private Gfx() {
        }

        static void rounded(GuiGraphics g, int x, int y, int w, int h, int r, int color) {
            r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
            for (int i = 0; i < r; i++) {
                double dy = r - i - 0.5;
                int inset = r - (int) Math.round(Math.sqrt(r * r - dy * dy));
                g.fill(x + inset, y + i, x + w - inset, y + i + 1, color);
                g.fill(x + inset, y + h - i - 1, x + w - inset, y + h - i, color);
            }
            g.fill(x, y + r, x + w, y + h - r, color);
        }

        static void panel(GuiGraphics g, int x, int y, int w, int h, int r, int fill, int border) {
            rounded(g, x, y, w, h, r, border);
            rounded(g, x + 1, y + 1, w - 2, h - 2, Math.max(0, r - 1), fill);
        }

        static int fade(int argb, float f) {
            int a = (int) (((argb >>> 24) & 0xFF) * Math.max(0, Math.min(1, f)));
            return (a << 24) | (argb & 0xFFFFFF);
        }

        static int withAlpha(int rgb, int alpha) {
            return (Math.max(0, Math.min(255, alpha)) << 24) | (rgb & 0xFFFFFF);
        }

        static float ease(float t) {
            t = Math.max(0, Math.min(1, t));
            float u = 1 - t;
            return 1 - u * u * u;
        }
    }
}
