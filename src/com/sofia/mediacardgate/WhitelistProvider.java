package com.sofia.mediacardgate;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/** 把 GUI 里保存的白名单交给 SystemUI 侧的 hook 读（跨进程、不用文件权限） */
public class WhitelistProvider extends ContentProvider {

    public static final String AUTHORITY = "com.sofia.mediacardgate.whitelist";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY + "/list");

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        String v = "";
        try {
            SharedPreferences sp = getContext().getSharedPreferences("wl", 0);
            v = sp.getString("packages", "");
        } catch (Throwable ignored) {
        }
        MatrixCursor c = new MatrixCursor(new String[]{"list"});
        c.addRow(new Object[]{v == null ? "" : v});
        return c;
    }

    @Override
    public String getType(Uri uri) {
        return "vnd.android.cursor.item/x-mediacardgate-whitelist";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
