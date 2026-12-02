package com.airclip.airclip

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import kotlin.math.roundToInt

// One DataStore per application — singleton enforced by the delegate.
private val Context.clipHistoryDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "airclip_history")

private val KEY_HISTORY = stringPreferencesKey("history_json")

internal fun shouldAcceptHistoryItem(
    messageId: String,
    fromDeviceId: String,
    timestampMs: Long,
    clearedThroughMs: Long,
    deletedMessageIds: Set<String>,
    deletedSourceTimes: Set<String> = emptySet(),
): Boolean = timestampMs > clearedThroughMs &&
    messageId !in deletedMessageIds &&
    deletedSourceTimes.none { marker ->
        val split = marker.lastIndexOf('|')
        split > 0 && marker.substring(0, split) == fromDeviceId &&
            kotlin.math.abs((marker.substring(split + 1).toLongOrNull() ?: Long.MIN_VALUE).toDouble() - timestampMs.toDouble()) <=
            ClipHistoryStore.RECONCILIATION_WINDOW_MS.toDouble()
    }

object HistoryMutationStore {
    private const val PREFS = "airclip_history_mutations"
    private const val CLEAR_THROUGH = "clear_through_ms"
    private const val DELETED_IDS = "deleted_message_ids"
    private const val DELETED_SOURCE_TIMES = "deleted_source_times"
    private const val MAX_DELETED_IDS = 500

