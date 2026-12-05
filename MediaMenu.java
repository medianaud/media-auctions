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

/**
 * Media Auctions menu (single file). Tabs: Dashboard, Auctions, Coinflip, Wheels, Fishing,
 * Leaderboard, Top Donators, Live Integration, Settings are real. HUD Editor is still planned.
 *
 * Hooks for PayAlert.java:
 *   MediaMenu.onStartAuction = request -> { ...start your auction... };
 *   MediaMenu.addDonation(playerName, amount);   // on every real payment
 *   MediaMenu.fishingPay(playerName);            // on every real payment
 */
public class MediaMenu extends Screen {
    // ---------- hooks ----------
    public record AuctionRequest(ItemStack item, double minBid, long durationMs) {
    }

    public static Consumer<AuctionRequest> onStartAuction;

    private static final Map<String, Double> DONORS = new LinkedHashMap<>();

    public static synchronized void addDonation(String name, double amount) {
        DONORS.merge(name, amount, Double::sum);
    }

    // fishing state is static so a payment can stop the arrow at any time
    private static final long FISH_PERIOD = 2600;
    private static long fishFreezeUntil = 0;
    private static double fishFrozen = 0;
    private static String fishWho = "";
    private static boolean fishWin, fishTest;

    private static double fishAngle() {
        long now = System.currentTimeMillis();
        if (now < fishFreezeUntil) return fishFrozen;
        return (now % FISH_PERIOD) / (double) FISH_PERIOD * Math.PI * 2;
    }

    public static void fishingPay(String who) {
        // Real payments do not activate chance games.
    }

    private static void fishingPay(String who, boolean test) {
        fishFrozen = fishAngle();
        double a = fishFrozen > Math.PI ? fishFrozen - Math.PI * 2 : fishFrozen;
        fishWin = Math.abs(a) < 0.35;
        fishWho = who;
        fishTest = test;
        fishFreezeUntil = System.currentTimeMillis() + 3500;
    }

    // free, non-redeemable entertainment points (memory only)
    private static int points = 1000;
    private static final int BET = 100;

    // ---------- layout / state ----------
    private static final String[] TABS = {"Dashboard", "Auctions", "Coinflip", "Wheels", "Fishing",
            "Leaderboard", "Top Donators", "Live Integration", "Settings"};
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
    private EditBox search, minBox, minutesBox, secondsBox, userBox;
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
    private boolean blockMode = false;
    private int wheelPick = 0; // 1 = X, 2 = V
    private long wheelStart = 0;
    private double wheelFinal = 0;
    private boolean wheelGreen, wheelDone = true;
    private String wheelMsg = "";

