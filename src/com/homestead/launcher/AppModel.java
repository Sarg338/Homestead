/*
 * Homestead - a replacement home screen for Fire TV.
 * Copyright (C) 2026 Homestead contributors
 *
 * This program is free software: you can redistribute it and/or modify it under the terms
 * of the GNU General Public License as published by the Free Software Foundation, either
 * version 3 of the License, or (at your option) any later version. It is distributed in
 * the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied
 * warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
 * Public License for more details. You should have received a copy of the GNU General
 * Public License along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package com.homestead.launcher;

import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.util.DisplayMetrics;
import android.util.Log;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The launcher's data, owned once per process so the overlay's and the activity's grids
 * share one set of artwork. Artwork is held as Bitmaps, which are safe to share across
 * ImageViews; Drawables are not (they carry per-instance state such as bounds).
 *
 * Everything here runs on the main thread.
 */
public final class AppModel {

    private static final String TAG = "Homestead";

    public static final int TYPE_APP = 0;
    public static final int TYPE_INPUT = 1;
    public static final int TYPE_AMAZON_HOME = 2;
    public static final int TYPE_SETTINGS = 3;
    public static final int TYPE_HEALTH = 4;
    /** Fire TV Live TV (antenna/cable tuner), started through Amazon's public TuneService. */
    public static final int TYPE_LIVETV = 5;
    /** Offers to switch off again what a system update switched back on. */
    public static final int TYPE_RESTORE = 6;
    /**
     * One of Amazon's settings screens, in the optional shortcuts row. cls holds its action,
     * scId its id in FireTvSettingsPanel.SCREENS (null for the top bar's own pills).
     */
    public static final int TYPE_SHORTCUT = 7;

    static final String LIVETV_PKG = "com.amazon.tv.livetv";
    static final String LIVETV_SVC = "com.amazon.tv.livetv.TuneService";
    /** Item.key() of the Live TV tile; also how it is stored when hidden. */
    static final String LIVETV_KEY = "sys:livetv";
    static final String RESTORE_KEY = "sys:restore";
    /** Shortcut actions that are not an Amazon settings screen: the top bar's own two pills. */
    static final String SC_MORE = "homestead:more";
    static final String SC_SETTINGS = "homestead:settings";
    static final String AMAZON_LAUNCHER = "com.amazon.tv.launcher";
    /** Apple AirPlay & HomeKit. Fire OS only lets its own Settings open it, so we fall back. */
    static final String AIRPLAY_PKG = "com.apple.airplay.amazon.airplay";
    /** Tiles Fire OS only lets its own Settings/home open; we fall back to pointing the way. */
    static final String PROFILE_PICKER_PKG = "com.amazon.ftv.profilepicker";
    static final String AMAZON_KIDS_PKG = "com.amazon.tahoe";
    static final String WSIW_PKG = "com.amazon.vizzini.ftvcds";

    /** The Appstore, and the store's own home screen (its launcher entry is not the store). */
    static final String APPSTORE_PKG = "com.amazon.venezia";
    static final String APPSTORE_HOME = "com.amazon.venezia.ade.ADEHomeActivity";
    /** Prime Video on Fire TV. */
    static final String PRIME_VIDEO_PKG = "com.amazon.firebat";
    /**
     * Amazon's "FireTV Player", installed alongside Prime Video. It declares a launcher entry
     * but opens no screen of its own, so its tile did nothing.
     */
    static final String FIRETV_PLAYER_PKG = "com.amazon.avod";
    static final String AMAZON_SETTINGS = "com.amazon.tv.settings.v2";
    static final String AMAZON_HOME_CLS = "com.amazon.tv.launcher.ui.HomeActivity_vNext";

    /** Grid metrics: 32dp margins, 16dp gaps, 6 columns. */
    public static int columns(Context c) { return Prefs.columns(c); }

    /** Cell size depends on the column count, so a change must invalidate it. */
    public static void invalidateMetrics() { cellW = 0; cellH = 0; }
    private static final int MARGIN_DP = 32;
    private static final int GAP_DP = 16;
    private static final int ICON_PX = 96;
    private static final int CORNER_DP = 8;

    public static class Item {
        public int type;
        public String pkg;
        public String cls;
        public String inputId;
        public String scId;
        public String label;
        /**
         * Declares LEANBACK_LAUNCHER or has banner art. Many Fire OS apps declare only
         * LAUNCHER plus android:banner, and still belong on the banner grid.
         */
        public boolean tvApp;
        public Bitmap banner;
        public Bitmap icon;
        public long lastUsed;
        /** Inputs and Live TV: line icon (res/drawable), tinted in code; 0 if none. */
        public int glyph;
        /** Inputs: the TV's own name, which the order goes by; label may be a name given in the tile menu. */
        public String tvLabel;
        /** Inputs: the TV reports a device on this input. */
        public boolean connected;
        /** The banner's dominant colour, for the dock design's glow; 0 without a banner. */
        public int accent;

