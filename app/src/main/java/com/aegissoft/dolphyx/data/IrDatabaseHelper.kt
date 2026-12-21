package com.aegissoft.dolphyx.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.aegissoft.dolphyx.core.config.DolphyXConfig
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

data class IrRemoteSummary(
    val id: Long,
    val category: String,
    val brand: String,
    val model: String,
    val source: String,
    val signalCount: Int,
)

data class IrSignal(
    val id: Long,
    val remoteId: Long,
    val name: String,
    val sigType: String,
    val protocol: String?,
    val address: String?,
    val command: String?,
    val frequency: Int?,
    val dutyCycle: Double?,
    val rawData: String?,
)

class IrDatabaseHelper(context: Context) {

    private val appContext = context.applicationContext
    private val dbLock = Any()

    @Volatile
    private var database: SQLiteDatabase? = null

    private fun ensureDatabase(): SQLiteDatabase {
        database?.let { existing ->
            if (existing.isOpen) return existing
        }
        synchronized(dbLock) {
            database?.let { existing ->
                if (existing.isOpen) return existing
            }
            val dbFile = appContext.getDatabasePath(DB_NAME)
            dbFile.parentFile?.let { parent ->
                if (!parent.exists()) parent.mkdirs()
            }
            val expectedAssetLength = readAssetLengthOrNull(DB_NAME)
            val needsCopy = !dbFile.exists() ||
                dbFile.length() == 0L ||
                (expectedAssetLength != null && expectedAssetLength > 0L && dbFile.length() != expectedAssetLength)

            if (needsCopy) {
                copyAssetDatabase(DB_NAME, dbFile)
            }
            val opened = SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY,
            )
            database = opened
            return opened
        }
    }

    private fun readAssetLengthOrNull(assetName: String): Long? {
        return try {
            appContext.assets.openFd(assetName).use { afd ->
                afd.length
            }
        } catch (e: IOException) {
            Log.d(TAG, "Asset $assetName is compressed or fd unavailable: ${e.message}")
            null
        }
    }

    private fun copyAssetDatabase(assetName: String, target: File) {
        val tempFile = File(target.parentFile, "$assetName.tmp")
        appContext.assets.open(assetName).use { input ->
            FileOutputStream(tempFile).use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
                output.fd.sync()
            }
        }
        // A stale journal/WAL from the previous file would be replayed against the
        // new database, so the sidecars go first — after the copy is safely on disk.
        sidecarFiles(target).forEach { sidecar ->
            if (sidecar.exists() && !sidecar.delete()) {
                Log.w(TAG, "Failed to remove stale sidecar ${sidecar.name}")
            }
        }
        if (!tempFile.renameTo(target)) {
            tempFile.copyTo(target, overwrite = true)
            tempFile.delete()
        }
    }

    private fun sidecarFiles(target: File): List<File> = listOf(
        File("${target.absolutePath}-journal"),
        File("${target.absolutePath}-wal"),
        File("${target.absolutePath}-shm"),
    )

    /**
     * Runs [block] under the same lock that [close] takes, so a query can never hit
     * an already-closed SQLiteDatabase. The DB is a small read-only asset, so
     * serialising readers costs nothing compared to the crash it prevents.
     */
    private inline fun <T> withDatabase(block: (SQLiteDatabase) -> T): T = synchronized(dbLock) {
        block(ensureDatabase())
    }

    fun getStats(): Pair<Int, Int> = withDatabase { db ->
        val remotesCount = db.rawQuery("SELECT COUNT(*) FROM remotes", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        val signalsCount = db.rawQuery("SELECT COUNT(*) FROM signals", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        remotesCount to signalsCount
    }

    fun getCategories(): List<String> = withDatabase { db ->
        val result = mutableListOf<String>()
        db.rawQuery(
            "SELECT DISTINCT category FROM remotes " +
                "WHERE lower(category) NOT LIKE '%jammer%' " +
                "AND category NOT LIKE '%глушилк%' " +
                "ORDER BY category COLLATE NOCASE ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                result.add(c.getString(0))
            }
        }
        result
    }

    fun getBrands(category: String? = null, query: String = ""): List<String> = withDatabase { db ->
        val conditions = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (!category.isNullOrBlank()) {
            conditions.add("category = ?")
            args.add(category.trim())
        }
        val trimmedQuery = query.trim()
        if (trimmedQuery.isNotEmpty()) {
            conditions.add("brand LIKE ? COLLATE NOCASE")
            args.add("%$trimmedQuery%")
        }
        val where = if (conditions.isEmpty()) "" else "WHERE ${conditions.joinToString(" AND ")}"
        val sql = "SELECT DISTINCT brand FROM remotes $where ORDER BY brand COLLATE NOCASE ASC"
        val result = mutableListOf<String>()
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                result.add(c.getString(0))
            }
        }
        result
    }

    fun getRemotes(brand: String, category: String? = null, query: String = ""): List<IrRemoteSummary> = withDatabase { db ->
        val conditions = mutableListOf("brand = ?")
        val args = mutableListOf(brand)
        if (!category.isNullOrBlank()) {
            conditions.add("category = ?")
            args.add(category.trim())
        }
        val trimmedQuery = query.trim()
        if (trimmedQuery.isNotEmpty()) {
            conditions.add("model LIKE ? COLLATE NOCASE")
            args.add("%$trimmedQuery%")
        }
        val sql = """
            SELECT id, category, brand, model, source, signal_count
            FROM remotes
            WHERE ${conditions.joinToString(" AND ")}
            ORDER BY model COLLATE NOCASE ASC
        """.trimIndent()
        val result = mutableListOf<IrRemoteSummary>()
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                result.add(
                    IrRemoteSummary(
                        id = c.getLong(0),
                        category = c.getString(1),
                        brand = c.getString(2),
                        model = c.getString(3),
                        source = c.getString(4),
                        signalCount = c.getInt(5),
                    ),
                )
            }
        }
        result
    }

    fun getSignals(remoteId: Long): List<IrSignal> = withDatabase { db ->
        val sql = """
            SELECT id, remote_id, name, sig_type, protocol, address, command, frequency, duty_cycle, raw_data
            FROM signals
            WHERE remote_id = ?
            ORDER BY id ASC
        """.trimIndent()
        val result = mutableListOf<IrSignal>()
        db.rawQuery(sql, arrayOf(remoteId.toString())).use { c ->
            while (c.moveToNext()) {
                result.add(readSignal(c))
            }
        }
        result
    }

    /**
     * SQLite bound-variable limits are 999 on older builds, so a favourites set with
     * more rows than that is split into chunks instead of failing the whole query.
     */
    fun getSignalsByIds(ids: Set<Long>): List<IrSignal> {
        if (ids.isEmpty()) return emptyList()
        val result = mutableListOf<IrSignal>()
        ids.chunked(MAX_SQL_VARIABLES).forEach { chunk ->
            result += withDatabase { db ->
                val placeholders = chunk.joinToString(",") { "?" }
                val sql = """
                    SELECT id, remote_id, name, sig_type, protocol, address, command, frequency, duty_cycle, raw_data
                    FROM signals
                    WHERE id IN ($placeholders)
                    ORDER BY name COLLATE NOCASE ASC
                """.trimIndent()
                val rows = mutableListOf<IrSignal>()
                db.rawQuery(sql, chunk.map { it.toString() }.toTypedArray()).use { c ->
                    while (c.moveToNext()) {
                        rows.add(readSignal(c))
                    }
                }
                rows
            }
        }
        return result.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    fun getFirstRemoteWithSignal(category: String, signalNameLike: String): Pair<IrRemoteSummary, List<IrSignal>>? =
        withDatabase { db ->
            val sql = """
                SELECT r.id, r.category, r.brand, r.model, r.source, r.signal_count
                FROM remotes r
                JOIN signals s ON s.remote_id = r.id
                WHERE r.category = ? AND lower(s.name) LIKE ?
                ORDER BY r.brand COLLATE NOCASE ASC, r.model COLLATE NOCASE ASC
                LIMIT 1
            """.trimIndent()
            val remote = db.rawQuery(sql, arrayOf(category, "%${signalNameLike.lowercase()}%")).use { c ->
                if (!c.moveToFirst()) return@withDatabase null
                IrRemoteSummary(
                    id = c.getLong(0),
                    category = c.getString(1),
                    brand = c.getString(2),
                    model = c.getString(3),
                    source = c.getString(4),
                    signalCount = c.getInt(5),
                )
            }
            remote to getSignals(remote.id)
        }

    private fun readSignal(c: android.database.Cursor): IrSignal {
        return IrSignal(
            id = c.getLong(0),
            remoteId = c.getLong(1),
            name = c.getString(2),
            sigType = c.getString(3),
            protocol = if (c.isNull(4)) null else c.getString(4),
            address = if (c.isNull(5)) null else c.getString(5),
            command = if (c.isNull(6)) null else c.getString(6),
            frequency = if (c.isNull(7)) null else c.getInt(7),
            dutyCycle = if (c.isNull(8)) null else c.getDouble(8),
            rawData = if (c.isNull(9)) null else c.getString(9),
        )
    }

    fun close() {
        synchronized(dbLock) {
            database?.close()
            database = null
        }
    }

    companion object {
        private const val TAG = "IrDatabaseHelper"
        private const val MAX_SQL_VARIABLES = 900
        private val DB_NAME: String = DolphyXConfig.irdbAssetName
    }
}
