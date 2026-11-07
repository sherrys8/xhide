package com.tencent.wcdb.compat;

import android.os.CancellationSignal;
import com.tencent.wcdb.Cursor;

/**
 * CompileOnly shape of WCDB's compat entry — the read path the Moments library goes through. Every
 * compat read funnels into the 3-arg rawQuery overload (the 2-arg one delegates to it), so hooking
 * this one member covers the whole compat side. Descriptor halves must match the host exactly; see
 * database/SQLiteDatabase.java for the same rule on the other entry.
 */
public class SQLiteDatabase {

    public Cursor rawQuery(String sql, Object[] selectionArgs, CancellationSignal cancellationSignal) {
        throw new RuntimeException("Stub!");
    }
}
