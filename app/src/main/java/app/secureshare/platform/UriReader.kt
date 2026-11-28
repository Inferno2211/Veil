package app.secureshare.platform

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException

/** Something to encrypt: a content URI, or [inMemory] plaintext made inside Veil (note, camera photo). */
class InputInfo(val uri: Uri?, val displayName: String, val size: Long?, val mime: String?, val inMemory: ByteArray? = null)

sealed class ReadError(message: String) : Exception(message) {
    class Unsupported : ReadError("Unsupported source. Only files shared by other apps (content://) can be opened.")
    class TooLarge(val limit: Long) : ReadError("File is larger than the ${limit / (1024 * 1024)} MiB limit.")
    class Unavailable : ReadError("The file could not be read. It may have been deleted, is only in the cloud, or access expired.")
}

/**
 * Reads untrusted content URIs. Only the content scheme is accepted (no file paths). Reads are
 * bounded: at most limit+1 bytes are ever buffered.
 */
class UriReader(private val context: Context) {
    private val resolver get() = context.contentResolver

    fun requireContent(uri: Uri) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrEmpty()) throw ReadError.Unsupported()
    }

    fun info(uri: Uri): InputInfo {
        requireContent(uri)
        var name: String? = null
        var size: Long? = null
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si).takeIf { it >= 0 }
                }
            }
        } catch (e: Exception) {
            // Missing/broken providers: fall back to unknown metadata.
        }
        val mime = try { resolver.getType(uri) } catch (e: Exception) { null }
        return InputInfo(uri, name?.takeIf { it.isNotBlank() } ?: "file", size, mime)
    }

    fun readBounded(uri: Uri, limit: Long): ByteArray {
        requireContent(uri)
        try {
            val input = resolver.openInputStream(uri) ?: throw ReadError.Unavailable()
            input.use { s ->
                val out = ByteArrayOutputStream(minOf(limit, 1L shl 20).toInt())
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > limit) throw ReadError.TooLarge(limit)
                    out.write(buf, 0, n)
                }
                return out.toByteArray()
            }
        } catch (e: ReadError) {
            throw e
        } catch (e: FileNotFoundException) {
            throw ReadError.Unavailable()
        } catch (e: SecurityException) {
            throw ReadError.Unavailable()
        } catch (e: IOException) {
            throw ReadError.Unavailable()
        } catch (e: IllegalArgumentException) {
            throw ReadError.Unavailable()
        }
    }

    fun readPrefix(uri: Uri, n: Int): ByteArray? = try {
        requireContent(uri)
        resolver.openInputStream(uri)?.use { s ->
            val buf = ByteArray(n)
            var off = 0
            while (off < n) {
                val r = s.read(buf, off, n - off)
                if (r < 0) break
                off += r
            }
            buf.copyOf(off)
        }
    } catch (e: Exception) {
        null
    }
}
