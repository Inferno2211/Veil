package app.secureshare.platform

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import app.secureshare.crypto.atomicWrite
import app.secureshare.crypto.toHex
import java.io.File
import java.security.SecureRandom

/**
 * App-private directory of *encrypted* files waiting to be picked up by the share target.
 * Exposed only through a non-exported FileProvider with per-intent read grants. Files are not
 * deleted when the chooser returns (the receiving app may read asynchronously); instead they
 * expire after [RETENTION_MS] and are cleaned on launch, or by "Clear outbox now".
 */
class Outbox(private val context: Context) {
    private val dir = File(context.filesDir, "outbox")

    fun write(ciphertext: ByteArray): File {
        val name = "secure-" + ByteArray(8).also { SecureRandom().nextBytes(it) }.toHex().lowercase() + ".ssenc"
        val f = File(dir, name)
        atomicWrite(f, ciphertext)
        return f
    }

    fun uriFor(f: File): Uri = FileProvider.getUriForFile(context, AUTHORITY, f)

    fun count(): Int = dir.listFiles()?.count { it.isFile } ?: 0

    fun cleanup(now: Long = System.currentTimeMillis()) {
        dir.listFiles()?.forEach { if (it.isFile && (now - it.lastModified() > RETENTION_MS || it.name.contains(".tmp-"))) it.delete() }
    }

    fun clearAll() { dir.listFiles()?.forEach { it.delete() } }

    fun delete(files: List<File>) = files.forEach { it.delete() }

    companion object {
        const val AUTHORITY = "app.secureshare.outbox"
        const val RETENTION_MS = 24L * 60 * 60 * 1000
        const val MIME = "application/octet-stream"
    }
}

object ShareIntents {
    /** Generic Android chooser for encrypted files. Never contains original URIs. */
    fun encryptedFiles(uris: List<Uri>): Intent {
        require(uris.isNotEmpty())
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        send.type = Outbox.MIME
        val clip = ClipData.newRawUri(null, uris[0])
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        send.clipData = clip
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, "Send encrypted file").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun publicIdentityText(text: String): Intent =
        Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share public identity")
}