        /** Stable across a re-sort; the handoff carries this, never an index. */
        public String key() {
            if (type == TYPE_INPUT) return "in:" + inputId;
            if (type == TYPE_LIVETV) return LIVETV_KEY;
            if (type == TYPE_RESTORE) return RESTORE_KEY;
            if (type == TYPE_SHORTCUT) return "sc:" + cls;
            if (type == TYPE_AMAZON_HOME) return "amz";
            if (type == TYPE_SETTINGS) return "sys:settings";
            if (type == TYPE_HEALTH) return "sys:health";
            return "app:" + pkg;
        }
    }

    private static final List<Item> ITEMS = new ArrayList<Item>();
    private static boolean loaded = false;
    private static String lastSignature = "";
    private static int cellW = 0, cellH = 0;

    private AppModel() { }

    /** Everything, including tiles the user has hidden. Settings needs this. */
    public static List<Item> allItems() { return ITEMS; }

    /** Whether the model has the Live TV tile, hidden or not. */
    public static boolean hasLiveTv() {
        for (int i = 0; i < ITEMS.size(); i++) {
            if (ITEMS.get(i).type == TYPE_LIVETV) return true;
        }
        return false;
    }

    /** What the grid should draw: everything except tiles the user hid. */
    public static List<Item> visibleItems(Context c) {
        java.util.Set<String> hidden = Prefs.hidden(c);
        List<Item> out = new ArrayList<Item>(ITEMS.size());
        for (int i = 0; i < ITEMS.size(); i++) {
            Item it = ITEMS.get(i);
            // Settings and TV Health are never hidden; they are the way to unhide. Nor is the
            // restore tile, which only exists while there is something to put back, and only
            // until its time on screen is up.
            if (it.type == TYPE_RESTORE) {
                if (restorePopupLive()) out.add(it);
                continue;
            }
            if (it.type == TYPE_SETTINGS || it.type == TYPE_HEALTH) {
                out.add(it);
                continue;
            }
            if (!hidden.contains(it.key())) out.add(it);
        }
        return out;
    }

    public static void ensureLoaded(Context c) {
        if (!loaded) reload(c);
    }

    /** Banner tile size in px, derived from the real panel width. */
    public static int cellW(Context c) { metrics(c); return cellW; }
    public static int cellH(Context c) { metrics(c); return cellH; }

    private static void metrics(Context c) {
        if (cellW > 0) return;
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int margin = dp(c, MARGIN_DP);
        int gap = dp(c, GAP_DP);
        int cols = Prefs.columns(c);
        cellW = (dm.widthPixels - 2 * margin - (cols - 1) * gap) / cols;
        if (cellW <= 0) cellW = dp(c, 136);
        cellH = cellW * 9 / 16;
    }

    static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    // ------------------------------------------------------------------ loading

