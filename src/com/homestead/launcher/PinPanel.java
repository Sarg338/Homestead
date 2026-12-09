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
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Arrays;

/**
 * The sheet that takes a PIN: four dots and a number pad for a remote with no digit keys.
 * The fourth digit sends it, so there is no key to confirm. A remote or keyboard that does
 * have digit keys can type instead. Back, or the Cancel row, leaves without doing anything.
 *
 * Two uses: asking for the PIN that is set, and choosing a new one (entered twice).
 */
final class PinPanel {

    private static final int TEXT = 0xFFF0F4FA, SUB = 0xFFA4B3C6, WARN = 0xFFE8C468;
    private static final int KEY_BG = 0x16FFFFFF, FOCUS_BG = 0xFFF4F7FC, FOCUS_TEXT = 0xFF0B111D;
    private static final int ERASE = -1, BLANK = -2;

    private final Context ctx;
    private final SettingsPanel.Host host;
    private final Runnable onOk;
    private final boolean choosing;
    private final Handler main = new Handler(Looper.getMainLooper());

    private final char[] entry = new char[Pin.LENGTH];
    private int count;
    /** Choosing: the first entry, while the second is typed. */
    private char[] first;
    /** A check or a save is running on its thread; keys wait. */
    private boolean busy;

    /** The sheets built here, so a second one is not put on top of the first. */
    private static final java.util.Set<View> SHEETS = java.util.Collections.newSetFromMap(
            new java.util.WeakHashMap<View, Boolean>());

    static boolean isSheet(View v) { return v != null && SHEETS.contains(v); }

    private View root;
    private TextView prompt;
    private Dots dots;
    private Key startKey;

    private PinPanel(Context c, SettingsPanel.Host host, boolean choosing, Runnable onOk) {
        this.ctx = c;
        this.host = host;
        this.choosing = choosing;
        this.onOk = onOk;
    }

    /**
     * Ask for the PIN. The sheet closes itself on the right entry and then runs onOk, through
     * the host, so it still works after the sheet moved from the overlay to the activity.
     */
    static View ask(Context c, SettingsPanel.Host host, String title, Runnable onOk) {
        return new PinPanel(c, host, false, onOk).build(title);
    }

    /** Choose a new PIN, entered twice. Closes itself once it is kept, then runs onOk. */
    static View choose(Context c, SettingsPanel.Host host, String title, Runnable onOk) {
        return new PinPanel(c, host, true, onOk).build(title);
    }

    // ---------------------------------------------------------------- building

    private View build(String title) {
        final Panel p = new Panel(ctx, title, null, Panel.SHEET);

        prompt = new TextView(ctx);
        prompt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        prompt.setGravity(Gravity.CENTER);
        // Two lines always, so a longer message does not push the pad down.
        prompt.setMinLines(2);
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            prompt.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        }
        p.addView(prompt);

        dots = new Dots(ctx);
        p.addView(dots);

