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

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * User preferences, read synchronously on the main thread (the values are small).
 *
 * Hidden tiles are keyed by AppModel.Item.key(), so inputs and the Amazon Home tile can be
 * hidden as well as apps.
 */
public final class Prefs {

    private static final String FILE = "settings";

    private static final String K_HIDDEN = "hidden";
    private static final String K_SORT = "sort";
    private static final String K_COLUMNS = "columns";
    private static final String K_SEC_INPUTS = "sec_inputs";
    private static final String K_SEC_NONTV = "sec_nontv";
    private static final String K_CLOCK = "clock";
    private static final String K_BACKGROUND = "background";
    private static final String K_BACKGROUND_ID = "background_id";
    private static final String K_BING_MARKET = "bing_market";
    private static final String K_WEATHER_AUTO = "weather_auto";
    private static final String K_WEATHER_CITY = "weather_city";
    private static final String K_WEATHER_ANY = "weather_any";
    private static final String K_PHOTO_DIM = "photo_dim";
    private static final String K_SHARED_PHOTO = "shared_photo_adopted";
    private static final String K_ADB = "adb_enabled";
    private static final String K_TUNNEL = "adb_tunnel_enabled";
    private static final String K_REAPPLY = "adb_reapply_on_boot";
    private static final String K_RESTORE_WATCH = "restore_watch";
    private static final String K_SHORTCUTS_PLACE = "shortcuts_place";
    private static final String K_ROW_ORDER = "row_order";
    private static final String K_ROW_ORDER_DOCK = "row_order_dock";
    private static final String K_SHORTCUTS = "shortcuts";
    private static final String K_DISABLED = "disabled_by_us";
    private static final String K_REFUSED = "refused_by_fire_os";
    private static final String K_HOME_OFF = "home_off_by_user";
    private static final String K_UPDATE_STARTED = "update_started_at";
    private static final String K_HOME_DECLINED = "home_declined";
    private static final String K_WIZARD = "wizard_state";
    private static final String K_ONBOARDED = "onboarded";
    private static final String K_UPD_LASTCHECK = "update_last_check";
    private static final String K_UPD_SKIP = "update_skipped_version";
    private static final String K_UPD_NOTIFIED = "update_notified_version";
    private static final String K_UPD_AUTO = "update_auto_check";
    private static final String K_SIMPLE = "simple_mode";
    private static final String K_TV_FIRST = "livetv_first";
    private static final String K_GREETING = "greeting";
    private static final String K_DATE = "date_format";
    private static final String K_NONTV_WIDE = "nontv_wide";
    private static final String K_FIRE_ICONS = "fire_os_icons";
    private static final String K_LANGUAGE = "language";
    private static final String K_PINNED = "pinned";
    private static final String K_APPS_ONE = "apps_one_row";

    public static final int SORT_LAST_USED = 0;
    public static final int SORT_ALPHA = 1;

    public static final int CLOCK_24H = 0;
    public static final int CLOCK_12H = 1;
    public static final int CLOCK_OFF = 2;

    public static final int DATE_OFF = 0;
    /** Weekday, day and month, in the order the TV's language uses. */
    public static final int DATE_LONG = 1;
    /** The TV's short numeric date. */
    public static final int DATE_SHORT = 2;

    private Prefs() { }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    // ---------------------------------------------------------------- hidden tiles

    /** Returns a copy: a Set from SharedPreferences must not be mutated. */
    public static Set<String> hidden(Context c) {
        Set<String> s = sp(c).getStringSet(K_HIDDEN, Collections.<String>emptySet());
        return new HashSet<String>(s);
    }

    public static boolean isHidden(Context c, String key) {
        if (key == null) return false;
        return sp(c).getStringSet(K_HIDDEN, Collections.<String>emptySet()).contains(key);
    }

    public static void setHidden(Context c, String key, boolean hide) {
        if (key == null) return;
        Set<String> s = hidden(c);
        if (hide) s.add(key); else s.remove(key);
        sp(c).edit().putStringSet(K_HIDDEN, s).apply();
    }

    public static void clearHidden(Context c) {
        sp(c).edit().putStringSet(K_HIDDEN, new HashSet<String>()).apply();
    }

    public static int hiddenCount(Context c) {
        return sp(c).getStringSet(K_HIDDEN, Collections.<String>emptySet()).size();
    }

    // ---------------------------------------------------------------- pinned tiles

