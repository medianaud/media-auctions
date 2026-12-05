package dev.payalert.ui;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Stage 1 main menu (single file): blurred background, glass panel, sidebar with all tabs,
 * a Dashboard with working navigation, and a fully working Settings tab.
 * Tabs for later stages say so openly instead of showing fake buttons.
 */
public class MediaMenu extends Screen {
    private static final String[] TABS = {"Dashboard", "Auctions", "Coinflip", "Wheels", "Fishing",
            "Leaderboard", "Top Donators", "Live Integration", "HUD Editor", "Settings"};
    private static final String[] STAGE = {"", "stage 2", "stage 4", "stage 4", "stage 4",
            "stage 6", "stage 6", "stage 5", "stage 3", ""};
    private static final int SIDEBAR = 128;

    private int tab = 0;
    private float underline = 0;
    private final float[] hover = new float[TABS.length];
    private final float[] cardHover = new float[TABS.length];
    private final long opened = System.currentTimeMillis();
    private int dragging = -1; // 0 = glass slider, 1 = animation slider

    // layout, recomputed every frame and reused for clicks
    private int px, py, pw, ph, cx, cy;

    public MediaMenu() {
        super(Component.literal("Media Auctions"));
        Theme.load();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt); // draws the blurred Minecraft background

        float open = Gfx.ease((System.currentTimeMillis() - opened) / (260f / Theme.anim));
        pw = Math.min(width - 24, 660);
        ph = Math.min(height - 24, 380);
        px = (width - pw) / 2;
        py = (height - ph) / 2 + (int) ((1 - open) * 14);
        cx = px + SIDEBAR + 16;
        cy = py + 16;
        float speed = Math.min(1f, 0.22f * Theme.anim);
        int accent = Theme.accent();

        Gfx.panel(g, px, py, pw, ph, 8, Gfx.fade(Theme.panel(), open), Gfx.fade(Gfx.withAlpha(accent, 90), open));