    // leaderboard / live
    private boolean preview = false;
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
        setFocused(null);
    }

    // ================= render =================

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt); // blurred Minecraft background
        hits.clear();
        for (EditBox b : new EditBox[]{search, minBox, minutesBox, secondsBox, userBox}) {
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
            case 4 -> fishing(g, mx, my, open);
            case 5 -> leaderboard(g, mx, my, open, "Leaderboard");
            case 6 -> leaderboard(g, mx, my, open, "Top Donators");
            case 7 -> live(g, mx, my, pt, open);
            default -> settings(g, open);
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
                "Pick X or V and spin", "Stop the arrow on the green point", "Podium of the top donors",
                "Everyone who paid you", "Choose Twitch, TikTok or YouTube", "Colors, speed, theme"};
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
            center(g, "Then you can set the minimum bid and the duration.", cy + 145, Theme.subText(), open);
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
        button(g, cx, cy + 40, 90, 20, "Money (demo)", !blockMode, open, mx, my, () -> {if (!spinning) blockMode = false;});
        button(g, cx + 94, cy + 40, 90, 20, "Blocks (demo)", blockMode, open, mx, my, () -> {if (!spinning) blockMode = true;});
        button(g, ccx - 56, cy + 200, 36, 22, "X", wheelPick == 1, open, mx, my, () -> {if (!spinning) wheelPick = 1;});
        button(g, ccx + 20, cy + 200, 36, 22, "V", wheelPick == 2, open, mx, my, () -> {if (!spinning) wheelPick = 2;});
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

    // ================= fishing =================

    private void fishing(GuiGraphics g, int mx, int my, float open) {
        heading(g, "", "Fishing", "The arrow spins. When someone pays you, it stops.", open);
        int ccx = (cx + cr) / 2, cyy = cy + 122, r = 62;
        for (int i = 0; i < 72; i++) {
            double a = i * Math.PI * 2 / 72;
            double n = a > Math.PI ? a - Math.PI * 2 : a;
            boolean target = Math.abs(n) < 0.35;
            int px2 = ccx + (int) (Math.sin(a) * r), py2 = cyy - (int) (Math.cos(a) * r);
            int s = target ? 5 : 3;
            g.fill(px2 - s / 2, py2 - s / 2, px2 + s - s / 2, py2 + s - s / 2,
                    Gfx.fade(target ? 0xFF2FD65F : Gfx.withAlpha(0xFFFFFF, 140), open));
        }
        double a = fishAngle();
        for (int i = 1; i <= 15; i++) {
            int ax = ccx + (int) (Math.sin(a) * (r - 6) * i / 15.0), ay = cyy - (int) (Math.cos(a) * (r - 6) * i / 15.0);
            g.fill(ax - 1, ay - 1, ax + 1, ay + 1, Gfx.fade(Theme.accent(), open));
        }
        int tx = ccx + (int) (Math.sin(a) * (r - 6)), ty = cyy - (int) (Math.cos(a) * (r - 6));
        g.fill(tx - 3, ty - 3, tx + 3, ty + 3, Gfx.fade(0xFFFFFFFF, open));
        g.fill(ccx - 3, cyy - 3, ccx + 3, cyy + 3, Gfx.fade(0xFFFFFFFF, open));
        center(g, "Green point = the winning spot", cy + 194, Theme.subText(), open);
        if (System.currentTimeMillis() < fishFreezeUntil) {
            String who = (fishTest ? "[TEST] " : "") + fishWho;
            center(g, fishWin ? who + " stopped on the green point and wins 2X!" : who + " missed the green point.",
                    cy + 212, fishWin ? 0xFF2FD65F : 0xFFFF6B6B, open);
        }
        button(g, ccx - 80, cy + 236, 160, 22, "Stop arrow (free test)", false, open, mx, my,
                () -> fishingPay("TestPlayer", true));
        center(g, "Free practice only; no server payouts.", cb - 8, Theme.subText(), open);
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
            synchronized (MediaMenu.class) {
                rows.addAll(DONORS.entrySet());
            }
            rows.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        }
        if (rows.isEmpty()) {
            center(g, "No donations yet. They appear here when someone pays you.", cy + 120, Theme.subText(), open);
            return;
        }
        int ccx = (cx + cr) / 2, base = cy + 232;
        int[] heights = {92, 64, 40};
        int[] xs = {ccx - 36, ccx - 36 - 76, ccx - 36 + 76}; // gold middle, silver left, bronze right
        int[] colors = {0xFFE8B923, 0xFFC0C6CF, 0xFFCD7F32};
        for (int i = 0; i < 3 && i < rows.size(); i++) {
            var e = rows.get(i);
            int top = base - heights[i];
            g.fill(xs[i], top, xs[i] + 72, base, Gfx.fade(colors[i], open));
            g.fill(xs[i], top, xs[i] + 72, top + 3, Gfx.fade(0xFFFFFFFF, open));
            g.drawCenteredString(font, "" + (i + 1), xs[i] + 36, top + 10, Gfx.fade(0xFF3A2A00, open));
            g.drawCenteredString(font, money(e.getValue()), xs[i] + 36, top - 26, Gfx.fade(colors[i], open));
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
        button(g, cx, cy + 180, 150, 20, "Comments: " + (Theme.comments ? "ON" : "OFF"), Theme.comments, open, mx, my, () -> {Theme.comments = !Theme.comments; Theme.save();});
        button(g, cx, cy + 204, 150, 20, "Gifts on screen: " + (Theme.gifts ? "ON" : "OFF"), Theme.gifts, open, mx, my, () -> {Theme.gifts = !Theme.gifts; Theme.save();});
        button(g, cx, cy + 228, 150, 20, "Gift effects: " + (Theme.effects ? "ON" : "OFF"), Theme.effects, open, mx, my, () -> {Theme.effects = !Theme.effects; Theme.save();});
        g.drawString(font, "Settings saved locally; no live connector installed.", cx, cy + 254, Gfx.fade(Theme.subText(), open));
    }

    // ================= settings =================

    private boolean effectPage = false;
    private long effectStart;
    private int effectTier;
    private static final String[] EFFECT_NAMES = {"10M - Notification", "100M - Five bombs", "500M - Earth meteors", "1B - Black hole", "10B - Planet collision", "100B - Anime aura", "1T - Ultimate"};
    private void effectSettings(GuiGraphics g, float open) {
        heading(g, "Donation ", "Effects", "Local visual previews - no real transactions.", open);
        button(g, cr-55, cy, 55, 18, "Back", false, open, -1, -1, () -> {effectPage=false; effectStart=0;});
        for(int i=0;i<7;i++) {
            final int n=i; int y=cy+35+i*24;
            button(g,cx,y,155,20,EFFECT_NAMES[i],false,open,-1,-1,()->{effectTier=n;effectStart=System.currentTimeMillis();});
            button(g,cx+160,y,48,20,Theme.tiers[i]?"ON":"OFF",Theme.tiers[i],open,-1,-1,()->{Theme.tiers[n]=!Theme.tiers[n];Theme.save();});
        }
        button(g,cx,cy+208,110,20,"Intensity: "+Theme.intensity+"%",true,open,-1,-1,()->{Theme.intensity=(Theme.intensity+25)%125;Theme.save();});
        button(g,cx+115,cy+208,65,20,"Stop",false,open,-1,-1,()->effectStart=0);
        if(effectStart!=0 && System.currentTimeMillis()-effectStart<5000) drawEffect(g, effectTier, (System.currentTimeMillis()-effectStart)/5000.0);
    }
    private void drawEffect(GuiGraphics g,int tier,double t) {
        if(!Theme.tiers[tier])return;
        int x=cr-55,y=cy+125;
        if(tier==0){g.drawCenteredString(font,"TestPlayer +10M",cr-65,cy+28,0xFFFFFFFF);return;}
        int count=(tier==1?5:12+tier*5)*Theme.intensity/100;
        for(int i=0;i<count;i++){
            double a=i*2.39996+t*6; double r=8+45*t;
            int xx=x+(int)(Math.cos(a)*r), yy=y+(int)(Math.sin(a)*r);
            Gfx.rounded(g,xx,yy,5,5,2, i%2==0?0xFFFFAA33:0xFFAA66FF);
        }
        if(tier>=2)Gfx.rounded(g,x-18,y-18,36,36,18,tier==3?0xFF080510:0xFF3377CC);
        g.drawCenteredString(font,"TEST",x,y+60,0xFFFFFFFF);
    }
    private int sliderX() {
        return cx + 150;
    }

    private void settings(GuiGraphics g, float open) {
        if (effectPage) { effectSettings(g, open); return; }
        heading(g, "", "Settings", "Changes apply instantly and are saved automatically.", open);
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
        button(g, cx, top + 132, 150, 22, "Donation effects", true, open, -1, -1, () -> effectPage = true);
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
            if (tab == 8 && !effectPage) {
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

    // ================= Theme: colours and saved settings =================

    static final class Theme {
        static final int[] ACCENTS = {0x8B5CF6, 0x3B82F6, 0x10B981, 0xF59E0B, 0xEF4444, 0xEC4899};
        static int accentIndex = 0;
        static float glass = 0.72f;
        static float anim = 1f;
        static boolean dark = true;
        static boolean comments=true, gifts=true, effects=true;
        static int intensity=75;
        static boolean[] tiers={true,true,true,true,true,true,true};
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
                comments=Boolean.parseBoolean(p.getProperty("comments","true"));
                gifts=Boolean.parseBoolean(p.getProperty("gifts","true"));
                effects=Boolean.parseBoolean(p.getProperty("effects","true"));
                intensity=Math.max(0,Math.min(100,Integer.parseInt(p.getProperty("intensity","75"))));
                for(int i=0;i<7;i++)tiers[i]=Boolean.parseBoolean(p.getProperty("tier"+i,"true"));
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
            p.setProperty("username", username);
            p.setProperty("comments", ""+comments);p.setProperty("gifts", ""+gifts);p.setProperty("effects", ""+effects);p.setProperty("intensity", ""+intensity);
            for(int i=0;i<7;i++)p.setProperty("tier"+i,""+tiers[i]);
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