    /** The most tiles the list keeps; entries for apps since uninstalled stay, so it can grow. */
    private static final int PIN_MAX = 200;

    /**
     * The pinned tiles' keys (AppModel.Item.key()), one list for every row: a pinned tile
     * comes before the unpinned ones in its row, in this order, and the rest of the row keeps
     * the sort setting. A key never holds a newline, which separates them in the store.
     */
    public static List<String> pinned(Context c) {
        String s = sp(c).getString(K_PINNED, "");
        List<String> out = new ArrayList<String>();
        if (s.length() == 0) return out;
        for (String k : s.split("\n")) {
            if (k.length() > 0 && !out.contains(k)) out.add(k);
        }
        return out;
    }

    public static void setPinned(Context c, List<String> keys) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < keys.size() && i < PIN_MAX; i++) {
            b.append(i == 0 ? "" : "\n").append(keys.get(i));
        }
        sp(c).edit().putString(K_PINNED, b.toString()).apply();
    }

    public static boolean isPinned(Context c, String key) {
        return key != null && pinned(c).contains(key);
    }

    /** Pin a tile: it goes after the tiles pinned before it. Pinned already: no change. */
    public static void pin(Context c, String key) {
        if (key == null) return;
        List<String> keys = pinned(c);
        if (keys.contains(key)) return;
        keys.add(key);
        setPinned(c, keys);
    }

    public static void unpin(Context c, String key) {
        if (key == null) return;
        List<String> keys = pinned(c);
        if (keys.remove(key)) setPinned(c, keys);
    }

    public static int pinnedCount(Context c) { return pinned(c).size(); }

    public static void clearPinned(Context c) { sp(c).edit().remove(K_PINNED).apply(); }

    // ---------------------------------------------------------------- layout

    public static int sort(Context c) { return sp(c).getInt(K_SORT, SORT_LAST_USED); }
    public static void setSort(Context c, int v) { sp(c).edit().putInt(K_SORT, v).apply(); }

    public static int columns(Context c) {
        int n = sp(c).getInt(K_COLUMNS, 6);
        if (n < 4) n = 4;
        if (n > 8) n = 8;
        return n;
    }
    public static void setColumns(Context c, int v) { sp(c).edit().putInt(K_COLUMNS, v).apply(); }

    public static boolean showInputs(Context c) { return sp(c).getBoolean(K_SEC_INPUTS, true); }
    public static void setShowInputs(Context c, boolean v) { sp(c).edit().putBoolean(K_SEC_INPUTS, v).apply(); }

    public static boolean showNonTv(Context c) { return sp(c).getBoolean(K_SEC_NONTV, true); }
    public static void setShowNonTv(Context c, boolean v) { sp(c).edit().putBoolean(K_SEC_NONTV, v).apply(); }

    /** A Backgrounds.Preset id or Backgrounds.PHOTO_ID; null if the choice predates ids. */
    public static String backgroundId(Context c) { return sp(c).getString(K_BACKGROUND_ID, null); }
    /** How 1.6.4 and earlier saved it: a position in that version's list (0, Sky, if unset). */
    public static int backgroundPosition(Context c) { return sp(c).getInt(K_BACKGROUND, 0); }
    /** The id, and the old position too unless it is -1 (a look those versions did not have). */
    public static void setBackground(Context c, String id, int oldPosition) {
        SharedPreferences.Editor e = sp(c).edit().putString(K_BACKGROUND_ID, id);
        if (oldPosition >= 0) e.putInt(K_BACKGROUND, oldPosition);
        e.apply();
    }

    /** Index into Backgrounds.DIM_NAMES. Light by default, so labels stay readable. */
    public static int photoDim(Context c) { return sp(c).getInt(K_PHOTO_DIM, 1); }
    public static void setPhotoDim(Context c, int v) { sp(c).edit().putInt(K_PHOTO_DIM, v).apply(); }

    /** Whether a photo from the old shared-storage folder has been looked for once (1.7.2). */
    public static boolean sharedPhotoAdopted(Context c) { return sp(c).getBoolean(K_SHARED_PHOTO, false); }
    public static void setSharedPhotoAdopted(Context c, boolean v) {
        sp(c).edit().putBoolean(K_SHARED_PHOTO, v).apply();
    }

    public static int clockMode(Context c) { return sp(c).getInt(K_CLOCK, CLOCK_24H); }
    public static void setClockMode(Context c, int v) { sp(c).edit().putInt(K_CLOCK, v).apply(); }
    /** False until the clock has been set, by the user or by the first run. */
    public static boolean clockChosen(Context c) { return sp(c).contains(K_CLOCK); }

    // ---------------------------------------------------------------- the ADB link

    /** Off by default: the first connection raises the system authorisation dialog. */
    public static boolean adbEnabled(Context c) { return sp(c).getBoolean(K_ADB, false); }
    public static void setAdbEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean(K_ADB, v).apply();
    }

    /**
     * Route the ADB link through the on-device VPN tunnel (TunnelVpnService). Off by
     * default and set only by explicit user action; once set, later connects bring the
     * tunnel up automatically since the system remembers VPN consent.
     */
    public static boolean tunnelEnabled(Context c) { return sp(c).getBoolean(K_TUNNEL, false); }
    public static void setTunnelEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean(K_TUNNEL, v).apply();
    }

    /** Re-apply package choices after reboot; some are reverted by the system. */
    /** The user switched the Home button off from the app; cleared when it comes back on. */
    public static boolean homeOffByUser(Context c) { return sp(c).getBoolean(K_HOME_OFF, false); }
    public static void setHomeOffByUser(Context c, boolean v) {
        sp(c).edit().putBoolean(K_HOME_OFF, v).apply();
    }

    /** When the in-app updater last started an install (wall clock), 0 if none pending. */
    public static long updateStarted(Context c) { return sp(c).getLong(K_UPDATE_STARTED, 0L); }
    public static void setUpdateStarted(Context c, long at) {
        sp(c).edit().putLong(K_UPDATE_STARTED, at).commit();   // must survive the replace
    }

    public static boolean reapplyOnBoot(Context c) { return sp(c).getBoolean(K_REAPPLY, true); }
    public static void setReapplyOnBoot(Context c, boolean v) {
        sp(c).edit().putBoolean(K_REAPPLY, v).apply();
    }

    /**
     * The setup guide was finished or skipped without the Home button set up, so the Setup
     * page does not open by itself at every start. Cleared once the Home button works, so
     * that page still appears if it stops working later.
     */
    public static boolean homeDeclined(Context c) { return sp(c).getBoolean(K_HOME_DECLINED, false); }
    public static void setHomeDeclined(Context c, boolean v) {
        sp(c).edit().putBoolean(K_HOME_DECLINED, v).apply();
    }

    /** Whether the first-run wizard has been completed or skipped. */
    public static boolean onboarded(Context c) { return sp(c).getBoolean(K_ONBOARDED, false); }
    public static void setOnboarded(Context c, boolean v) {
        sp(c).edit().putBoolean(K_ONBOARDED, v).apply();
    }

    /**
     * Where the setup guide stands while it is open (OnboardingPanel writes and reads it),
     * so it comes back on the same step if the app is restarted halfway. Null: not open.
     */
    public static String wizardState(Context c) { return sp(c).getString(K_WIZARD, null); }
    public static void setWizardState(Context c, String v) {
        SharedPreferences.Editor e = sp(c).edit();
        if (v == null) e.remove(K_WIZARD); else e.putString(K_WIZARD, v);
        e.apply();
    }

    /**
     * Simple mode, for a TV set up for someone else: Settings and TV Health tiles hidden
     * (Menu five times opens Settings), Menu and long-press hide nothing, no update pop-up.
     */
    public static boolean simpleMode(Context c) { return sp(c).getBoolean(K_SIMPLE, false); }
    public static void setSimpleMode(Context c, boolean v) {
        sp(c).edit().putBoolean(K_SIMPLE, v).apply();
    }

    /**
     * Live TV first: a large Live TV tile above the rows; Home lands on it. Off by default;
     * it only changes anything on a TV with a tuner. Up to 1.7.1 it also put the TV apps
     * above the inputs, which rowOrder() keeps for anyone who had it on.
     */
    public static boolean liveTvFirst(Context c) { return sp(c).getBoolean(K_TV_FIRST, false); }
    public static void setLiveTvFirst(Context c, boolean v) {
        sp(c).edit().putBoolean(K_TV_FIRST, v).apply();
    }

    /** "Good evening" at the top left. Off by default. */
    public static boolean greeting(Context c) { return sp(c).getBoolean(K_GREETING, false); }
    public static void setGreeting(Context c, boolean v) { sp(c).edit().putBoolean(K_GREETING, v).apply(); }

    /** The date at the top left, one of DATE_*. Off by default. */
    public static int dateFormat(Context c) { return sp(c).getInt(K_DATE, DATE_OFF); }
    public static void setDateFormat(Context c, int v) { sp(c).edit().putInt(K_DATE, v).apply(); }

    /** Non-TV apps as banner-sized tiles built from their icon, as Fire TV's own home does. */
    public static boolean nonTvWide(Context c) { return sp(c).getBoolean(K_NONTV_WIDE, false); }
    public static void setNonTvWide(Context c, boolean v) { sp(c).edit().putBoolean(K_NONTV_WIDE, v).apply(); }

    /**
     * Apps in one row: the non-TV apps join the TV apps' grid as wide tiles, and the two
     * kinds sort as one list. Off, they are two rows.
     */
    public static boolean appsOneRow(Context c) { return sp(c).getBoolean(K_APPS_ONE, false); }
    public static void setAppsOneRow(Context c, boolean v) { sp(c).edit().putBoolean(K_APPS_ONE, v).apply(); }

    /** Amazon Home, Settings and TV Health use icons read from Fire OS's own apps. */
    public static boolean fireOsIcons(Context c) { return sp(c).getBoolean(K_FIRE_ICONS, false); }
    public static void setFireOsIcons(Context c, boolean v) { sp(c).edit().putBoolean(K_FIRE_ICONS, v).apply(); }
    /** One of Lang.CODES; "" (the default) follows the TV's language. */
    public static String language(Context c) { return sp(c).getString(K_LANGUAGE, ""); }
    public static void setLanguage(Context c, String v) { sp(c).edit().putString(K_LANGUAGE, v).apply(); }
    /** Bing wallpaper market code (e.g. "en-US", "de-DE"); "" (the default) follows the TV. */
    public static String bingMarket(Context c) { return sp(c).getString(K_BING_MARKET, ""); }
    public static void setBingMarket(Context c, String v) { sp(c).edit().putString(K_BING_MARKET, v).apply(); }

    /** The home screen's layout: the sections, or the dock design from PR #27. */
    public static final int DESIGN_CLASSIC = 0;
    public static final int DESIGN_DOCK = 1;
    public static int design(Context c) { return sp(c).getInt("home_design", DESIGN_CLASSIC); }
    public static void setDesign(Context c, int v) { sp(c).edit().putInt("home_design", v).apply(); }
    /** The dock layout is what the home screen draws: Dock chosen, with or without Simple mode. */
    public static boolean dockLayout(Context c) { return design(c) == DESIGN_DOCK; }

    public static final int DOCK_TILES_MIN = 1, DOCK_TILES_MAX = 8;

    /**
     * How many tiles the dock holds, 1 to 8; 4 by default. Until 2.10 this was a size, small
     * to extra large, which held 5, 4, 3 and 2 tiles: a size chosen then becomes that number.
     */
    public static int dockTiles(Context c) {
        SharedPreferences p = sp(c);
        int n = p.getInt("dock_tiles", 0);
        if (n == 0) {
            int size = p.getInt("dock_size", 1);
            n = (size < 0 || size > 3) ? 4 : 5 - size;
        }
        return n < DOCK_TILES_MIN ? DOCK_TILES_MIN : n > DOCK_TILES_MAX ? DOCK_TILES_MAX : n;
    }
    public static void setDockTiles(Context c, int v) { sp(c).edit().putInt("dock_tiles", v).apply(); }

    /**
     * The Fire TV settings shortcuts: off, a row on the home screen (placed among the other
     * rows by rowOrder), or buttons in the top bar. What is in them is shortcuts().
     */
    public static final int SHORTCUTS_OFF = 0;
    public static final int SHORTCUTS_ROW = 1;
    /** Up to 1.7.1, a row below the apps; read once into the row order, then a plain row. */
    private static final int SHORTCUTS_BELOW_OLD = 2;
    public static final int SHORTCUTS_BAR = 3;

    public static int shortcutsPlace(Context c) {
        int n = sp(c).getInt(K_SHORTCUTS_PLACE, SHORTCUTS_OFF);
        if (n == SHORTCUTS_BELOW_OLD) {
            if (!sp(c).contains(K_ROW_ORDER)) firstRowOrder(c);
            return SHORTCUTS_ROW;
        }
        return (n < SHORTCUTS_OFF || n > SHORTCUTS_BAR) ? SHORTCUTS_OFF : n;
    }
    public static void setShortcutsPlace(Context c, int v) {
        sp(c).edit().putInt(K_SHORTCUTS_PLACE, v).apply();
    }

    /** The home screen's rows, as rowOrder() names them. */
    public static final String ROW_SHORTCUTS = "shortcuts", ROW_INPUTS = "inputs",
            ROW_NONTV = "nontv", ROW_TV = "tv";
    private static final String[] ROWS_USUAL = { ROW_SHORTCUTS, ROW_INPUTS, ROW_NONTV, ROW_TV };
    /** Dock's grid as it was drawn before it had an order of its own. */
    private static final String[] ROWS_DOCK = { ROW_INPUTS, ROW_SHORTCUTS, ROW_TV, ROW_NONTV };

    /**
     * The home screen's rows, top to bottom; every row once, shown or not, so a row switched
     * off keeps its place. The restore tile and the Live TV first tile sit above them all.
     * Dock keeps its own order for the grid under the dock, so switching designs leaves each
     * one as it was set.
     */
    public static List<String> rowOrder(Context c) {
        String s;
        if (dockLayout(c)) {
            s = sp(c).getString(K_ROW_ORDER_DOCK, null);
            if (s == null) s = join(Arrays.asList(ROWS_DOCK));
        } else {
            s = sp(c).getString(K_ROW_ORDER, null);
            if (s == null) s = firstRowOrder(c);
        }
        List<String> out = new ArrayList<String>();
        for (String k : s.split(",")) {
            if (Arrays.asList(ROWS_USUAL).contains(k) && !out.contains(k)) out.add(k);
        }
        for (String k : ROWS_USUAL) if (!out.contains(k)) out.add(k);
        return out;
    }
    public static void setRowOrder(Context c, List<String> order) {
        sp(c).edit().putString(dockLayout(c) ? K_ROW_ORDER_DOCK : K_ROW_ORDER, join(order)).apply();
    }
    /** The order Reset to Default puts back, for the design in use. */
    public static List<String> usualRowOrder(Context c) {
        return new ArrayList<String>(Arrays.asList(dockLayout(c) ? ROWS_DOCK : ROWS_USUAL));
    }
    private static String join(List<String> keys) {
        StringBuilder b = new StringBuilder();
        for (String k : keys) b.append(b.length() == 0 ? "" : ",").append(k);
        return b.toString();
    }

    /**
     * Up to 1.7.1 the order was fixed: Live TV first put the TV apps above the inputs, and the
     * shortcuts row went above or below the apps. The first read keeps that layout.
     */
    private static String firstRowOrder(Context c) {
        boolean below = sp(c).getInt(K_SHORTCUTS_PLACE, SHORTCUTS_OFF) == SHORTCUTS_BELOW_OLD;
        String apps = liveTvFirst(c) ? "tv,inputs,nontv" : "inputs,nontv,tv";
        String s = below ? apps + ",shortcuts" : "shortcuts," + apps;
        SharedPreferences.Editor e = sp(c).edit().putString(K_ROW_ORDER, s);
        if (below) e.putInt(K_SHORTCUTS_PLACE, SHORTCUTS_ROW);
        e.apply();
        return s;
    }

    /** Screen ids (FireTvSettingsPanel) in the row; the four that open from here until chosen. */
    public static Set<String> shortcuts(Context c) {
        Set<String> s = sp(c).getStringSet(K_SHORTCUTS, null);
        if (s != null) return new HashSet<String>(s);
        Set<String> d = new HashSet<String>();
        d.add("network");
        d.add("controllers");
        d.add("applications");
        d.add("device");
        return d;
    }
    public static void setShortcut(Context c, String id, boolean on) {
        Set<String> s = shortcuts(c);
        if (on) s.add(id); else s.remove(id);
        sp(c).edit().putStringSet(K_SHORTCUTS, s).apply();
    }

    /**
     * Tell me when the system undoes my changes: after an update Fire OS can switch back on
     * a package Debloat turned off, and a tile on top of the home screen offers to redo it.
     * Off by default.
     */
    public static boolean restoreWatch(Context c) { return sp(c).getBoolean(K_RESTORE_WATCH, false); }
    public static void setRestoreWatch(Context c, boolean v) {
        sp(c).edit().putBoolean(K_RESTORE_WATCH, v).apply();
    }

    // ---------------------------------------------------------------- updates

    public static boolean autoUpdateCheck(Context c) { return sp(c).getBoolean(K_UPD_AUTO, true); }
    public static void setAutoUpdateCheck(Context c, boolean v) {
        sp(c).edit().putBoolean(K_UPD_AUTO, v).apply();
    }

    /** Epoch millis of the last automatic check; used to throttle to once a day. */
    public static long lastUpdateCheck(Context c) { return sp(c).getLong(K_UPD_LASTCHECK, 0L); }
    public static void setLastUpdateCheck(Context c, long v) {
        sp(c).edit().putLong(K_UPD_LASTCHECK, v).apply();
    }

    /** A version the user chose to skip. */
    public static String skippedVersion(Context c) { return sp(c).getString(K_UPD_SKIP, ""); }
    public static void setSkippedVersion(Context c, String v) {
        sp(c).edit().putString(K_UPD_SKIP, v == null ? "" : v).apply();
    }

    /** The last version auto-prompted for, so each version prompts only once. */
    public static String notifiedVersion(Context c) { return sp(c).getString(K_UPD_NOTIFIED, ""); }
    public static void setNotifiedVersion(Context c, String v) {
        sp(c).edit().putString(K_UPD_NOTIFIED, v == null ? "" : v).apply();
    }

    // ------------------------------------------------------ packages we disabled

    /** Packages this app disabled, so "undo everything" restores only those. */
    public static Set<String> disabledByUs(Context c) {
        return new HashSet<String>(
                sp(c).getStringSet(K_DISABLED, Collections.<String>emptySet()));
    }

    public static void noteDisabled(Context c, String pkg, boolean disabled) {
        if (pkg == null) return;
        Set<String> s = disabledByUs(c);
        if (disabled) s.add(pkg); else s.remove(pkg);
        sp(c).edit().putStringSet(K_DISABLED, s).apply();
    }

    /** Packages Fire OS refused to switch off when we tried, for TV Health's breakdown. */
    public static Set<String> refusedByFireOs(Context c) {
        return new HashSet<String>(
                sp(c).getStringSet(K_REFUSED, Collections.<String>emptySet()));
    }

    public static void noteRefused(Context c, String pkg, boolean refused) {
        if (pkg == null) return;
        Set<String> s = refusedByFireOs(c);
        if (refused) s.add(pkg); else s.remove(pkg);
        sp(c).edit().putStringSet(K_REFUSED, s).apply();
    }

    public static void clearDisabledRecord(Context c) {
        sp(c).edit().putStringSet(K_DISABLED, new HashSet<String>()).apply();
    }

    // ------------------------------------------------------------ custom input names

    private static final String INPUT_NAMES_FILE = "input_names";

    public static String inputName(Context c, String key) {
        if (key == null) return "";
        return c.getSharedPreferences(INPUT_NAMES_FILE, Context.MODE_PRIVATE).getString(key, "");
    }

    public static void setInputName(Context c, String key, String name) {
        if (key == null) return;
        SharedPreferences.Editor e =
                c.getSharedPreferences(INPUT_NAMES_FILE, Context.MODE_PRIVATE).edit();
        String v = name == null ? "" : name.trim();
        if (v.isEmpty()) e.remove(key);
        else e.putString(key, v);
        e.apply();
    }

    // ---------------------------------------------------------------- weather

    /** Estimate the place from the internet address. Off until the user turns it on. */
    public static boolean weatherAuto(Context c) { return sp(c).getBoolean(K_WEATHER_AUTO, false); }
    public static void setWeatherAuto(Context c, boolean v) {
        sp(c).edit().putBoolean(K_WEATHER_AUTO, v).apply();
    }

    /** The city typed for the weather; empty when none. */
    public static String weatherCity(Context c) { return sp(c).getString(K_WEATHER_CITY, ""); }
    public static void setWeatherCity(Context c, String v) {
        sp(c).edit().putString(K_WEATHER_CITY, v == null ? "" : v.trim()).apply();
    }

    /**
     * The weather label on every background, not only on Live weather (which always has
     * it). Off until the user turns it on: with it off and another background chosen, the
     * weather is not asked for at all.
     */
    public static boolean weatherAny(Context c) { return sp(c).getBoolean(K_WEATHER_ANY, false); }
    public static void setWeatherAny(Context c, boolean v) {
        sp(c).edit().putBoolean(K_WEATHER_ANY, v).apply();
    }
}