        // sidebar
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
            g.drawString(font, TABS[i], px + 18, iy + 7,
                    Gfx.fade(i == tab ? Theme.text() : Theme.subText(), open));
        }
        g.fill(px + SIDEBAR, py + 8, px + SIDEBAR + 1, py + ph - 8, Gfx.fade(Theme.card(), open));

        // content
        if (tab == 0) dashboard(g, mx, my, open, speed);
        else if (tab == 9) settings(g, open);
        else comingLater(g, open);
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

    private void dashboard(GuiGraphics g, int mx, int my, float open, float speed) {
        heading(g, "Welcome to ", "Media Auctions", "Pick a section to open it.", open);
        for (int i = 1; i < TABS.length; i++) {
            int ry = cardY(i);
            boolean over = mx >= cx && mx < px + pw - 16 && my >= ry && my < ry + 26;
            cardHover[i] += ((over ? 1f : 0f) - cardHover[i]) * speed;
            int border = Gfx.withAlpha(Theme.ACCENTS[Theme.accentIndex], (int) (40 + cardHover[i] * 150));
            Gfx.panel(g, cx, ry, px + pw - 16 - cx, 26, 5, Gfx.fade(Theme.card(), open), Gfx.fade(border, open));
            g.drawString(font, TABS[i], cx + 10, ry + 4, Gfx.fade(Theme.text(), open));
            String sub = STAGE[i].isEmpty() ? "Open" : "Planned: " + STAGE[i];
            g.drawString(font, sub, cx + 10, ry + 14, Gfx.fade(Theme.subText(), open));
            g.drawString(font, ">", px + pw - 30, ry + 9, Gfx.fade(Theme.subText(), open));
        }
    }

    private int cardY(int i) {
        return cy + 40 + (i - 1) * 29;
    }

    private void comingLater(GuiGraphics g, float open) {
        heading(g, TABS[tab] + " ", "", "Not built yet (" + STAGE[tab] + ").", open);
        g.drawString(font, "Nothing here is a working feature yet, so there are no buttons.",
                cx, cy + 50, Gfx.fade(Theme.subText(), open));
    }

    // ---- settings (all controls work and are saved) ----

    private int sliderX() {
        return cx + 150;
    }

    private void settings(GuiGraphics g, float open) {
        heading(g, "", "Settings", "Changes apply instantly and are saved automatically.", open);
        int top = cy + 44;
        int accent = Theme.accent();

        g.drawString(font, "Accent color", cx, top + 4, Gfx.fade(Theme.text(), open));
        for (int i = 0; i < Theme.ACCENTS.length; i++) {
            int sx = sliderX() + i * 24;
            if (i == Theme.accentIndex) Gfx.rounded(g, sx - 2, top - 2, 20, 20, 5, Gfx.fade(0xFFFFFFFF, open));
            Gfx.rounded(g, sx, top, 16, 16, 4, Gfx.fade(0xFF000000 | Theme.ACCENTS[i], open));
        }

        slider(g, "Glass transparency", top + 34, (Theme.glass - 0.25f) / 0.70f, open, accent);
        slider(g, "Animation speed", top + 68, (Theme.anim - 0.5f) / 1.5f, open, accent);

        g.drawString(font, "Theme", cx, top + 108, Gfx.fade(Theme.text(), open));
        Gfx.panel(g, sliderX(), top + 102, 80, 20, 5, Gfx.fade(Theme.card(), open),
                Gfx.fade(Gfx.withAlpha(Theme.ACCENTS[Theme.accentIndex], 150), open));
        g.drawCenteredString(font, Theme.dark ? "Dark" : "Light", sliderX() + 40, top + 108,
                Gfx.fade(Theme.text(), open));
    }

    private void slider(GuiGraphics g, String label, int y, float v, float open, int accent) {
        g.drawString(font, label, cx, y + 2, Gfx.fade(Theme.text(), open));
        int x = sliderX(), w = 150;
        Gfx.rounded(g, x, y + 5, w, 4, 2, Gfx.fade(Theme.card(), open));
        Gfx.rounded(g, x, y + 5, (int) (w * v), 4, 2, Gfx.fade(accent, open));
        Gfx.rounded(g, x + (int) (w * v) - 4, y + 1, 8, 12, 4, Gfx.fade(0xFFFFFFFF, open));
    }

    // ---- input ----

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x(), my = event.y();
        if (event.button() == 0) {
            for (int i = 0; i < TABS.length; i++) {
                int iy = itemY(i);
                if (mx >= px + 8 && mx < px + SIDEBAR - 4 && my >= iy && my < iy + 22) {
                    tab = i;
                    return true;
                }
            }
            if (tab == 0) {
                for (int i = 1; i < TABS.length; i++) {
                    int ry = cardY(i);
                    if (mx >= cx && mx < px + pw - 16 && my >= ry && my < ry + 26) {
                        tab = i;
                        return true;
                    }
                }
            } else if (tab == 9) {
                int top = cy + 44;
                for (int i = 0; i < Theme.ACCENTS.length; i++) {
                    int sx = sliderX() + i * 24;
                    if (mx >= sx && mx < sx + 16 && my >= top && my < top + 16) {
                        Theme.accentIndex = i;
                        Theme.save();
                        return true;
                    }
                }
                if (my >= top + 30 && my < top + 52) dragging = 0;
                else if (my >= top + 64 && my < top + 86) dragging = 1;
                if (dragging >= 0 && mx >= sliderX() - 6 && mx <= sliderX() + 156) {
                    applySlider(mx);
                    return true;
                }
                dragging = -1;
                if (mx >= sliderX() && mx < sliderX() + 80 && my >= top + 102 && my < top + 122) {
                    Theme.dark = !Theme.dark;
                    Theme.save();
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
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

    // ================= Theme: colours and saved UI settings =================

    /** Saved to config/mediaauctions-ui.properties. */
    static final class Theme {
        static final int[] ACCENTS = {0x8B5CF6, 0x3B82F6, 0x10B981, 0xF59E0B, 0xEF4444, 0xEC4899};

        static int accentIndex = 0;
        static float glass = 0.72f;   // panel opacity, 0.25 - 0.95
        static float anim = 1f;       // animation speed, 0.5 - 2
        static boolean dark = true;

        private Theme() {
        }

        static int accent() {
            return 0xFF000000 | ACCENTS[accentIndex];
        }

        static int panel() {
            int rgb = dark ? 0x0E0B16 : 0xF3F0FA;
            return ((int) (glass * 255) << 24) | rgb;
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

    // ================= Gfx: cheap drawing helpers (only uses fill) =================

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

        /** Rounded panel with a 1px border. */
        static void panel(GuiGraphics g, int x, int y, int w, int h, int r, int fill, int border) {
            rounded(g, x, y, w, h, r, border);
            rounded(g, x + 1, y + 1, w - 2, h - 2, Math.max(0, r - 1), fill);
        }

        /** Multiplies the alpha of an ARGB colour. */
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