    fun clearThroughMs(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(CLEAR_THROUGH, 0L)

    fun deletedMessageIds(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(DELETED_IDS, emptySet())
            ?.toSet()
            .orEmpty()

    fun deletedSourceTimes(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(DELETED_SOURCE_TIMES, emptySet())
            ?.toSet()
            .orEmpty()

    fun accepts(context: Context, record: ClipItemRecord): Boolean = shouldAcceptHistoryItem(
        record.messageId,
        record.fromDeviceId,
        record.timestampMs,
        clearThroughMs(context),
        deletedMessageIds(context),
        deletedSourceTimes(context),
    )

    @Synchronized
    fun recordDelete(context: Context, messageId: String, fromDeviceId: String, timestampMs: Long) {
        val ids = (deletedMessageIds(context) + messageId).toList().takeLast(MAX_DELETED_IDS).toSet()
        val sourceTimes = (deletedSourceTimes(context) + "$fromDeviceId|$timestampMs")
            .toList().takeLast(MAX_DELETED_IDS).toSet()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(DELETED_IDS, ids)
            .putStringSet(DELETED_SOURCE_TIMES, sourceTimes)
            .apply()
    }

    @Synchronized
    fun recordClear(context: Context, throughMs: Long) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putLong(CLEAR_THROUGH, maxOf(prefs.getLong(CLEAR_THROUGH, 0L), throughMs))
            .remove(DELETED_IDS)
            .remove(DELETED_SOURCE_TIMES)
            .apply()
    }

    fun reset(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

enum class ClipKind {
    URL, COLOR, EMAIL, IMAGE, FILE, TEXT
}

data class FileClipMetadata(
    val id: String,
    val name: String,
    val size: Long,
    val mimeType: String,
    val modifiedAtMs: Long? = null,
    val thumbnailBase64: String? = null,
    val durationMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val artist: String? = null,
    val album: String? = null,
)

fun detectClipKind(text: String): ClipKind {
    val t = text.trim()
    if (t.startsWith("http://") || t.startsWith("https://")) return ClipKind.URL
    if (parseClipboardColor(t) != null) return ClipKind.COLOR
    if (normalizedWebUrl(t) != null) return ClipKind.URL
    val imageExts = listOf("png", "jpg", "jpeg", "gif", "webp", "heic", "heif", "bmp", "tif", "tiff")
    val ext = t.substringAfterLast('.', missingDelimiterValue = "").lowercase()
    if (ext in imageExts || t.startsWith("data:image/")) return ClipKind.IMAGE
    return ClipKind.TEXT
}

private val bareWebDomain = Regex(
    """(?i)^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,24}(?::\d{1,5})?(?:[/?#][^\s]*)?$"""
)
private val fileLikeSuffixes = setOf(
    "pdf", "txt", "csv", "json", "xml", "md", "zip", "rar", "7z", "doc", "docx",
    "xls", "xlsx", "ppt", "pptx", "mp3", "mp4", "mov", "wav", "apk", "dmg",
    "png", "jpg", "jpeg", "gif", "webp", "heic", "heif", "bmp", "tif", "tiff"
)

/** Returns a fetchable URL while leaving the original clipboard text untouched. */
fun normalizedWebUrl(text: String): String? {
    val value = text.trim()
    if (value.startsWith("https://", ignoreCase = true) || value.startsWith("http://", ignoreCase = true)) {
        return value
    }
    if (!bareWebDomain.matches(value)) return null
    val host = value.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
    val suffix = host.substringAfterLast('.').lowercase()
    if (suffix in fileLikeSuffixes) return null
    return "https://$value"
}

internal fun parseClipboardColor(text: String): Long? {
    val value = text.trim()
    parseHexColor(value)?.let { return it }

    val rgb = Regex("""(?i)^rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})(?:\s*,\s*(0|1|0?\.\d+))?\s*\)$""")
        .matchEntire(value)
    if (rgb != null) {
        val channels = rgb.groupValues.drop(1).take(3).map(String::toInt)
        if (channels.any { it !in 0..255 }) return null
        val alpha = rgb.groupValues[4].takeIf(String::isNotEmpty)?.toFloatOrNull() ?: 1f
        if (alpha !in 0f..1f) return null
        return argb((alpha * 255).roundToInt(), channels[0], channels[1], channels[2])
    }

    val hsl = Regex("""(?i)^hsla?\(\s*(-?\d+(?:\.\d+)?)\s*,\s*(\d+(?:\.\d+)?)%\s*,\s*(\d+(?:\.\d+)?)%(?:\s*,\s*(0|1|0?\.\d+))?\s*\)$""")
        .matchEntire(value) ?: return null
    val saturation = hsl.groupValues[2].toFloatOrNull()?.div(100f) ?: return null
    val lightness = hsl.groupValues[3].toFloatOrNull()?.div(100f) ?: return null
    val alpha = hsl.groupValues[4].takeIf(String::isNotEmpty)?.toFloatOrNull() ?: 1f
    if (saturation !in 0f..1f || lightness !in 0f..1f || alpha !in 0f..1f) return null

    val hue = ((hsl.groupValues[1].toFloat() % 360f) + 360f) % 360f
    val chroma = (1f - abs(2f * lightness - 1f)) * saturation
    val x = chroma * (1f - abs((hue / 60f) % 2f - 1f))
    val (r1, g1, b1) = when {
        hue < 60f -> Triple(chroma, x, 0f)
        hue < 120f -> Triple(x, chroma, 0f)
        hue < 180f -> Triple(0f, chroma, x)
        hue < 240f -> Triple(0f, x, chroma)
        hue < 300f -> Triple(x, 0f, chroma)
        else -> Triple(chroma, 0f, x)
    }
    val m = lightness - chroma / 2f
    return argb(
        (alpha * 255).roundToInt(),
        ((r1 + m) * 255).roundToInt(),
        ((g1 + m) * 255).roundToInt(),
        ((b1 + m) * 255).roundToInt(),
    )
}

private fun parseHexColor(text: String): Long? {
    val prefixed = text.startsWith("#") || text.startsWith("0x", ignoreCase = true)
    val hex = when {
        text.startsWith("#") -> text.drop(1)
        text.startsWith("0x", ignoreCase = true) -> text.drop(2)
        else -> text
    }
    if (hex.length !in setOf(3, 4, 6, 8) || hex.any { it.digitToIntOrNull(16) == null }) return null
    if (!prefixed && (hex.length !in setOf(6, 8) || hex.none { it.lowercaseChar() in 'a'..'f' })) return null

    val expanded = if (hex.length <= 4) hex.flatMap { listOf(it, it) }.joinToString("") else hex
    val raw = expanded.toLong(16)
    return if (expanded.length == 6) 0xFF000000L or raw else if (text.startsWith("0x", ignoreCase = true)) {
        raw
    } else {
        val alpha = raw and 0xFF
        (alpha shl 24) or (raw ushr 8)
    }
}

private fun argb(alpha: Int, red: Int, green: Int, blue: Int): Long =
    (alpha.toLong() shl 24) or (red.toLong() shl 16) or (green.toLong() shl 8) or blue.toLong()

/**
 * One persisted clipboard item (received from a peer, or sent locally).
 *
 * [preview] is the first 40 chars of plaintext — UI display only.
 * MUST NOT be passed to any logger.
 */
data class ClipItemRecord(
    val messageId: String,
    val seq: Long,
    val fromDeviceId: String,
    val timestampMs: Long,
    val cipherHash: String,   // sha256 prefix — safe to log
    val preview: String,      // first 40 chars — UI display only; NEVER logged
    val contentText: String? = null, // full plaintext for local clipboard/history actions; NEVER logged
    val kind: String = ClipKind.TEXT.name,
    val imageDataBase64: String? = null,
    val imageFileName: String? = null,
    val file: FileClipMetadata? = null,
    val sourceFilePath: String? = null,
    val downloadedFilePath: String? = null,
    val sourceAppName: String? = null,
    val isSaved: Boolean = false,
) {
    val displayText: String
        get() = contentText ?: preview
}

/**
 * Persists clipboard history across process kills. Unsaved items are bounded by both
 * [MAX_ITEMS] count and the configured history depth; saved items are retained until explicitly removed.
 *
 * All public functions are suspend and safe to call from IO coroutines.
 */
object ClipHistoryStore {
    private val gson     = Gson()
    private val listType = object : TypeToken<List<ClipItemRecord>>() {}.type
    private val mergeMutex = Mutex()

    const val MAX_ITEMS = 500
    internal const val RECONCILIATION_WINDOW_MS = 2_000L
    internal const val MAX_PERSISTED_TEXT_CHARS = 16_384
    internal const val MAX_HISTORY_JSON_CHARS = 16_000_000

    internal fun deduplicate(items: List<ClipItemRecord>): List<ClipItemRecord> {
        val deduplicated = mutableListOf<ClipItemRecord>()
        val byMessageId = HashMap<String, Int>()
        val byContent = HashMap<Pair<String, String>, Int>()
        val fileIndexes = mutableListOf<Int>()

        fun index(record: ClipItemRecord, position: Int) {
            byMessageId[record.messageId] = position
            if (record.kind == ClipKind.FILE.name) fileIndexes += position
            else byContent[record.kind to record.cipherHash] = position
        }

        for (record in items) {
            val existingIndex = byMessageId[record.messageId]
                ?: if (record.kind == ClipKind.FILE.name) {
                    fileIndexes.firstOrNull { deduplicated[it].hasSameContentAs(record) }
                } else {
                    byContent[record.kind to record.cipherHash]
                }
            if (existingIndex == null) {
                index(record, deduplicated.size)
                deduplicated += record
            } else {
                val existing = deduplicated[existingIndex]
                val newest = if (record.timestampMs >= existing.timestampMs) record else existing
                val older = if (newest === record) existing else record
                val merged = newest.copy(
                    isSaved = existing.isSaved || record.isSaved,
                    contentText = newest.contentText ?: older.contentText,
                    imageDataBase64 = newest.imageDataBase64 ?: older.imageDataBase64,
                    imageFileName = newest.imageFileName ?: older.imageFileName,
                    file = newest.file ?: older.file,
                    sourceAppName = newest.sourceAppName ?: older.sourceAppName,
                    sourceFilePath = newest.sourceFilePath ?: older.sourceFilePath,
                    downloadedFilePath = newest.downloadedFilePath ?: older.downloadedFilePath,
                )
                byMessageId.remove(existing.messageId)
                if (existing.kind == ClipKind.FILE.name) fileIndexes.remove(existingIndex)
                else byContent.remove(existing.kind to existing.cipherHash)
                deduplicated[existingIndex] = merged
                index(merged, existingIndex)
            }
        }
        return deduplicated
    }

    private fun ClipItemRecord.hasSameContentAs(other: ClipItemRecord): Boolean {
        if (messageId == other.messageId) return true
        if (kind != other.kind) return false
        return when (kind) {
            ClipKind.FILE.name -> file?.hasSameContentAs(other.file) == true
            else -> cipherHash == other.cipherHash
        }
    }

    private fun FileClipMetadata.hasSameContentAs(other: FileClipMetadata?): Boolean {
        other ?: return false
        if (id == other.id) return true
        if (name != other.name || size != other.size || mimeType != other.mimeType) return false
        return modifiedAtMs == null || other.modifiedAtMs == null || modifiedAtMs == other.modifiedAtMs
    }

    internal fun prepareForStorage(items: List<ClipItemRecord>): List<ClipItemRecord> =
        items.map { record ->
            val trimmedContent = record.contentText?.take(MAX_PERSISTED_TEXT_CHARS)
            record.copy(
                contentText = trimmedContent,
                preview = record.preview.take(120),
                imageDataBase64 = null,
            )
        }

    /**
     * Drop unsaved items older than the configured history depth, sort newest-first by [ClipItemRecord.timestampMs],
     * then cap unsaved items around saved clips. Saved clips can temporarily exceed [MAX_ITEMS].
     */
    private fun prune(
        items: List<ClipItemRecord>,
        now: Long = System.currentTimeMillis()
    ): List<ClipItemRecord> {
        val sorted = items.sortedByDescending { it.timestampMs }
        val saved = sorted.filter { it.isSaved }
        val unsavedSlots = (MAX_ITEMS - saved.size).coerceAtLeast(0)
        val retentionDays = if (Prefs.isInitialized) {
            Prefs.historyRetentionDays[Prefs.historyDepth]
        } else {
            30
        }
        val cutoff = if (retentionDays > 0) {
            now - retentionDays * 24L * 60L * 60L * 1000L
        } else {
            Long.MIN_VALUE
        }
        val unsaved = sorted
            .filter { !it.isSaved && it.timestampMs >= cutoff }
            .take(unsavedSlots)

        return (saved + unsaved).sortedByDescending { it.timestampMs }
    }

    /**
     * Load persisted items from disk, pruned by age and count.
     * Returns empty on first run or after expiry. A corrupt/oversized stored value
     * is reported to the caller without deleting the user's history.
     */
    suspend fun load(context: Context): List<ClipItemRecord> {
        val prefs = context.clipHistoryDataStore.data.firstOrNull() ?: return emptyList()
        val json  = prefs[KEY_HISTORY] ?: return emptyList()
        if (json.length > MAX_HISTORY_JSON_CHARS) {
            throw IllegalStateException("Persisted history exceeds the safe read limit; keeping it intact")
        }
        val raw   = try {
            gson.fromJson<List<ClipItemRecord>>(json, listType) ?: emptyList()
        } catch (error: Exception) {
            throw IllegalStateException("Could not parse persisted history; keeping it intact", error)
        }
        val loaded = try {
            prepareForStorage(prune(deduplicate(raw.mapNotNull(::sanitize).filter {
                HistoryMutationStore.accepts(context, it)
            }.map { record ->
                if (record.kind == ClipKind.IMAGE.name && !record.cipherHash.startsWith("p:")) {
                    ImageClipboard.contentHash(context, record)?.let { hash ->
                        record.copy(cipherHash = "p:$hash")
                    } ?: record
                } else record
            })))
        } catch (error: Exception) {
            throw IllegalStateException("Could not prepare persisted history; keeping it intact", error)
        }
        return loaded
    }

    /**
     * Merge [newItems] into the persisted list:
     *   1. combine existing + new
     *   2. deduplicate matching content globally, keeping the newest copy's
     *      timestamp/identity while preserving locally available data
     *   3. drop unsaved items older than the configured history depth
     *   4. sort by timestampMs descending (newest first)
     *   5. trim unsaved items to [MAX_ITEMS], protecting saved clips
     *
     * Returns the updated list.
     */
    suspend fun merge(context: Context, newItems: List<ClipItemRecord>): List<ClipItemRecord> =
        mergeMutex.withLock {
            val existing = load(context)
            val savedById = existing.associateBy { it.messageId }.mapValues { it.value.isSaved }
            val persistedNewItems = newItems
                .filter { HistoryMutationStore.accepts(context, it) }
                .map { ImageClipboard.persist(context, it) }
            val merged = prepareForStorage(
                prune(
                    deduplicate(existing + persistedNewItems)
                        .map { record ->
                            record.copy(isSaved = savedById[record.messageId] == true || record.isSaved)
                        }
                )
            )
            if (merged == existing) {
                if (persistedNewItems.any { newItem ->
                        newItem.imageFileName != null && existing.none { it.imageFileName == newItem.imageFileName }
                    }) ImageClipboard.prunePersisted(context, existing)
                return@withLock existing
            }
            context.clipHistoryDataStore.edit { prefs ->
                prefs[KEY_HISTORY] = gson.toJson(merged)
            }
            ImageClipboard.prunePersisted(context, merged)
            pruneManagedFiles(context, merged)
            merged
        }

    internal fun <T> backfill(items: List<T>): List<T> =
        items.take(MAX_ITEMS)

    /** Toggle saved state for a single item. */
    suspend fun setSaved(context: Context, messageId: String, saved: Boolean): List<ClipItemRecord> {
        val existing = load(context)
        val updated = existing.map { if (it.messageId == messageId) it.copy(isSaved = saved) else it }
        context.clipHistoryDataStore.edit { prefs ->
            prefs[KEY_HISTORY] = gson.toJson(prune(updated))
        }
        val pruned = prune(updated)
        ImageClipboard.prunePersisted(context, pruned)
        pruneManagedFiles(context, pruned)
        return pruned
    }

    /**
     * Remove a single item by [messageId] from both the persisted store and the returned list.
     * Returns the updated list (empty list if the item was the last one).
     * No-op (returns current list) if the messageId is not found.
     */
    suspend fun remove(context: Context, messageId: String): List<ClipItemRecord> {
        val existing = load(context)
        val updated  = existing.filter { it.messageId != messageId }
        if (updated.size == existing.size) return existing  // nothing changed
        context.clipHistoryDataStore.edit { prefs ->
            if (updated.isEmpty()) prefs.remove(KEY_HISTORY)
            else prefs[KEY_HISTORY] = gson.toJson(updated)
        }
        ImageClipboard.prunePersisted(context, updated)
        pruneManagedFiles(context, updated)
        return updated
    }

    suspend fun clearThrough(context: Context, timestampMs: Long): List<ClipItemRecord> {
        val updated = load(context).filter { it.timestampMs > timestampMs }
        context.clipHistoryDataStore.edit { prefs ->
            if (updated.isEmpty()) prefs.remove(KEY_HISTORY)
            else prefs[KEY_HISTORY] = gson.toJson(updated)
        }
        ImageClipboard.prunePersisted(context, updated)
        pruneManagedFiles(context, updated)
        return updated
    }

    suspend fun pruneToRetention(context: Context, days: Int): List<ClipItemRecord> {
        val existing = load(context)
        if (days <= 0) return existing

        val cutoff = System.currentTimeMillis() - days * 24L * 60L * 60L * 1000L
        val updated = existing.filter { it.isSaved || it.timestampMs >= cutoff }
        context.clipHistoryDataStore.edit { prefs ->
            if (updated.isEmpty()) prefs.remove(KEY_HISTORY)
            else prefs[KEY_HISTORY] = gson.toJson(updated)
        }
        ImageClipboard.prunePersisted(context, updated)
        pruneManagedFiles(context, updated)
        return updated
    }

    /** Clear persisted history from disk (called on logout or device session reset). */
    suspend fun clear(context: Context) {
        context.clipHistoryDataStore.edit { it.remove(KEY_HISTORY) }
        ImageClipboard.clearPersisted(context)
        pruneManagedFiles(context, emptyList())
    }

    private fun pruneManagedFiles(context: Context, retained: List<ClipItemRecord>) {
        val sourcePaths = retained.mapNotNull { it.sourceFilePath }.toSet()
        java.io.File(context.filesDir, "shared-file-sources").listFiles()?.forEach { file ->
            if (file.isFile && file.absolutePath !in sourcePaths) file.delete()
        }
        val ids = retained.mapNotNull { it.file?.id }.toSet()
        java.io.File(context.filesDir, "downloaded-files").listFiles()?.forEach { file ->
            if (file.isFile && ids.none { id -> file.name == id || file.name.startsWith("$id.") }) file.delete()
        }
    }

    private fun sanitize(record: ClipItemRecord): ClipItemRecord? = runCatching {
        val messageId = record.messageId.takeIf { it.isNotBlank() } ?: return null
        val fromDeviceId = record.fromDeviceId.takeIf { it.isNotBlank() } ?: "unknown"
        val timestampMs = record.timestampMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        val preview = record.preview
        val kind = runCatching { ClipKind.valueOf(record.kind) }
            .getOrElse { detectClipKind(record.displayText) }
        record.copy(
            messageId = messageId,
            fromDeviceId = fromDeviceId,
            timestampMs = timestampMs,
            preview = preview,
            contentText = record.contentText,
            kind = kind.name,
            cipherHash = record.cipherHash.takeIf { it.isNotBlank() } ?: record.displayText.hashCode().toString(),
        )
    }.getOrNull()
}