        LinearLayout pad = new LinearLayout(ctx);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setClipChildren(false);
        final int[][] rows = { { 1, 2, 3 }, { 4, 5, 6 }, { 7, 8, 9 }, { BLANK, 0, ERASE } };
        Key seven = null, zero = null;
        for (int r = 0; r < rows.length; r++) {
            LinearLayout line = new LinearLayout(ctx);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setClipChildren(false);
            for (int k = 0; k < rows[r].length; k++) {
                final int what = rows[r][k];
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(100), dp(46));
                lp.leftMargin = k == 0 ? 0 : dp(8);
                lp.topMargin = r == 0 ? 0 : dp(8);
                if (what == BLANK) {
                    line.addView(new View(ctx), lp);
                    continue;
                }
                Key key = new Key(ctx, what);
                key.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (what == ERASE) erase(); else digit((char) ('0' + what));
                    }
                });
                key.setOnKeyListener(typed);
                line.addView(key, lp);
                if (what == 5) startKey = key;
                if (what == 7) seven = key;
                if (what == 0) zero = key;
            }
            pad.addView(line);
        }
        // Nothing stands under 7, and Down from it should not skip the last row.
        zero.setId(View.generateViewId());
        seven.setNextFocusDownId(zero.getId());
        p.addView(pad);

        Panel.Row cancel = p.addRow(ctx.getString(R.string.ftv_cancel), "", new Runnable() {
            public void run() { host.closePanel(); }
        });
        cancel.cell.setOnKeyListener(typed);

        root = p.root;
        SHEETS.add(root);
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            private boolean shown;
            public void onViewAttachedToWindow(View v) {
                if (waiting()) tick.run();
                if (!watching) {
                    try {
                        ctx.registerReceiver(screenOff, new android.content.IntentFilter(
                                android.content.Intent.ACTION_SCREEN_OFF));
                        watching = true;
                    } catch (Throwable ignored) { }
                }
                if (shown) return;
                shown = true;
                // The page takes its first key when it is shown, a step after this; start on
                // the 5 instead, from where no digit is more than two presses away.
                v.post(new Runnable() {
                    public void run() {
                        root.post(new Runnable() {
                            public void run() { if (startKey != null) startKey.requestFocus(); }
                        });
                    }
                });
            }
            public void onViewDetachedFromWindow(View v) {
                main.removeCallbacks(tick);
                if (watching) {
                    try { ctx.unregisterReceiver(screenOff); } catch (Throwable ignored) { }
                    watching = false;
                }
            }
        });

        show(choosing ? R.string.pin_choose : R.string.pin_enter, false);
        return root;
    }

    // ---------------------------------------------------------------- typing

    /** Digit and delete keys of a remote or keyboard that has them, wherever the focus is. */
    private final View.OnKeyListener typed = new View.OnKeyListener() {
        public boolean onKey(View v, int code, KeyEvent e) {
            int d = code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9
                    ? code - KeyEvent.KEYCODE_0
                    : code >= KeyEvent.KEYCODE_NUMPAD_0 && code <= KeyEvent.KEYCODE_NUMPAD_9
                            ? code - KeyEvent.KEYCODE_NUMPAD_0 : -1;
            if (d < 0 && code != KeyEvent.KEYCODE_DEL) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                if (d < 0) erase(); else digit((char) ('0' + d));
            }
            return true;
        }
    };

    private void digit(char d) {
        if (busy || waiting() || count >= Pin.LENGTH) return;
        // The PIN was reset from a computer while this sheet was up: nothing is left to ask.
        if (!choosing && !Pin.isSet(ctx)) {
            host.closePanel();
            return;
        }
        if (count == 0) show(choosing ? (first == null ? R.string.pin_choose : R.string.pin_again)
                : R.string.pin_enter, false);
        entry[count++] = d;
        dots.set(count);
        if (count == Pin.LENGTH) send();
    }

    private void erase() {
        if (busy || waiting() || count == 0) return;
        entry[--count] = '\0';
        dots.set(count);
    }

    private void send() {
        if (choosing && first == null) {
            first = entry.clone();
            reset();
            show(R.string.pin_again, false);
            return;
        }
        if (choosing && !Arrays.equals(first, entry)) {
            Arrays.fill(first, '\0');
            first = null;
            reset();
            show(R.string.pin_mismatch, true);
            dots.shake();
            return;
        }
        // Stretching the PIN takes a moment by design; the dots stay full meanwhile.
        final char[] pin = entry.clone();
        Arrays.fill(entry, '\0');
        if (first != null) Arrays.fill(first, '\0');
        busy = true;
        new Thread(new Runnable() {
            public void run() {
                final boolean ok = choosing ? Pin.set(ctx, pin) : Pin.check(ctx, pin);
                main.post(new Runnable() {
                    public void run() { answered(ok); }
                });
            }
        }, "homestead-pin").start();
    }

    private void answered(boolean ok) {
        busy = false;
        // Home, or Back, while it was being checked: the sheet is gone and nothing opens.
        if (!root.isAttachedToWindow()) return;
        if (ok) {
            main.removeCallbacks(tick);
            host.closePanel();
            // A step later, not at once: closing hands the focus back to the row that opened
            // this sheet in a step of its own, and a page opened before that would remember
            // no row to return to.
            if (onOk != null) main.post(onOk);
            return;
        }
        first = null;
        reset();
        dots.shake();
        if (choosing) {
            // The PIN could not be kept; nothing was locked or changed.
            host.closePanel();
        } else if (waiting()) {
            tick.run();
        } else {
            show(R.string.pin_wrong, true);
        }
    }

    /**
     * The TV went to sleep with the sheet open: digits typed so far are dropped, so whoever
     * wakes it does not start from someone else's half-entered PIN.
     */
    private boolean watching;
    private final android.content.BroadcastReceiver screenOff =
            new android.content.BroadcastReceiver() {
        public void onReceive(Context c, android.content.Intent i) {
            if (busy) return;
            if (first != null) {
                Arrays.fill(first, '\0');
                first = null;
            }
            reset();
            show(choosing ? R.string.pin_choose : R.string.pin_enter, false);
        }
    };

    private void reset() {
        Arrays.fill(entry, '\0');
        count = 0;
        dots.set(0);
    }

    // ---------------------------------------------------------------- the wait

    private boolean waiting() { return !choosing && Pin.waitLeftMs(ctx) > 0; }

    /** Counts the wait down in the prompt, then offers the entry again. */
    private final Runnable tick = new Runnable() {
        public void run() {
            main.removeCallbacks(this);
            long left = choosing ? 0L : Pin.waitLeftMs(ctx);
            if (left <= 0L) {
                show(R.string.pin_enter, false);
                return;
            }
            long s = (left + 999L) / 1000L;
            prompt.setText(ctx.getString(R.string.pin_wait,
                    (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60)));
            prompt.setTextColor(WARN);
            // Only while it is on screen; shown again, it starts counting again.
            if (root != null && root.isAttachedToWindow()) main.postDelayed(this, 500L);
        }
    };

    private void show(int res, boolean warn) {
        if (waiting()) { tick.run(); return; }
        prompt.setText(ctx.getString(res));
        prompt.setTextColor(warn ? WARN : SUB);
    }

    private int dp(int v) { return AppModel.dp(ctx, v); }

    // ---------------------------------------------------------------- views

    /** One dot per digit: a ring until its digit is typed. */
    private final class Dots extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int filled;

        Dots(Context c) { super(c); }

        void set(int n) { filled = n; invalidate(); }

        void shake() {
            float d = dp(8);
            android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(
                    this, "translationX", 0f, d, -d, d * 0.6f, -d * 0.6f, 0f);
            a.setDuration(320);
            a.start();
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(dp(16) * (Pin.LENGTH * 2 - 1), dp(24));
        }

        @Override protected void onDraw(Canvas canvas) {
            float step = dp(32), r = dp(7), cy = getHeight() / 2f;
            for (int i = 0; i < Pin.LENGTH; i++) {
                float cx = dp(8) + i * step;
                if (i < filled) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(TEXT);
                    canvas.drawCircle(cx, cy, r, paint);
                } else {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(2));
                    paint.setColor(SUB);
                    canvas.drawCircle(cx, cy, r - dp(1), paint);
                }
            }
        }
    }

    /** A key of the pad: a digit, or the one that takes the last digit back. */
    private final class Key extends TextView {
        private final boolean erase;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Key(Context c, int what) {
            super(c);
            erase = what == ERASE;
            setText(erase ? "" : String.valueOf(what));
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            setGravity(Gravity.CENTER);
            setFocusable(true);
            setFocusableInTouchMode(true);
            setClickable(true);
            look(false);
            setOnFocusChangeListener(new OnFocusChangeListener() {
                public void onFocusChange(View v, boolean has) {
                    look(has);
                    v.setTranslationZ(has ? dp(8) : 0f);
                    v.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f)
                            .setDuration(110).start();
                }
            });
        }

        private void look(boolean focused) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(12));
            bg.setColor(focused ? FOCUS_BG : KEY_BG);
            if (!focused) bg.setStroke(Math.max(1, dp(1)), 0x1EFFFFFF);
            setBackground(bg);
            setTextColor(focused ? FOCUS_TEXT : TEXT);
            invalidate();
        }

        /** The delete key is drawn, since not every TV's font has a sign for it. */
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (!erase) return;
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float w = dp(26), h = dp(18), tip = dp(9), x = dp(4);
            float l = cx - w / 2f, r = cx + w / 2f, t = cy - h / 2f, b = cy + h / 2f;
            paint.setColor(isFocused() ? FOCUS_TEXT : TEXT);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            path.reset();
            path.moveTo(l, cy);
            path.lineTo(l + tip, t);
            path.lineTo(r, t);
            path.lineTo(r, b);
            path.lineTo(l + tip, b);
            path.close();
            canvas.drawPath(path, paint);
            float mx = l + tip + (w - tip) / 2f;
            canvas.drawLine(mx - x, cy - x, mx + x, cy + x, paint);
            canvas.drawLine(mx - x, cy + x, mx + x, cy - x, paint);
        }
    }
}
