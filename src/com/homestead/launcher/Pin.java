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
import android.content.pm.PackageManager;
import android.util.Base64;
import android.util.Log;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * The PIN lock: a four-digit PIN asked before a locked app opens from this launcher.
 *
 * It is a courtesy lock for a shared TV. It covers a tile opened here and nothing else: the
 * same app can still be opened by voice or from Fire OS's own screens, and clearing this
 * app's data removes the lock.
 *
 * The PIN itself is never kept. What is kept is a salt and the result of stretching the PIN
 * with it (PBKDF2), which only lets an entry be checked. Four digits are 10,000 possibilities,
 * so whoever can read that result can try them all; what protects it is that the file is
 * private to this app and left out of backups, and what protects the lock at the TV is the
 * wait after wrong entries. Kept in a file of its own, apart from the settings.
 */
final class Pin {

    static final int LENGTH = 4;

    private static final String TAG = "Homestead";
    private static final String FILE = "pinlock";
    private static final String K_VERSION = "version";
    private static final String K_ITERATIONS = "iterations";
    private static final String K_SALT = "salt";
    private static final String K_RESULT = "result";
    private static final String K_LOCKED = "locked";
    private static final String K_FAILS = "fails";
    private static final String K_WAIT_UNTIL = "wait_until";

    private static final int VERSION = 1;
    /** The one variant every supported Fire OS has; the SHA-256 one needs Android 8. */
    private static final String KDF = "PBKDF2WithHmacSHA1";
    private static final int RESULT_BITS = 256;
    /**
     * How long one check should take on this device, and the limits whatever it measures.
     * A Fire TV Stick (AFTSSS) manages about 11,000 rounds in that time: the lower limit
     * keeps a slower stick's check under a second rather than adding strength, which a
     * four-digit PIN could not have in any case.
     */
    private static final long TARGET_MS = 250L;
    private static final int MIN_ITERATIONS = 10000, MAX_ITERATIONS = 400000;

    /** Wrong entries in a row before the first wait, and the waits from then on. */
    private static final int FREE_TRIES = 5;
    private static final long[] WAITS_MS = { 30000L, 60000L, 300000L };

    private Pin() { }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    // ---------------------------------------------------------------- which apps

    /**
     * Only app tiles can be locked, and of those only the ones this launcher really opens:
     * a few open Fire OS's settings with a hint instead, and there is nothing to guard there.
     */
    static boolean lockable(AppModel.Item it) {
        if (it == null || it.type != AppModel.TYPE_APP || it.pkg == null) return false;
        return !AppModel.AIRPLAY_PKG.equals(it.pkg) && !AppModel.PROFILE_PICKER_PKG.equals(it.pkg)
                && !AppModel.AMAZON_KIDS_PKG.equals(it.pkg) && !AppModel.WSIW_PKG.equals(it.pkg);
    }

    /** True if opening this tile must wait for the PIN. */
    static boolean locks(Context c, AppModel.Item it) {
        return lockable(it) && isSet(c) && isLocked(c, it.key());
    }

    static boolean isLocked(Context c, String key) {
        return key != null
                && sp(c).getStringSet(K_LOCKED, Collections.<String>emptySet()).contains(key);
    }

    static void setLocked(Context c, String key, boolean on) {
        if (key == null) return;
        // A copy: a Set from SharedPreferences must not be changed.
        Set<String> s = new HashSet<String>(
                sp(c).getStringSet(K_LOCKED, Collections.<String>emptySet()));
        if (on) s.add(key); else s.remove(key);
        sp(c).edit().putStringSet(K_LOCKED, s).apply();
    }

    /** Locked apps that are still installed; one removed since keeps its lock for a return. */
    static int lockedCount(Context c) {
        int n = 0;
        PackageManager pm = c.getPackageManager();
        for (String key : sp(c).getStringSet(K_LOCKED, Collections.<String>emptySet())) {
            if (!key.startsWith("app:")) continue;
            try {
                pm.getApplicationInfo(key.substring(4), 0);
                n++;
            } catch (Throwable gone) { }
        }
        return n;
    }

    // ---------------------------------------------------------------- the PIN

    static boolean isSet(Context c) {
        SharedPreferences p = sp(c);
        return p.getString(K_RESULT, null) != null && p.getString(K_SALT, null) != null;
    }