    public static void reload(Context c) {
        long t0 = android.os.SystemClock.uptimeMillis();
        // Taken before loading: anything that appears during a slow load (HDMI inputs at
        // boot) then differs at the next check instead of matching it.
        String sig = signature(c);
        metrics(c);
        ITEMS.clear();

        List<String> rev = reverted(c);
        notePopup(rev.isEmpty() ? null : rev.toString());
        if (!rev.isEmpty()) {
            Item restore = new Item();
            restore.type = TYPE_RESTORE;
            restore.label = c.getString(R.string.home_restore);
            ITEMS.add(restore);
        }

        loadInputs(c);

        // Fire OS icons are looked up by name, so a TV without one keeps the usual icon.
        boolean fire = Prefs.fireOsIcons(c);
        Drawable d;

        // With Amazon's launcher switched off the tile would start nothing.
        if (amazonLauncherOn(c)) {
            Item amazon = new Item();
            amazon.type = TYPE_AMAZON_HOME;
            amazon.label = c.getString(R.string.home_amazon);
            d = fire ? fireOsIcon(c, AMAZON_LAUNCHER, "ic_home") : null;
            amazon.icon = toBitmap(c, d != null ? d : appIcon(c, AMAZON_LAUNCHER), ICON_PX, ICON_PX, false);
            ITEMS.add(amazon);
        }

        Item settings = new Item();
        settings.type = TYPE_SETTINGS;
        settings.label = c.getString(R.string.set_title);
        d = fire ? fireOsIcon(c, AMAZON_LAUNCHER, "ic_settings_default_60dp") : null;
        settings.icon = toBitmap(c, d != null ? d : drawable(c, android.R.drawable.ic_menu_manage), ICON_PX, ICON_PX, false);
        ITEMS.add(settings);

        Item health = new Item();
        health.type = TYPE_HEALTH;
        health.label = c.getString(R.string.set_health);
        d = fire ? fireOsIcon(c, AMAZON_SETTINGS, "icon_device_margo") : null;
        health.icon = toBitmap(c, d != null ? d : drawable(c, android.R.drawable.ic_menu_info_details), ICON_PX, ICON_PX, false);
        ITEMS.add(health);
        d = null;
        // Wide tiles for the non-TV apps: asked for, or needed for the one row they then share
        // with the TV apps' banners.
        boolean wide = Prefs.nonTvWide(c) || Prefs.appsOneRow(c);

        loadShortcuts(c);

        PackageManager pm = c.getPackageManager();
        Set<String> seen = new HashSet<String>();
        String self = c.getPackageName();
        // FireTV Player only stays off while Prime Video itself has a tile; a TV without the
        // Prime Video app keeps it, in case it is the Prime Video app there.
        boolean hidePlayer = launchable(pm, PRIME_VIDEO_PKG);

        // LEANBACK first so a package that declares both is classified as a TV app.
        String[] cats = { Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER };
        for (int ci = 0; ci < cats.length; ci++) {
            Intent probe = new Intent(Intent.ACTION_MAIN);
            probe.addCategory(cats[ci]);
            List<ResolveInfo> ris = pm.queryIntentActivities(probe, 0);
            if (ris == null) continue;
            for (int k = 0; k < ris.size(); k++) {
                ResolveInfo ri = ris.get(k);
                ActivityInfo ai = ri.activityInfo;
                if (ai == null) continue;
                if (self.equals(ai.packageName)) continue;
                // Amazon's launcher is reached through the "Amazon Home" tile, which also
                // stands the redirect down; listing it directly would just bounce back.
                if (AMAZON_LAUNCHER.equals(ai.packageName)) continue;
                if (hidePlayer && FIRETV_PLAYER_PKG.equals(ai.packageName)) continue;
                if (!seen.add(ai.packageName)) continue;

                Item a = new Item();
                a.type = TYPE_APP;
                a.pkg = ai.packageName;
                a.cls = ai.name;
                CharSequence lb = ri.loadLabel(pm);
                a.label = (lb == null) ? ai.packageName : lb.toString();

                Drawable raw = null;
                try { raw = ai.loadBanner(pm); } catch (Throwable t) { raw = null; }
                a.banner = toBitmap(c, raw, cellW, cellH, true);
                raw = null;
                a.tvApp = (ci == 0) || a.banner != null;
                if (a.banner != null) a.accent = dominantColor(a.banner);
                // Icons are only shown when there is no banner, so only decode them then.
                if (a.banner == null) {
                    Drawable ic = null;
                    // A wide tile draws the icon at tile height: take the sharpest density the app ships.
                    if (wide) {
                        try {
                            ic = pm.getResourcesForApplication(ri.activityInfo.applicationInfo)
                                    .getDrawableForDensity(ri.getIconResource(), DisplayMetrics.DENSITY_XXXHIGH);
                        } catch (Throwable t) { ic = null; }
                    }
                    if (ic == null) {
                        try { ic = ri.loadIcon(pm); } catch (Throwable t) { ic = null; }
                    }
                    if (wide) {
                        a.banner = iconTile(c, ic, cellW, cellH);
                        if (a.banner != null) a.accent = dominantColor(a.banner);
                    } else {
                        a.icon = toBitmap(c, ic, ICON_PX, ICON_PX, false);
                    }
                    ic = null;
                }
                ITEMS.add(a);
            }
        }
        // Let the per-package Resources opened by loadBanner/loadIcon be reclaimed.
        System.gc();
        lastSignature = sig;
        loaded = true;
        resort(c);
        Log.i(TAG, "model loaded: " + ITEMS.size() + " items in "
                + (android.os.SystemClock.uptimeMillis() - t0) + "ms");
    }

    /**
     * Whether changes to these packages could alter the grid: one of them is on it, one is
     * something this app switched off (the restore tile), or the launchable apps or HDMI
     * inputs differ from the last load. Decodes no artwork.
     */
    public static boolean affectsGrid(Context c, Set<String> changed) {
        if (!loaded) return true;
        for (int i = 0; i < ITEMS.size(); i++) {
            String p = ITEMS.get(i).pkg;
            if (p != null && changed.contains(p)) return true;
        }
        // Most of what Debloat switches off is not on the grid, but switching it back on
        // (or off again) brings the restore tile up or takes it away.
        if (Prefs.restoreWatch(c)) {
            Set<String> ours = Prefs.disabledByUs(c);
            for (String p : changed) {
                if (ours.contains(p)) return true;
            }
        }
        return !signature(c).equals(lastSignature);
    }

