package com.tencent.wcdb.database;

import android.database.Cursor;

/**
 * CompileOnly shape of WeChat's WCDB handle. Only the members the module actually calls are
 * declared; the real class comes from the host at runtime through the hybrid loader.
 */
public class SQLiteDatabase {

    public Cursor rawQuery(String sql, String[] selectionArgs) {
        throw new RuntimeException("Stub!");
    }

    public void execSQL(String sql) {
        throw new RuntimeException("Stub!");
    }

    public void execSQL(String sql, Object[] bindArgs) {
        throw new RuntimeException("Stub!");
    }
}
