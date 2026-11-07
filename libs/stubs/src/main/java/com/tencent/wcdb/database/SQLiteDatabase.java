package com.tencent.wcdb.database;

import android.database.Cursor;

/**
 * CompileOnly shape of WeChat's WCDB handle. Only the members the module actually calls are
 * declared; the real class comes from the host at runtime through the hybrid loader.
 *
 * The bind-argument array is Object[], not String[] — declaring it as String[] compiles and then
 * dies with NoSuchMethodError on device, because the invoked descriptor would not exist.
 */
public class SQLiteDatabase {

    public Cursor rawQuery(String sql, Object[] selectionArgs) {
        throw new RuntimeException("Stub!");
    }

    public void execSQL(String sql) {
        throw new RuntimeException("Stub!");
    }

    public void execSQL(String sql, Object[] bindArgs) {
        throw new RuntimeException("Stub!");
    }

    public void beginTransaction() {
        throw new RuntimeException("Stub!");
    }

    public void setTransactionSuccessful() {
        throw new RuntimeException("Stub!");
    }

    public void endTransaction() {
        throw new RuntimeException("Stub!");
    }
}
