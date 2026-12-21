package com.aegissoft.dolphyx.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class CustomIrSignalRecord(
    val id: String,
    val name: String,
    val protocol: String,
    val address: String,
    val command: String,
    val frequency: Int,
)

/**
 * Local custom IR signal shelf. Not sensitive; protocol data only.
 *
 * A JSON decode failure used to look identical to "nothing saved", so the next save
 * wrote a one-item list over the whole shelf and the user lost every custom signal.
 * A corrupt payload is now copied to a backup key and read as empty, and every write
 * is serialised and de-duplicated.
 */
class CustomIrRepository(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private sealed interface Shelf {
        data object Empty : Shelf
        data class Loaded(val records: List<CustomIrSignalRecord>) : Shelf
        data object Corrupt : Shelf
    }

    fun getAll(): List<CustomIrSignalRecord> {
        val shelf = read()
        return if (shelf is Shelf.Loaded) shelf.records else emptyList()
    }

    /** True when the stored payload could not be decoded and was set aside. */
    fun isCorrupt(): Boolean = read() is Shelf.Corrupt

    fun save(record: CustomIrSignalRecord): List<CustomIrSignalRecord> = synchronized(LOCK) {
        val current = currentRecords()
        val updated = dedupe(current.filterNot { it.id == record.id } + record)
        persist(updated)
        updated
    }

    fun delete(id: String): List<CustomIrSignalRecord> = synchronized(LOCK) {
        val updated = currentRecords().filterNot { it.id == id }
        persist(updated)
        updated
    }

    fun saveAll(records: List<CustomIrSignalRecord>): List<CustomIrSignalRecord> = synchronized(LOCK) {
        if (records.isEmpty()) return currentRecords()
        val updated = dedupe(currentRecords() + records)
        persist(updated)
        updated
    }

    fun newId(): String = UUID.randomUUID().toString()

    private fun currentRecords(): List<CustomIrSignalRecord> {
        val shelf = read()
        return if (shelf is Shelf.Loaded) shelf.records else emptyList()
    }

    private fun read(): Shelf {
        val raw = prefs.getString(KEY_SIGNALS, null) ?: return Shelf.Empty
        if (raw.isBlank()) return Shelf.Empty
        return runCatching {
            Shelf.Loaded(json.decodeFromString<List<CustomIrSignalRecord>>(raw))
        }.getOrElse {
            // Keep the damaged payload so nothing is silently destroyed.
            prefs.edit().putString(KEY_SIGNALS_BACKUP, raw).apply()
            Shelf.Corrupt
        }
    }

    /** Same remote key twice would render two identical rows with different ids. */
    private fun dedupe(records: List<CustomIrSignalRecord>): List<CustomIrSignalRecord> {
        val seenKeys = mutableSetOf<String>()
        val seenIds = mutableSetOf<String>()
        val out = mutableListOf<CustomIrSignalRecord>()
        for (record in records) {
            val key = "${record.name}|${record.protocol}|${record.address}|${record.command}"
            if (!seenKeys.add(key)) continue
            if (!seenIds.add(record.id)) continue
            out += record
        }
        return out
    }

    private fun persist(records: List<CustomIrSignalRecord>) {
        prefs.edit().putString(KEY_SIGNALS, json.encodeToString(records)).apply()
    }

    companion object {
        private val LOCK = Any()
        private const val PREFS_NAME = "dolphyx_custom_ir"
        private const val KEY_SIGNALS = "custom_signals"
        private const val KEY_SIGNALS_BACKUP = "custom_signals_corrupt_backup"
    }
}
