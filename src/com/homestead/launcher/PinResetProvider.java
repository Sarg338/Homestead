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

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;

/**
 * The way out of a forgotten PIN, from a computer:
 *
 *   adb shell content delete --uri content://com.homestead.launcher.pin/lock
 *
 * It removes the PIN and unlocks every app; nothing else is touched. Exported so the shell
 * can reach it; every caller except the shell user and root is refused, and those can already
 * open any app. Nothing can be read through it.
 */
public final class PinResetProvider extends ContentProvider {

    /** As typed on a computer; shown beside the PIN lock row, where no PIN is needed to read it. */
    static final String COMMAND =
            "adb shell content delete --uri content://com.homestead.launcher.pin/lock";

    /** adb's shell user and root. android.os.Process only names them from API 29. */
    private static final int SHELL_UID = 2000, ROOT_UID = 0;

    @Override public boolean onCreate() { return true; }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        int uid = Binder.getCallingUid();
        if (uid != SHELL_UID && uid != ROOT_UID) {
            throw new SecurityException("only adb shell may reset the PIN lock");
        }
        if (uri == null || !"/lock".equals(uri.getPath())) return 0;
        boolean was = Pin.isSet(getContext());
        Pin.clear(getContext());
        return was ? 1 : 0;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args,
                        String sortOrder) {
        return null;
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
