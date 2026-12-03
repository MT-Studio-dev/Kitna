package app.kitna.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import app.kitna.core.ReceiptPhoto
import app.kitna.core.newId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import kotlinx.coroutines.NonCancellable

/** Photos are copied into app-private storage; the original picker URI is never needed again. */
class ReceiptStore(context: Context) {
    private val app = context.applicationContext
    private val directory = File(app.filesDir, "receipts")

    fun fileFor(photo: ReceiptPhoto): File = fileForId(photo.id)

    internal fun fileForId(id: String): File {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,100}"))) { "Invalid receipt identifier." }
        val file = File(directory, "$id.jpg")
        check(file.canonicalFile.parentFile == directory.canonicalFile) { "Invalid receipt path." }
        return file
    }

    private fun draftDirectory(draftId: String): File {
        require(draftId.matches(Regex("[a-zA-Z0-9_-]{1,100}")))
        return File(app.cacheDir, "receipt-draft-$draftId")
    }

    internal fun previewFile(photo: ReceiptPhoto, draftId: String?): File {
        val saved = fileFor(photo)
        return draftId?.let { File(draftDirectory(it), saved.name) }?.takeIf { it.isFile } ?: saved
    }

    suspend fun discardDraft(draftId: String) = withContext(Dispatchers.IO + NonCancellable) { withFileLock {
        clearDraft(draftId)
    } }

    private fun clearDraft(draftId: String) {
        val folder = draftDirectory(draftId)
        folder.listFiles().orEmpty().forEach { it.delete() }
        folder.delete()
    }

    internal suspend fun saveDraft(draftId: String, newPhotos: List<ReceiptPhoto>, save: suspend () -> Unit) =
        withContext(Dispatchers.IO + NonCancellable) { withFileLock {
            val installed = mutableListOf<File>()
            try {
                newPhotos.forEach { photo ->
                    val file = previewFile(photo, draftId)
                    if (file == fileFor(photo)) verify(photo)
                    else if (install(photo, file)) installed += fileFor(photo)
                }
                save()
            } catch (failure: Throwable) {
                installed.forEach { it.delete() }
                throw failure
            }
            clearDraft(draftId)
        } }

    suspend fun importPhoto(uri: Uri, draftId: String? = null): ReceiptPhoto = withContext(Dispatchers.IO) { withFileLock {
        val source = File.createTempFile("kitna-photo-", ".source", app.cacheDir)
        try {
            app.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(source).use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_SOURCE_BYTES) { "Choose a receipt photo smaller than 20 MB." }
                        output.write(buffer, 0, count)
                    }
                }
            } ?: throw IllegalArgumentException("Could not open that receipt photo.")
            val orientation = runCatching { ExifInterface(source.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(source.path, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "That file is not a supported image." }
            val options = BitmapFactory.Options().apply { inSampleSize = 1 }
            while (bounds.outWidth / options.inSampleSize > MAX_EDGE || bounds.outHeight / options.inSampleSize > MAX_EDGE) {
                options.inSampleSize = maxOf(1, options.inSampleSize * 2)
            }
            // BitmapFactory's default sample size is 1 on Android; enforce it explicitly.
            options.inSampleSize = maxOf(1, options.inSampleSize)
            val decoded = BitmapFactory.decodeFile(source.path, options) ?: throw IllegalArgumentException("Could not decode that photo. Try a JPEG or PNG image.")
            val scale = minOf(1f, MAX_EDGE.toFloat() / maxOf(decoded.width, decoded.height))
            var bitmap = if (scale < 1f) Bitmap.createScaledBitmap(decoded, maxOf(1, (decoded.width * scale).toInt()), maxOf(1, (decoded.height * scale).toInt()), true) else decoded
            if (bitmap !== decoded) decoded.recycle()
            val matrix = Matrix().apply {
                when (orientation) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                    ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(270f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
                }
            }
            if (!matrix.isIdentity) {
                val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                if (rotated !== bitmap) { bitmap.recycle(); bitmap = rotated }
            }
            // JPEG has no alpha channel. Receipts supplied as transparent PNGs
            // need paper-white behind their ink rather than a black background.
            if (bitmap.hasAlpha()) {
                val opaque = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                Canvas(opaque).apply { drawColor(Color.WHITE); drawBitmap(bitmap, 0f, 0f, null) }
                bitmap.recycle()
                bitmap = opaque
            }
            val id = newId()
            val target = draftId?.let(::draftDirectory) ?: directory
            check(target.isDirectory || target.mkdirs()) { "Could not create private receipt storage." }
            val destination = File(target, "$id.jpg")
            val pending = File(target, "$id.pending")
            try {
                FileOutputStream(pending).use { output ->
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output)) { "Could not save this photo." }
                    output.flush(); output.fd.sync()
                }
                require(pending.length() in 1..MAX_PHOTO_BYTES) { "This photo is too detailed. Choose a smaller image." }
                check(pending.renameTo(destination)) { "Could not finish saving this receipt." }
                ReceiptPhoto(id, displayName(uri), "image/jpeg", destination.length(), sha256(destination))
            } finally {
                bitmap.recycle()
                if (pending.exists()) pending.delete()
            }
        } finally { source.delete() }
    } }

    private fun displayName(uri: Uri): String = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()?.filter { !it.isISOControl() }?.take(200)?.takeIf { it.isNotBlank() } ?: "Receipt photo"

    internal fun verify(photo: ReceiptPhoto, file: File = fileFor(photo)) {
        require(photo.mimeType == "image/jpeg" && photo.sizeBytes in 1..MAX_PHOTO_BYTES && photo.sha256.matches(Regex("[a-f0-9]{64}"))) { "Invalid receipt metadata." }
        require(file.isFile && file.length() == photo.sizeBytes) { "A receipt photo is missing or incomplete. Use a complete ZIP backup to restore it." }
        require(sha256(file) == photo.sha256) { "A receipt photo failed its integrity check." }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        require(bounds.outMimeType == "image/jpeg" && bounds.outWidth in 1..MAX_EDGE && bounds.outHeight in 1..MAX_EDGE) { "A receipt photo has invalid image dimensions." }
        val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 4 })
        requireNotNull(decoded) { "A receipt photo cannot be decoded." }
        decoded.recycle()
    }

    private data class VerifiedFile(val photo: ReceiptPhoto, val modified: FileTime, val key: Any?)
    private val verified = android.util.LruCache<String, VerifiedFile>(2000)

    /** Called under the receipt lock. Backups always verify the complete bytes. */
    internal fun verifiedForSync(photo: ReceiptPhoto): Boolean {
        val file = fileFor(photo)
        if (!file.isFile) return false
        val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
        if (attrs.size() != photo.sizeBytes) return false
        val stamp = VerifiedFile(photo, attrs.lastModifiedTime(), attrs.fileKey())
        if (verified.get(photo.id) == stamp) return true
        return try {
            verify(photo, file)
            verified.put(photo.id, stamp)
            true
        } catch (_: IllegalArgumentException) { false }
    }

    internal fun install(photo: ReceiptPhoto, source: File, repair: Boolean = false): Boolean {
        verify(photo, source)
        check(directory.isDirectory || directory.mkdirs()) { "Could not create receipt storage." }
        val destination = fileFor(photo)
        val existed = destination.exists()
        if (existed && !repair) {
            verify(photo, destination)
            return false
        }
        val pending = File(directory, "${photo.id}.pending")
        try {
            source.inputStream().use { input -> FileOutputStream(pending).use { output -> input.copyTo(output); output.flush(); output.fd.sync() } }
            Files.move(pending.toPath(), destination.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            verified.remove(photo.id)
            return !existed
        } finally { if (pending.exists()) pending.delete() }
    }

    /** Erase saved receipts and any editor copies left in the private cache. */
    internal fun clearPrivatePhotos() {
        verified.evictAll()
        app.cacheDir.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("receipt-draft-") }
            .forEach { folder -> clearDraft(folder.name.removePrefix("receipt-draft-")) }
        directory.listFiles().orEmpty().forEach { file ->
            check(file.isFile && file.canonicalFile.parentFile == directory.canonicalFile && file.delete()) { "Could not erase a receipt photo. Please retry erasing local data." }
        }
        check(!directory.exists() || directory.delete()) { "Could not erase private receipt storage." }
    }

    companion object {
        private val fileMutex = Mutex()
        internal suspend fun <T> withFileLock(block: suspend () -> T): T = fileMutex.withLock { block() }
        const val MAX_EDGE = 1600
        const val MAX_PHOTO_BYTES = 2L * 1024 * 1024
        const val MAX_SOURCE_BYTES = 20L * 1024 * 1024
        internal fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input -> val buffer = ByteArray(8192); while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) } }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