    /**
     * Packages this app switched off that are on again, as after a system update. Empty
     * unless the user asked to be told (Settings > System).
     */
    static List<String> reverted(Context c) {
        List<String> out = new ArrayList<String>();
        if (!Prefs.restoreWatch(c)) return out;
        for (String pkg : Prefs.disabledByUs(c)) {
            if (Debloat.stateOf(c, pkg) != Debloat.ENABLED) continue;
            // Boot maintenance is about to switch these off again by itself.
            if (autoFixPending && !Debloat.isRisky(pkg)) continue;
            // Not offered where switching it off is blocked (Amazon's launcher on Fire OS 7).
            if (Debloat.isRisky(pkg) && Debloat.isProtected(c, pkg)) continue;
            out.add(pkg);
        }
        Collections.sort(out);
        return out;
    }

    /** True from boot until the unattended re-disable pass has run (HomeRedirectService). */
    private static volatile boolean autoFixPending = false;

    static void setAutoFixPending(boolean pending) { autoFixPending = pending; }

    /** How long the restore tile stays up once it is on screen, before it slides out. */
    static final long RESTORE_SHOW_MS = 10000L;

    /**
     * The reverted set the restore tile is about, and the uptime its time on screen ends (0
     * until a grid first shows it). One clock for both grids, so the overlay and the
     * activity slide it out together. Kept in memory: the tile comes back for a new set, or
     * after a restart.
     */
    private static String popupSet;
    private static long popupUntil;

    private static void notePopup(String set) {
        if (set != null && set.equals(popupSet)) return;
        popupSet = set;
        popupUntil = 0;
    }

    /** The restore tile is owed time on screen: something to put back, and not yet timed out. */
    static boolean restorePopupLive() {
        return popupSet != null
                && (popupUntil == 0 || android.os.SystemClock.uptimeMillis() < popupUntil);
    }

    /** The tile has been on screen somewhere, so its time is counting down. */
    static boolean restoreClockRunning() { return popupUntil != 0; }

    /** Start the shared clock the first time a grid shows the tile. @return ms left. */
    static long startRestorePopup() {
        long now = android.os.SystemClock.uptimeMillis();
        if (popupUntil == 0) popupUntil = now + RESTORE_SHOW_MS;
        return popupUntil - now;
    }

    /** The Fire TV settings shortcuts the user chose, when the row is switched on. */
    private static void loadShortcuts(Context c) {
        if (Prefs.shortcutsPlace(c) == Prefs.SHORTCUTS_OFF) return;
        java.util.Set<String> want = Prefs.shortcuts(c);
        List<String[]> screens = FireTvSettingsPanel.available(c, null);
        for (int i = 0; i < screens.size(); i++) {
            String[] s = screens.get(i);
            if (!want.contains(s[FireTvSettingsPanel.ID])) continue;
            Item it = new Item();
            it.type = TYPE_SHORTCUT;
            it.cls = s[FireTvSettingsPanel.ACTION];
            it.scId = s[FireTvSettingsPanel.ID];
            it.label = FireTvSettingsPanel.homeLabel(c, it.scId, false);
            it.icon = ShortcutIcons.render(s[FireTvSettingsPanel.ID], ICON_PX);
            ITEMS.add(it);
        }
    }

    /** Whether the restore tile is in the model. */
    public static boolean hasRestore() {
        for (int i = 0; i < ITEMS.size(); i++) {
            if (ITEMS.get(i).type == TYPE_RESTORE) return true;
        }
        return false;
    }

    /** Whether the package has an enabled launcher entry, the way the grid finds apps. */
    private static boolean launchable(PackageManager pm, String pkg) {
        String[] cats = { Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER };
        for (int ci = 0; ci < cats.length; ci++) {
            try {
                Intent probe = new Intent(Intent.ACTION_MAIN);
                probe.addCategory(cats[ci]);
                probe.setPackage(pkg);
                List<ResolveInfo> ris = pm.queryIntentActivities(probe, 0);
                if (ris != null && !ris.isEmpty()) return true;
            } catch (Throwable t) { }
        }
        return false;
    }

    /** False only when Amazon's launcher is present and switched off; unknown counts as on. */
    static boolean amazonLauncherOn(Context c) {
        return Debloat.stateOf(c, AMAZON_LAUNCHER) != Debloat.DISABLED;
    }

