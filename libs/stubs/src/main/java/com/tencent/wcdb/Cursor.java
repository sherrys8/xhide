package com.tencent.wcdb;

/**
 * CompileOnly shape of WCDB's cursor. It extends the framework interface, so module code can keep
 * using android.database.Cursor; the declaration matters only because rawQuery's descriptor names
 * this type and a mismatched return type is a NoSuchMethodError at runtime.
 */
public interface Cursor extends android.database.Cursor {
}
