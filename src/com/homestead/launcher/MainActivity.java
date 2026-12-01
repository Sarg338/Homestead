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

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.util.Log;

/**
 * The home Activity, used at boot and when the launcher is opened normally.
 *
 * On the Home button, Fire OS delays background activity starts, so HomeRedirectService
 * first shows the same grid as an overlay and this activity takes over from it. See
 * HomeRedirectService for the handoff.
 */
public class MainActivity extends Activity implements HomeGrid.Listener {

    private static final String TAG = "Homestead";

    private HomeGrid home;
    private boolean receiversOn = false;

    private final BroadcastReceiver tick = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) { if (home != null) home.minuteTick(); }
    };

    public static void open(Context c) {
        try {
            Intent i = new Intent(c, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            c.startActivity(i);
        } catch (Throwable t) { }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Lang.apply(this);
        // Before the grid is drawn, so a new install starts with the TV's own kind of clock.
        if (!Prefs.onboarded(this)) OnboardingPanel.firstRunDefaults(this);
        home = new HomeGrid(this, this);
        setContentView(home.root);
        home.takeStartFocus();
        AdbBridge.init(this);
        // Fire OS 6 only: start the log-watch Home fallback when it is needed (no-op elsewhere).
        HomeWatchService.startIfNeeded(this);

        // First run shows the setup guide, and so does a guide left open when the app was
        // last closed (it saves its place). Later, if the Home button stops working (the
        // accessibility service unbound by an app update, say) and the user neither turned
        // it off nor left it out of the guide, show Setup instead.
        if (!Prefs.onboarded(this) || Prefs.wizardState(this) != null) {
            home.showPanel(OnboardingPanel.build(this, home));
        } else if (!SetupPanel.homeWorks(this) && !Prefs.homeOffByUser(this)
                && !Prefs.homeDeclined(this)) {
            home.showPanel(SetupPanel.build(this, home));
        }
    }

    /**
     * Check GitHub for a newer release (throttled to once a day) and prompt once per
     * version, unless a panel is open or the version was skipped. Run on every resume, not
     * only at creation: a TV that only goes to standby can keep this activity for days.
     * Never in Simple mode; updates there come only from Settings.
     */
    private void maybeCheckForUpdate() {
        if (!Prefs.autoUpdateCheck(this) || !Prefs.onboarded(this)) return;
        if (Prefs.simpleMode(this)) return;
        if (home == null || home.isPanelOpen()) return;
        UpdateChecker.check(this, false, new UpdateChecker.Callback() {
            public void onResult(UpdateChecker.Update u, String error) {
                if (u == null || home == null || home.isPanelOpen()) return;
                if (u.versionName.equals(Prefs.skippedVersion(MainActivity.this))) return;
                if (u.versionName.equals(Prefs.notifiedVersion(MainActivity.this))) return;
                Prefs.setNotifiedVersion(MainActivity.this, u.versionName);
                home.showPanel(UpdatePanel.build(MainActivity.this, home, u));
            }
        });
    }

    /** A Home press reaches the running activity here: show the grid, not an old page. */
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (home != null) home.closePanels();
    }

    /** Called by the service after it reloads the shared model. */
    void rebuildGrid() {
        if (home != null) home.rebuild();
    }

    /** After a change of language: the weather label on the background is text too. */
    void repaintBackground() {
        if (home != null) home.applyBackground();
    }

    /** Called by the service just before the overlay lifts, so late D-pad moves survive. */
    void applyState(String key, int scrollY, int[] rowScrollX) {
        if (home == null) return;
        if (key != null) home.selectKey(key);
        // After the focus restore, which would otherwise leave its own scroll position.
        home.applyScroll(scrollY, rowScrollX);
    }

    /** Also just before the overlay lifts: a page opened on the overlay stays open here. */
    void adoptPanels(HomeGrid overlay) {
        if (home != null && home.adoptPanels(overlay)) Log.i(TAG, "kept the open page");
    }

    @Override
    protected void onResume() {
        super.onResume();

        // The user launched an app from the overlay while this start was still pending;
        // resuming now would cover it. Scoped to the current Home press.
        if (HomeRedirectService.consumeUserPicked() | HomeWatchService.consumeUserPicked()) {
            Log.i(TAG, "user launched from overlay this cycle; finishing");
            finish();
            return;
        }

        HomeRedirectService.setLiveActivity(this);
        HomeWatchService.setLiveActivity(this);
        // Back from a settings, VPN or approval screen: Home should work again straight away.
        HomeRedirectService.endSuspend();
        // Fire OS 6: READ_LOGS may have just been granted from a computer; start the fallback.
        HomeWatchService.startIfNeeded(this);
        // Set up after being left out of the guide: from here on, Setup opens by itself
        // again if the Home button ever stops working.
        if (Prefs.homeDeclined(this) && SetupPanel.homeWorks(this)) Prefs.setHomeDeclined(this, false);

        // Fire OS 6 has its own overlay, in HomeWatchService; at most one of the two is up.
        boolean fo6 = HomeWatchService.isOverlayUp();
        String selKey = fo6 ? HomeWatchService.overlaySelectedKey()
                : HomeRedirectService.overlaySelectedKey();
        int selScroll = fo6 ? HomeWatchService.overlayScrollY()
                : HomeRedirectService.overlayScrollY();
        int[] selRows = fo6 ? HomeWatchService.overlayRowScrollX()
                : HomeRedirectService.overlayRowScrollX();
        boolean handoff = fo6 || HomeRedirectService.isOverlayUp();

        if (home != null) {
            // During a handoff the overlay has already sorted the shared model; re-sorting
            // here would make the two differ at the swap. Either way, catch up with any
            // re-sort the overlay made. Focus is restored by key, since order changes indices.
            if (!handoff) home.resort();
            home.syncOrder();
            // Picks up a photo copied to the TV while this activity was in the background.
            home.applyBackground();
            boolean ok = (selKey != null) && home.selectKey(selKey);
            if (!ok) home.takeFocus();
            home.applyScroll(selScroll, selRows);
            Log.i(TAG, "handoff=" + handoff + " key=" + selKey + " restored=" + ok
                    + " scrollY=" + selScroll
                    + " rows=" + java.util.Arrays.toString(selRows));
        }
        maybeCheckForUpdate();

        // Lift the overlay once this activity has laid out behind it. The service copies
        // the overlay's selection just before lifting, so late moves are kept.
        HomeRedirectService.hideOverlay(1000L);
        HomeWatchService.hideOverlay(1000L);

        if (!receiversOn) {
            registerReceiver(tick, new IntentFilter(Intent.ACTION_TIME_TICK));
            receiversOn = true;
        }
        if (home != null) home.updateClock();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Something else is coming to the front; cancel the overlay hide we scheduled.
        HomeRedirectService.cancelPendingHide();
        HomeWatchService.cancelPendingHide();
        HomeRedirectService.clearLiveActivity(this);
        HomeWatchService.clearLiveActivity(this);
        if (receiversOn) {
            try { unregisterReceiver(tick); } catch (Throwable t) { }
            receiversOn = false;
        }
    }

    @Override public void onPick(AppModel.Item it) { /* activity needs no dismissal */ }

    @Override
    public void onBackPressed() {
        // A panel takes Back first; otherwise this is home and Back does nothing.
        if (home != null && home.isPanelOpen()) { home.closePanel(); return; }
    }
}
