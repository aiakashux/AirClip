package com.airclip.airclip

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.core.content.FileProvider
import com.airclip.airclip.util.Hash
import java.io.File
import java.nio.ByteBuffer

object ImageClipboard {
    private const val IMAGE_DIRECTORY = "clip_images"
    private const val HASH_SIZE = 256
    private val persistedNamePattern = Regex("[a-f0-9]{64}\\.img")

    fun decode(imageDataBase64: String?) =
        imageDataBase64
            ?.let { runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull() }
            ?.let { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }

    fun decode(context: Context, record: ClipItemRecord) =
        decode(record.imageDataBase64)
            ?: persistedFile(context, record.imageFileName)?.let { BitmapFactory.decodeFile(it.path) }

    fun sizeBytes(context: Context, record: ClipItemRecord): Long? =
        record.file?.size?.takeIf { it >= 0 }
            ?: record.imageDataBase64
                ?.let { runCatching { Base64.decode(it, Base64.DEFAULT).size.toLong() }.getOrNull() }
            ?: persistedFile(context, record.imageFileName)?.length()

    /** Stable across PNG/JPEG/TIFF re-encoding of the same visible image. */
    fun contentHash(imageDataBase64: String?): String? =
        imageDataBase64
            ?.let { runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull() }
            ?.let(::contentHash)

    fun contentHash(context: Context, record: ClipItemRecord): String? =
        record.imageDataBase64?.let(::contentHash)
            ?: persistedFile(context, record.imageFileName)?.let { file ->
                runCatching { contentHash(file.readBytes()) }.getOrNull()
            }

    private fun contentHash(bytes: ByteArray): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = generateSequence(1) { it * 2 }
                .takeWhile { maxOf(width, height) / it > HASH_SIZE }
                .lastOrNull() ?: 1
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val thumbnail = android.graphics.Bitmap.createScaledBitmap(decoded, HASH_SIZE, HASH_SIZE, false)
        val pixels = IntArray(HASH_SIZE * HASH_SIZE)
        thumbnail.getPixels(pixels, 0, HASH_SIZE, 0, 0, HASH_SIZE, HASH_SIZE)
        val buffer = ByteBuffer.allocate(8 + pixels.size * Int.SIZE_BYTES)
        buffer.putInt(width).putInt(height)
        pixels.forEach(buffer::putInt)
        if (thumbnail !== decoded) thumbnail.recycle()
        decoded.recycle()
        return Hash.sha256Hex(buffer.array()).take(16)
    }

    fun persist(context: Context, record: ClipItemRecord): ClipItemRecord {
        if (record.kind != ClipKind.IMAGE.name || record.imageDataBase64 == null) return record
        val bytes = runCatching { Base64.decode(record.imageDataBase64, Base64.DEFAULT) }.getOrNull()
            ?: return record
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return record

        return runCatching {
            val directory = persistedDirectory(context)
            val fileName = "${Hash.sha256Hex(record.messageId)}.img"
            val target = File(directory, fileName)
            val temporary = File(directory, "$fileName.tmp")
            temporary.writeBytes(bytes)
            check(temporary.renameTo(target) || run {
                target.delete()
                temporary.renameTo(target)
            })
            record.copy(imageFileName = fileName)
        }.getOrDefault(record)
    }

    fun withInlineData(context: Context, record: ClipItemRecord): ClipItemRecord? {
        if (record.kind != ClipKind.IMAGE.name) return record
        record.imageDataBase64?.let { encoded ->
            return record.takeIf { encoded.length <= (HistoryTransferPolicy.MAX_INLINE_IMAGE_BYTES * 4 / 3 + 4) }
        }
        val file = persistedFile(context, record.imageFileName) ?: return null
        if (!HistoryTransferPolicy.canInlineImage(file.length())) return null
        val bytes = file.readBytes()
        return record.copy(imageDataBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP))
    }

    fun copy(context: Context, record: ClipItemRecord): Boolean {
        val bytes = record.imageDataBase64
            ?.let { runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull() }
            ?: persistedFile(context, record.imageFileName)?.readBytes()
            ?: return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false

        val directory = File(context.cacheDir, "shared_images").apply { mkdirs() }
        val file = File(directory, "${Hash.sha256Hex(record.messageId)}.png")
        file.writeBytes(bytes)

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.files",
            file,
        )
        val clip = ClipData.newUri(context.contentResolver, record.displayText, uri).apply {
            description.extras = android.os.PersistableBundle().apply {
                putString("airclip_kind", ClipKind.IMAGE.name)
            }
        }
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(clip)
        return true
    }

    fun prunePersisted(context: Context, records: List<ClipItemRecord>) {
        val kept = records.mapNotNullTo(HashSet()) { it.imageFileName }
        persistedDirectory(context).listFiles()?.forEach { file ->
            if (file.name !in kept) file.delete()
        }
    }

    fun clearPersisted(context: Context) {
        persistedDirectory(context).deleteRecursively()
    }

    private fun persistedDirectory(context: Context) =
        File(context.filesDir, IMAGE_DIRECTORY).apply { mkdirs() }

    private fun persistedFile(context: Context, fileName: String?): File? {
        if (fileName == null || !persistedNamePattern.matches(fileName)) return null
        return File(persistedDirectory(context), fileName).takeIf { it.isFile }
    }
}
