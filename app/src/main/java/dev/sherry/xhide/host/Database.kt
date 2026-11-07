package dev.sherry.xhide.host

import android.database.Cursor
import com.tencent.wcdb.database.SQLiteDatabase
import dev.ujhhgtg.reflekt.reflekt
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.Service
import dev.sherry.xhide.core.hookAfter
import dev.sherry.xhide.core.dexClass
import dev.sherry.xhide.core.dexMethod
import java.lang.reflect.Modifier

/**
 * The host's main database.
 *
 * WeChat opens the handle itself, so the module does not go looking for it: it waits for the host's
 * own `MMKernel.getStorage()` call, takes the CoreStorage object out of the return value and walks
 * the same two hops WeChat uses (storage -> sqlite wrapper -> SQLiteDatabase). Until that happens
 * [isReady] is false and callers retry later rather than erroring.
 */
object Database : Service() {

    private const val TAG = "Database"

    override val ownerName: String get() = TAG

    val classMmKernel by dexClass {
        matcher {
            usingEqStrings("MicroMsg.MMKernel", "Kernel not null, has initialized.")
        }
    }

    val methodGetStorage by dexMethod {
        matcher {
            declaredClass(classMmKernel.name)
            modifiers = Modifier.PUBLIC or Modifier.STATIC
            paramCount = 0
            usingStrings("mCoreStorage not initialized!")
        }
    }



    private val classSqliteDbWrapper by dexClass {
        matcher {
            usingEqStrings("MicroMsg.SqliteDB", "sql is null ")
        }
    }

    /**
     * The wrapper entry every list query goes through. It is a hook target, never invoked here, and
     * it is the one delegate allowed to be absent: without it query-time hiding is simply disabled.
     */
    val methodSqliteWrapperRawQuery by dexMethod(allowFailure = true) {
        matcher {
            modifiers = Modifier.PUBLIC
            usingEqStrings("sql is null ", "DB IS CLOSED ! {%s}")
            paramTypes("java.lang.String", "java.lang.String[]", "int")
            returnType("android.database.Cursor")
        }
    }

    private lateinit var db: SQLiteDatabase

    val isReady: Boolean get() = ::db.isInitialized

    override fun install() {
        methodGetStorage.method.hookAfter {
            if (::db.isInitialized) return@hookAfter
            val storageObj = result ?: return@hookAfter
            initializeDatabase(storageObj)
        }
        Logger.d(TAG, "waiting for the host to open its database")
    }

    private fun initializeDatabase(storageObj: Any) {
        val wrapperClass = classSqliteDbWrapper.clazz
        val wrapperObj = storageObj.reflekt()
            .firstField {
                type { clazz ->
                    clazz == wrapperClass || clazz == wrapperClass.interfaces[0]
                }
            }.get() ?: return

        db = wrapperObj.reflekt()
            .firstMethod {
                parameterCount = 0
                returnType = "com.tencent.wcdb.database.SQLiteDatabase"
            }.invoke()!! as SQLiteDatabase

        Logger.i(TAG, "host database handle acquired")
    }

    /**
     * Failures propagate: an empty list must mean "the host really has no such rows", never "the
     * query blew up", or the contact picker would tell the user there are no friends to hide.
     */
    fun query(sql: String, args: Array<Any?>? = null): List<Map<String, Any?>> {
        check(isReady) { "host database has not been opened yet" }

        val rows = ArrayList<Map<String, Any?>>()
        var cursor: Cursor? = null
        try {
            cursor = db.rawQuery(sql, args)
            if (cursor.moveToFirst()) {
                do {
                    rows.add(cursor.readRow())
                } while (cursor.moveToNext())
            }
        } catch (error: Throwable) {
            Logger.e(TAG, "sql query failed: $sql", error)
            throw error
        } finally {
            cursor?.close()
        }
        return rows
    }

    fun exec(sql: String, bindArgs: Array<Any?>? = null) {
        if (bindArgs == null) {
            db.execSQL(sql)
        } else {
            db.execSQL(sql, bindArgs)
        }
    }

    private fun Cursor.readRow(): Map<String, Any?> {
        val row = HashMap<String, Any?>()
        for (index in 0 until columnCount) {
            val name = getColumnName(index)
            row[name] = when (getType(index)) {
                Cursor.FIELD_TYPE_NULL -> null
                Cursor.FIELD_TYPE_INTEGER -> getLong(index)
                Cursor.FIELD_TYPE_FLOAT -> getDouble(index)
                Cursor.FIELD_TYPE_BLOB -> getBlob(index)
                else -> getString(index)
            }
        }
        return row
    }

    private fun Map<String, Any?>.text(key: String): String = this[key] as? String ?: ""

    private fun Map<String, Any?>.number(key: String): Int = when (val value = this[key]) {
        is Int -> value
        is Long -> value.toInt()
        else -> 0
    }

    /**
     * Real friends only: chatrooms, official accounts, verified/system accounts and fake contacts are
     * filtered out. Self is deliberately included (its `encryptUsername` is empty, so the userinfo
     * row is what re-admits it) because the hidden list may legitimately contain the own account.
     */
    fun friends(): List<Contact> = query(
        """
        SELECT r.username, r.alias, r.conRemark, r.nickname, r.pyInitial, r.quanPin,
               r.encryptUsername, i.reserved2 AS avatarUrl, r.type
        FROM rcontact r
        LEFT JOIN img_flag i ON r.username = i.username
        WHERE (
                r.encryptUsername != ''
                OR r.username = (SELECT value FROM userinfo WHERE id = 2)
            )
            AND r.verifyFlag = 0
            AND (r.type & 1) != 0
            AND (r.type & 8) = 0
            AND (r.type & 32) = 0
            AND r.username NOT LIKE '%chatroom'
        """.trimIndent()
    ).map { row ->
        Contact(
            wxId = row.text("username"),
            nickname = row.text("nickname"),
            customWxId = row.text("alias"),
            remarkName = row.text("conRemark"),
            avatarUrl = row.text("avatarUrl"),
            encryptedUsername = row.text("encryptUsername"),
            type = row.number("type"),
        )
    }

    data class Contact(
        val wxId: String,
        val nickname: String,
        val customWxId: String,
        val remarkName: String,
        val avatarUrl: String,
        val encryptedUsername: String,
        val type: Int,
    ) {
        val displayName: String
            get() = if (remarkName.isNotBlank()) "$remarkName ($nickname)" else nickname
    }
}