    /** Launchable activities and HDMI inputs, as a string to compare between loads. */
    private static String signature(Context c) {
        List<String> parts = new ArrayList<String>();
        try {
            PackageManager pm = c.getPackageManager();
            String[] cats = { Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER };
            for (int ci = 0; ci < cats.length; ci++) {
                Intent probe = new Intent(Intent.ACTION_MAIN);
                probe.addCategory(cats[ci]);
                List<ResolveInfo> ris = pm.queryIntentActivities(probe, 0);
                if (ris == null) continue;
                for (int k = 0; k < ris.size(); k++) {
                    ActivityInfo ai = ris.get(k).activityInfo;
                    if (ai != null) parts.add(ci + ":" + ai.packageName + "/" + ai.name);
                }
            }
        } catch (Throwable t) {
            parts.add("apps failed");
        }
        try {
            TvInputManager tim = (TvInputManager) c.getSystemService(Context.TV_INPUT_SERVICE);
            List<TvInputInfo> list = (tim == null) ? null : tim.getTvInputList();
            if (list != null) {
                for (int i = 0; i < list.size(); i++) {
                    TvInputInfo info = list.get(i);
                    if (info == null || !info.isPassthroughInput()) continue;
                    CharSequence lb = null;
                    try { lb = info.loadLabel(c); } catch (Throwable t) { }
                    parts.add("in:" + info.getId() + "=" + lb + "/" + inputConnected(tim, info.getId()));
                }
            }
        } catch (Throwable t) {
            parts.add("inputs failed");
        }
        if (liveTvAvailable(c)) parts.add("livetv");
        if (amazonLauncherOn(c)) parts.add("amazonhome");
        parts.add("reverted:" + reverted(c));
        Collections.sort(parts);
        return parts.toString();
    }

    /**
     * True when this device has a built-in tuner and Amazon's Live TV TuneService, the same
     * service the remote's TV button starts. It is exported without a permission, so any
     * app can start it; it resumes the last watched channel.
     */
    static boolean liveTvAvailable(Context c) {
        try {
            Intent probe = new Intent();
            probe.setComponent(new ComponentName(LIVETV_PKG, LIVETV_SVC));
            if (c.getPackageManager().resolveService(probe, 0) == null) return false;
            TvInputManager tim = (TvInputManager) c.getSystemService(Context.TV_INPUT_SERVICE);
            List<TvInputInfo> list = (tim == null) ? null : tim.getTvInputList();
            if (list == null) return false;
            for (int i = 0; i < list.size(); i++) {
                if (isHardwareTuner(list.get(i))) return true;
            }
        } catch (Throwable t) { }
        return false;
    }

    /**
     * A tuner in the TV itself. Channel apps (Tubi, Prime Video, Fire TV Channels...) also
     * register inputs of TYPE_TUNER, so the type alone would match on any device with one
     * of them. Android gives a hardware input the id "<service>/HW<n>"; an app's input id is
     * just its service name.
     */
    static boolean isHardwareTuner(TvInputInfo info) {
        if (info == null || info.isPassthroughInput()
                || info.getType() != TvInputInfo.TYPE_TUNER) return false;
        return isHardwareInputId(info.getId());
    }

    static boolean isHardwareInputId(String id) {
        if (id == null) return false;
        int slash = id.lastIndexOf('/');
        if (slash < 0 || !id.startsWith("HW", slash + 1) || id.length() == slash + 3) return false;
        for (int i = slash + 3; i < id.length(); i++) {
            if (!Character.isDigit(id.charAt(i))) return false;
        }
        return true;
    }

    private static void loadInputs(Context c) {
        if (liveTvAvailable(c)) {
            Item tv = new Item();
            tv.type = TYPE_LIVETV;
            tv.label = c.getString(R.string.home_livetv);
            tv.glyph = R.drawable.ic_in_antenna;
            ITEMS.add(tv);
        }
        try {
            TvInputManager tim = (TvInputManager) c.getSystemService(Context.TV_INPUT_SERVICE);
            if (tim == null) return;
            List<TvInputInfo> list = tim.getTvInputList();
            if (list == null) return;
            for (int i = 0; i < list.size(); i++) {
                TvInputInfo info = list.get(i);
                if (info == null || !info.isPassthroughInput()) continue;
                Item it = new Item();
                it.type = TYPE_INPUT;
                it.inputId = info.getId();
                CharSequence lb = null;
                try { lb = info.loadLabel(c); } catch (Throwable t) { }
                it.label = (lb == null || lb.length() == 0) ? c.getString(R.string.home_input) : lb.toString();
                it.glyph = it.label.toUpperCase(Locale.US).startsWith("HDMI")
                        ? R.drawable.ic_in_hdmi : R.drawable.ic_in_composite;
                it.tvLabel = it.label;
                String custom = Prefs.inputName(c, it.key());
                if (!custom.isEmpty()) it.label = custom;
                it.connected = inputConnected(tim, it.inputId);
                ITEMS.add(it);
            }
        } catch (Throwable t) { }
    }

