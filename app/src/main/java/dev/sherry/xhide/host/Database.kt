package dev.sherry.xhide.host

import android.content.ContentValues
import android.database.Cursor
import android.os.CancellationSignal
import com.tencent.wcdb.database.SQLiteDatabase
import dev.sherrys8.reflekt.reflekt
import dev.sherry.xhide.core.Logger
import dev.sherry.xhide.core.Service
import dev.sherry.xhide.core.hookAfter
import dev.sherry.xhide.core.hookBefore
import dev.sherry.xhide.core.dexClass
import dev.sherry.xhide.core.dexMethod
import java.lang.reflect.Modifier
import java.util.concurrent.CopyOnWriteArrayList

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

    // ── query / insert listeners ────────────────────────────────────────────────────────────
    //
    // The host has two WCDB entry classes and neither delegates to the other, so a statement only
    // ever dispatches once — but a feature that hooks just one of them silently misses whole
    // libraries: Moments reads go through the compat class while global search (FTS) goes through
    // the database class. Both read chokepoints are therefore always installed.

    fun interface QueryListener {
        /**
         * SQL text only: bind arguments can carry the very contact a surface wants to veto (FTS
         * `… WHERE aux_index=?`), which is structurally unreachable here — such surfaces filter at
         * their assembly point instead.
         */
        fun onQuery(sql: String): String?
    }

    fun interface InsertListener {
        fun onInsert(table: String, values: ContentValues)
    }

    private val queryListeners = CopyOnWriteArrayList<QueryListener>()
    private val insertListeners = CopyOnWriteArrayList<InsertListener>()

    fun addQueryListener(listener: QueryListener) {
        queryListeners.add(listener)
    }

    fun removeQueryListener(listener: QueryListener) {
        queryListeners.remove(listener)
    }

    fun addInsertListener(listener: InsertListener) {
        insertListeners.add(listener)
    }

    fun removeInsertListener(listener: InsertListener) {
        insertListeners.remove(listener)
    }

    /** Compat entry: the 2-arg rawQuery delegates into this 3-arg one, so one hook covers it all. */
    private fun hookCompatQuery() {
        com.tencent.wcdb.compat.SQLiteDatabase::class.reflekt()
            .firstMethod {
                name = "rawQuery"
                parameters(String::class, Array<Any>::class, CancellationSignal::class)
            }
            .self.hookBefore {
                if (queryListeners.isEmpty()) return@hookBefore
                val sql = args[0] as? String ?: return@hookBefore
                var currentSql = sql
                queryListeners.forEach { listener ->
                    listener.onQuery(currentSql)?.let { currentSql = it }
                }
                if (currentSql != sql) args[0] = currentSql
            }
    }

    /** Database entry: rawQuery / query / queryWithFactory all funnel into the 5-arg overload. */
    private fun hookCoreQuery() {
        SQLiteDatabase::class.reflekt()
            .firstMethod {
                name = "rawQueryWithFactory"
                parameterCount = 5
            }
            .self.hookBefore {
                if (queryListeners.isEmpty()) return@hookBefore
                val sql = args[1] as? String ?: return@hookBefore
                var currentSql = sql
                queryListeners.forEach { listener ->
                    listener.onQuery(currentSql)?.let { currentSql = it }
                }
                if (currentSql != sql) args[1] = currentSql
            }
    }

    private fun hookInsert() {
        SQLiteDatabase::class.reflekt()
            .firstMethod {
                name = "insertWithOnConflict"
                parameters(String::class, String::class, ContentValues::class, Int::class)
            }
            .self.hookAfter {
                if (insertListeners.isEmpty()) return@hookAfter
                val table = args[0] as? String ?: return@hookAfter
                val values = args[2] as? ContentValues ?: return@hookAfter
                insertListeners.forEach { listener ->
                    runCatching { listener.onInsert(table, values) }
                        .onFailure { Logger.e(TAG, "insert dispatch failed for $table", it) }
                }
            }
    }

    override fun install() {
        methodGetStorage.method.hookAfter {
            if (::db.isInitialized) return@hookAfter
            val storageObj = result ?: return@hookAfter
            initializeDatabase(storageObj)
        }
        hookCompatQuery()
        hookCoreQuery()
        hookInsert()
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

    /**
     * Last-chat timestamps for the picker's newest-first ordering. The time column's name drifts
     * across WeChat builds, so it is discovered via PRAGMA; a miss only costs the ordering, never
     * the friend list.
     */
    fun chatTimes(): Map<String, Long> = runCatching {
        val columns = query("PRAGMA table_info(rconversation)").map { it.text("name") }
        val column = listOf("lastMsgTime", "conTime", "updateTime", "createTime").firstOrNull { it in columns }
            ?: return@runCatching emptyMap<String, Long>()
        query("SELECT username, $column AS t FROM rconversation").associate {
            it.text("username") to (it["t"] as? Long ?: 0L)
        }
    }.getOrElse {
        Logger.w(TAG, "chat time query failed; picker falls back to database order", it)
        emptyMap()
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
