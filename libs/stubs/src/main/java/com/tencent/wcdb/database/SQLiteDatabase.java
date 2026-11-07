package com.tencent.wcdb.database;

import com.tencent.wcdb.Cursor;

/**
 * CompileOnly shape of WeChat's WCDB handle. Only the members the module actually calls are
 * declared; the real class comes from the host at runtime through the hybrid loader.
 *
 * Both halves of the descriptor have to match the host exactly: the bind-argument array is Object[]
 * rather than String[], and rawQuery returns com.tencent.wcdb.Cursor rather than the framework
 * interface. Either mismatch compiles and then dies with NoSuchMethodError on device.
 */
public class SQLiteDatabase {

    public Cursor rawQuery(String sql, Object[] selectionArgs) {
        throw new RuntimeException("Stub!");
    }
}