    /** INPUT_STATE_CONNECTED only; disconnected, or a state the TV can't tell, reads as not. */
    private static boolean inputConnected(TvInputManager tim, String id) {
        if (android.os.Build.VERSION.SDK_INT < 24) return false;
        try {
            return tim.getInputState(id) == TvInputManager.INPUT_STATE_CONNECTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Drawable drawable(Context c, int id) {
        try { return c.getResources().getDrawable(id); } catch (Throwable t) { return null; }
    }

    private static Drawable appIcon(Context c, String pkg) {
        try { return c.getPackageManager().getApplicationIcon(pkg); }
        catch (Throwable t) { return null; }
    }

    /**
     * A drawable from another app's resources on this TV, by name; null if it has none.
     * Tinted light: some are coloured by the owning app's theme, which we don't have.
     */
    private static Drawable fireOsIcon(Context c, String pkg, String name) {
        try {
            android.content.res.Resources r = c.getPackageManager().getResourcesForApplication(pkg);
            int id = r.getIdentifier(name, "drawable", pkg);
            if (id == 0) return null;
            Drawable d = r.getDrawable(id).mutate();
            d.setColorFilter(0xFFE6EEF8, android.graphics.PorterDuff.Mode.SRC_IN);
            return d;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * One colour for the dock design's glow (from PR #27): the average of a 6x6 grid of
     * samples, pushed to a minimum saturation and brightness so it reads on a dark screen.
     */
    private static int dominantColor(Bitmap bmp) {
        try {
            int w = bmp.getWidth(), h = bmp.getHeight();
            long r = 0, g = 0, b = 0;
            int n = 0;
            for (int yi = 0; yi < 6; yi++) {
                int y = Math.min(h - 1, (int) ((yi + 0.5f) * h / 6));
                for (int xi = 0; xi < 6; xi++) {
                    int p = bmp.getPixel(Math.min(w - 1, (int) ((xi + 0.5f) * w / 6)), y);
                    if ((p >>> 24) < 32) continue;
                    r += (p >> 16) & 0xFF;
                    g += (p >> 8) & 0xFF;
                    b += p & 0xFF;
                    n++;
                }
            }
            if (n == 0) return 0;
            float[] hsv = new float[3];
            android.graphics.Color.RGBToHSV((int) (r / n), (int) (g / n), (int) (b / n), hsv);
            // Colourless art (a black-and-white banner) has no hue to push: no glow, not red.
            if (hsv[1] < 0.12f) return 0;
            hsv[1] = Math.max(hsv[1], 0.55f);
            hsv[2] = Math.max(hsv[2], 0.55f);
            return android.graphics.Color.HSVToColor(hsv);
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * A banner for an app that has none, the way Fire TV's own home draws one: the icon's art
     * at full height, its outer columns stretched to the sides. An icon with a transparent
     * edge (round, or a glyph) sits whole on a neutral card instead. One that is opaque at
     * its edge but empty around its shape (a circle, Android's adaptive-icon mask) sits on a
     * tile of its edge colour, the way every icon did before 1.9.0: stretching it would copy
     * the empty corners out to the sides.
     */
    private static Bitmap iconTile(Context c, Drawable ic, int w, int h) {
        // Drawn at up to twice the tile size and in its own shape, then scaled down: squeezed
        // into an h x h square first, a wide icon (Amazon Photos ships a 1280x720 one) lost
        // most of its pixels and came out blurred once stretched to fill the tile.
        Bitmap icon = toBitmap(c, ic, 2 * w, 2 * h, false);
        if (icon == null) return null;
        try {
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(bmp);
            Path clip = new Path();
            float r = dp(c, CORNER_DP);
            clip.addRoundRect(new RectF(0, 0, w, h), r, r, Path.Direction.CW);
            cv.clipPath(clip);
            Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
            int edge = icon.getPixel(1, icon.getHeight() / 2);
            // A round or transparent icon has no edge colour; use a neutral card instead.
            if ((edge >>> 24) < 0x80) {
                cv.drawColor(0xFF2A333D);
                drawFitted(cv, icon, w, h, smooth);
                return bmp;
            }
            // Fire TV's home fills the tile with the art: drop the icon's transparent margin
            // and rounded corners, fit it to the tile height (wide art then covers the tile),
            // and stretch its outer columns to the sides so no seam shows.
            int iw = icon.getWidth(), ih = icon.getHeight();
            int[] px = new int[iw * ih];
            icon.getPixels(px, 0, iw, 0, 0, iw, ih);
            Rect art = opaqueBounds(px, iw, ih);
            // Rounded corners only reach the top and bottom rows; trimming the sides could cut
            // into a logo that runs to the edge, which the stretch would then smear.
            art.inset(0, Math.min(art.width(), art.height()) / 12);
            // The columns to be stretched have to be opaque from top to bottom, or what is left
            // of a corner's curve becomes a see-through strip beside the art. Step in past the
            // rounding, but only a little: a shape that is empty around its edge (a circle, an
            // adaptive icon's mask) would lose its sides, so it keeps a solid tile instead.
            int limit = art.width() / 8;
            int left = art.left, right = art.right;
            while (left < art.left + limit && !opaqueColumn(px, iw, left, art.top, art.bottom)) left++;
            while (right > art.right - limit && !opaqueColumn(px, iw, right - 1, art.top, art.bottom)) right--;
            if (art.height() <= 0 || right - left < art.width() / 2
                    || !opaqueColumn(px, iw, left, art.top, art.bottom)
                    || !opaqueColumn(px, iw, right - 1, art.top, art.bottom)) {
                cv.drawColor(edge | 0xFF000000);
                drawFitted(cv, icon, w, h, smooth);
                return bmp;
            }
            Bitmap core = Bitmap.createBitmap(icon, left, art.top, right - left, art.height());
            float s = (float) h / core.getHeight();
            Matrix m = new Matrix();
            m.setScale(s, s);
            m.postTranslate((w - core.getWidth() * s) / 2f, 0);
            BitmapShader sh = new BitmapShader(core, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            sh.setLocalMatrix(m);
            smooth.setShader(sh);
            cv.drawRect(0, 0, w, h, smooth);
            if (core != icon) core.recycle();
            return bmp;
        } catch (Throwable t) {
            return null;
        } finally {
            icon.recycle();
        }
    }

    /** The icon whole, as large as fits, centred. */
    private static void drawFitted(Canvas cv, Bitmap icon, int w, int h, Paint p) {
        float k = Math.min((float) h / icon.getHeight(), (float) w / icon.getWidth());
        float iw = icon.getWidth() * k, ih = icon.getHeight() * k;
        cv.drawBitmap(icon, null, new RectF((w - iw) / 2f, (h - ih) / 2f, (w + iw) / 2f, (h + ih) / 2f), p);
    }

    /** The box around the pixels that are at least half opaque; the whole bitmap if none. */
    private static Rect opaqueBounds(int[] px, int w, int h) {
        int l = w, t = h, r = -1, btm = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if ((px[y * w + x] >>> 24) < 0x80) continue;
                if (x < l) l = x;
                if (x > r) r = x;
                if (y < t) t = y;
                if (y > btm) btm = y;
            }
        }
        return r < 0 ? new Rect(0, 0, w, h) : new Rect(l, t, r + 1, btm + 1);
    }

    /** Whether column x is at least half opaque on every row from top to bottom (exclusive). */
    private static boolean opaqueColumn(int[] px, int w, int x, int top, int bottom) {
        if (x < 0 || x >= w) return false;
        for (int y = top; y < bottom; y++) if ((px[y * w + x] >>> 24) < 0x80) return false;
        return true;
    }

    /**
     * Redraw into a display-sized bitmap so full-size art is not retained. Banners are
     * rounded here, once, rather than clipped on every frame.
     */
    private static Bitmap toBitmap(Context c, Drawable src, int maxW, int maxH, boolean round) {
        if (src == null) return null;
        try {
            int w = src.getIntrinsicWidth();
            int h = src.getIntrinsicHeight();
            if (w <= 0 || h <= 0) { w = maxW; h = maxH; }
            float s = Math.min((float) maxW / (float) w, (float) maxH / (float) h);
            if (s > 1f) s = 1f;
            int tw = Math.max(1, Math.round(w * s));
            int th = Math.max(1, Math.round(h * s));
            Bitmap bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(bmp);
            if (round) {
                Path clip = new Path();
                float r = dp(c, CORNER_DP);
                clip.addRoundRect(new RectF(0, 0, tw, th), r, r, Path.Direction.CW);
                cv.clipPath(clip);
            }
            src.setBounds(0, 0, tw, th);
            src.draw(cv);
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------ ordering

    /** @return true if the visible order actually changed (i.e. views need rebuilding). */
    public static boolean resort(Context c) {
        String before = order();

        Map<String, UsageStats> stats;
        try {
            UsageStatsManager usm =
                    (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            long end = System.currentTimeMillis();
            stats = usm.queryAndAggregateUsageStats(end - 90L * 24L * 3600L * 1000L, end);
        } catch (Throwable t) {
            stats = null;
        }
        for (int i = 0; i < ITEMS.size(); i++) {
            Item a = ITEMS.get(i);
            if (a.type != TYPE_APP) continue;
            // UsageStatsManager is optional (its appop must be granted from a shell). Fold
            // what it offers into UsageTracker and read from there, so ordering works
            // without it.
            if (stats != null) {
                UsageStats us = stats.get(a.pkg);
                if (us != null) UsageTracker.seed(c, a.pkg, us.getLastTimeUsed());
            }
            a.lastUsed = UsageTracker.lastUsed(c, a.pkg);
        }

        final boolean byLastUsed = (Prefs.sort(c) == Prefs.SORT_LAST_USED);
        // Apps in one row: TV and non-TV apps sort as one list instead of TV apps first.
        final boolean oneRow = Prefs.appsOneRow(c);
        // Pinned tiles lead their row, in the order they were pinned; one list for every row.
        final java.util.Map<String, Integer> pinAt = new java.util.HashMap<String, Integer>();
        List<String> pins = Prefs.pinned(c);
        for (int i = 0; i < pins.size(); i++) pinAt.put(pins.get(i), i);

        final Collator collator = Collator.getInstance(Locale.getDefault());
        collator.setStrength(Collator.SECONDARY);

        Collections.sort(ITEMS, new Comparator<Item>() {
            public int compare(Item x, Item y) {
                // The rows first, so a pin only ever moves a tile within its own row.
                if (group(x.type) != group(y.type)) return group(x.type) - group(y.type);
                int px = pinRank(x), py = pinRank(y);
                if (px != py) return px < py ? -1 : 1;
                if (x.type != y.type) return rank(x.type) - rank(y.type);
                if (x.type == TYPE_INPUT) {
                    // By the TV's names, so renaming an input does not move its tile.
                    String nx = x.tvLabel != null ? x.tvLabel : x.label != null ? x.label : "";
                    String ny = y.tvLabel != null ? y.tvLabel : y.label != null ? y.label : "";
                    boolean xh = nx.toUpperCase(Locale.US).startsWith("HDMI");
                    boolean yh = ny.toUpperCase(Locale.US).startsWith("HDMI");
                    if (xh != yh) return xh ? -1 : 1;
                    return collator.compare(nx, ny);
                }
                if (x.type != TYPE_APP) return 0;
                if (!oneRow && x.tvApp != y.tvApp) return x.tvApp ? -1 : 1;
                String lx = (x.label != null) ? x.label : "";
                String ly = (y.label != null) ? y.label : "";
                if (!byLastUsed) {
                    int c = collator.compare(lx, ly);
                    return c != 0 ? c : lx.compareToIgnoreCase(ly);
                }
                if (x.lastUsed != y.lastUsed) return (x.lastUsed > y.lastUsed) ? -1 : 1;
                int c = collator.compare(lx, ly);
                return c != 0 ? c : lx.compareToIgnoreCase(ly);
            }
            private int pinRank(Item it) {
                Integer i = pinAt.isEmpty() ? null : pinAt.get(it.key());
                return i == null ? Integer.MAX_VALUE : i;
            }
            /** The home screen's rows: the inputs row holds Live TV, the inputs and the system tiles. */
            private int group(int t) {
                if (t == TYPE_RESTORE) return 0;
                if (t == TYPE_SHORTCUT) return 2;
                if (t == TYPE_APP) return 3;
                return 1;
            }
            private int rank(int t) {
                if (t == TYPE_RESTORE) return -1;
                if (t == TYPE_LIVETV) return 0;
                if (t == TYPE_INPUT) return 1;
                if (t == TYPE_AMAZON_HOME || t == TYPE_SETTINGS || t == TYPE_HEALTH
                        || t == TYPE_SHORTCUT) return 2;
                return 3;
            }
        });
        return !before.equals(order());
    }

    static String order() {
        StringBuilder sb = new StringBuilder(ITEMS.size() * 12);
        for (int i = 0; i < ITEMS.size(); i++) sb.append(ITEMS.get(i).key()).append('|');
        return sb.toString();
    }

    public static void noteLaunched(Context c, Item it) {
        if (it == null || it.pkg == null) return;
        UsageTracker.record(c, it.pkg);
    }

    /**
     * True if this package is one of the apps we draw. Filters window events before usage
     * is recorded, so dialogs and system windows are not counted.
     */
    public static boolean hasApp(String pkg) {
        if (pkg == null) return false;
        for (int i = 0; i < ITEMS.size(); i++) {
            Item it = ITEMS.get(i);
            if (it.type == TYPE_APP && pkg.equals(it.pkg)) return true;
        }
        return false;
    }
}