    /**
     * Keep a new PIN. Slow on purpose (see TARGET_MS, plus the measuring): not for the main
     * thread. The digits are wiped before this returns.
     * @return false if the device could not stretch it, in which case nothing changed.
     */
    static boolean set(Context c, char[] pin) {
        try {
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            int iterations = measure(salt);
            long t0 = System.nanoTime();
            byte[] result = stretch(pin, salt, iterations);
            long ms = (System.nanoTime() - t0) / 1000000L;
            sp(c).edit()
                    .putInt(K_VERSION, VERSION)
                    .putInt(K_ITERATIONS, iterations)
                    .putString(K_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
                    .putString(K_RESULT, Base64.encodeToString(result, Base64.NO_WRAP))
                    .remove(K_FAILS).remove(K_WAIT_UNTIL)
                    .apply();
            Log.i(TAG, "PIN lock: PIN set, " + iterations + " rounds taking " + ms + " ms");
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "PIN lock: could not set the PIN: " + t);
            return false;
        } finally {
            Arrays.fill(pin, '\0');
        }
    }

    /**
     * Check an entry, counting a wrong one toward the wait. Slow on purpose: not for the main
     * thread. The digits are wiped before this returns. Always false during a wait.
     */
    static boolean check(Context c, char[] pin) {
        try {
            SharedPreferences p = sp(c);
            String salt = p.getString(K_SALT, null), want = p.getString(K_RESULT, null);
            if (salt == null || want == null || waitLeftMs(c) > 0) return false;
            byte[] got = stretch(pin, Base64.decode(salt, Base64.NO_WRAP),
                    p.getInt(K_ITERATIONS, MIN_ITERATIONS));
            // Compares every byte whatever the first difference is.
            boolean ok = MessageDigest.isEqual(got, Base64.decode(want, Base64.NO_WRAP));
            if (ok) {
                p.edit().remove(K_FAILS).remove(K_WAIT_UNTIL).apply();
            } else {
                int fails = p.getInt(K_FAILS, 0) + 1;
                SharedPreferences.Editor e = p.edit().putInt(K_FAILS, fails);
                if (fails >= FREE_TRIES) {
                    long wait = WAITS_MS[Math.min(fails - FREE_TRIES, WAITS_MS.length - 1)];
                    e.putLong(K_WAIT_UNTIL, System.currentTimeMillis() + wait);
                }
                // Written before the answer goes back, so closing the app cannot lose it.
                e.commit();
            }
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "PIN lock: check failed: " + t);
            return false;
        } finally {
            Arrays.fill(pin, '\0');
        }
    }

    /**
     * How long entries are still refused after too many wrong ones, or 0. Kept as a time of
     * day so it lasts across a restart; a clock set back cannot stretch it past the longest
     * wait.
     */
    static long waitLeftMs(Context c) {
        SharedPreferences p = sp(c);
        long until = p.getLong(K_WAIT_UNTIL, 0L);
        if (until == 0L) return 0L;
        long left = until - System.currentTimeMillis();
        if (left <= 0L) return 0L;
        long longest = WAITS_MS[WAITS_MS.length - 1];
        if (left > longest) {
            p.edit().putLong(K_WAIT_UNTIL, System.currentTimeMillis() + longest).apply();
            return longest;
        }
        return left;
    }

    /** Remove the PIN and unlock every app. */
    static void clear(Context c) {
        sp(c).edit().clear().apply();
        Log.i(TAG, "PIN lock: PIN removed, every app unlocked");
    }

    // ---------------------------------------------------------------- stretching

    private static byte[] stretch(char[] pin, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(pin, salt, iterations, RESULT_BITS);
        try {
            return SecretKeyFactory.getInstance(KDF).generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    /**
     * The number of rounds that takes about TARGET_MS here, so a slow stick is not kept
     * waiting and a fast one is not let off lightly. Timed on a throwaway input, after one
     * untimed run to let the code warm up.
     */
    private static int measure(byte[] salt) throws Exception {
        final int probe = 4000;
        stretch("0000".toCharArray(), salt, probe);
        long t0 = System.nanoTime();
        stretch("0000".toCharArray(), salt, probe);
        long ns = Math.max(1L, System.nanoTime() - t0);
        long n = probe * (TARGET_MS * 1000000L) / ns;
        return (int) Math.max(MIN_ITERATIONS, Math.min(MAX_ITERATIONS, n));
    }
}
