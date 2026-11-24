package app.secureshare.crypto

import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.TinkProtoKeysetFormat
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException

class IdentityCorruptException : Exception("identity file corrupt")

/** Platform hooks so the store can be unit-tested with a fake wrapping key. */
interface WrappingKeys {
    fun generate(alias: String, requireAuth: Boolean)
    fun aead(alias: String): Aead
    fun delete(alias: String)
}

object AndroidWrappingKeys : WrappingKeys {
    override fun generate(alias: String, requireAuth: Boolean) = KeystoreAead.generate(alias, requireAuth)
    override fun aead(alias: String): Aead = KeystoreAead(alias)
    override fun delete(alias: String) = KeystoreAead.delete(alias)
}

/**
 * Protected identity storage (docs/WIRE_FORMAT.md section 4). Private Tink keysets are encrypted
 * with a Keystore AES-GCM key, each with distinct associated data, and written atomically
 * (write temp + fsync + rename). Never regenerates an identity implicitly.
 */
class IdentityStore(private val dir: File, private val keys: WrappingKeys) {
    private val file = File(dir, "identity.bin")

    fun exists(): Boolean = file.isFile

    class Header(val requireAuth: Boolean, val alias: String)

    /** Reads the cleartext header (no Keystore access). */
    fun header(): Header {
        val bytes = try { file.readBytes() } catch (e: IOException) { throw IdentityCorruptException() }
        return parse(bytes).first
    }

    /** Create a brand-new identity. Throws if one already exists. May throw [NeedsAuthException]. */
    fun create(requireAuth: Boolean): PrivateIdentity {
        check(!exists()) { "identity already exists" }
        val id = PrivateIdentity.generate()
        writeWithNewKey(id, requireAuth)
        return id
    }

    /** Re-encrypt the unlocked identity under a new wrapping key (e.g. to toggle device-lock protection). */
    fun rewrap(id: PrivateIdentity, requireAuth: Boolean) {
        val old = if (exists()) header().alias else null
        writeWithNewKey(id, requireAuth)
        if (old != null) keys.delete(old)
    }

    private fun writeWithNewKey(id: PrivateIdentity, requireAuth: Boolean) {
        Suite1.register()
        val alias = "secureshare_wrap_" + randomBytes(8).toHex().lowercase()
        keys.generate(alias, requireAuth)
        try {
            val aead = keys.aead(alias)
            val blobs = listOf(
                TinkProtoKeysetFormat.serializeEncryptedKeyset(id.hpkeKeyset, aead, AD_HPKE, RegistryConfiguration.get()),
                TinkProtoKeysetFormat.serializeEncryptedKeyset(id.signKeyset, aead, AD_SIG, RegistryConfiguration.get()),
                TinkProtoKeysetFormat.serializeEncryptedKeyset(id.dataKeyset, aead, AD_DATA, RegistryConfiguration.get()),
            )
            val aliasBytes = alias.toByteArray(Charsets.US_ASCII)
            val w = ByteWriter(4096).bytes(MAGIC).u8(VERSION).u8(if (requireAuth) 1 else 0)
                .u8(aliasBytes.size).bytes(aliasBytes)
            blobs.forEach { w.u32(it.size.toLong()).bytes(it) }
            atomicWrite(file, w.toByteArray())
        } catch (e: Exception) {
            keys.delete(alias)
            throw e
        }
    }

    /** Unwrap the identity. Throws [NeedsAuthException], [KeyInvalidatedException] or [IdentityCorruptException]. */
    fun load(): PrivateIdentity {
        Suite1.register() // key managers must exist before parsing keysets in a fresh process
        val bytes = try { file.readBytes() } catch (e: IOException) { throw IdentityCorruptException() }
        val (h, blobs) = parse(bytes)
        val aead = keys.aead(h.alias)
        try {
            val handles: List<KeysetHandle> = listOf(AD_HPKE, AD_SIG, AD_DATA).mapIndexed { i, ad ->
                TinkProtoKeysetFormat.parseEncryptedKeyset(blobs[i], aead, ad, RegistryConfiguration.get())
            }
            return PrivateIdentity(handles[0], handles[1], handles[2])
        } catch (e: NeedsAuthException) {
            throw e
        } catch (e: KeyInvalidatedException) {
            throw e
        } catch (e: GeneralSecurityException) {
            // Tink may wrap the Keystore exception; inspect the cause chain.
            var c: Throwable? = e.cause
            while (c != null) {
                if (c is NeedsAuthException) throw c
                if (c is KeyInvalidatedException) throw c
                c = c.cause
            }
            throw IdentityCorruptException()
        } catch (e: IllegalArgumentException) {
            throw IdentityCorruptException()
        }
    }

    /** Irreversibly delete the identity and its wrapping key. */
    fun destroy() {
        val alias = try { header().alias } catch (_: Exception) { null }
        file.delete()
        alias?.let { keys.delete(it) }
    }

    private fun parse(bytes: ByteArray): Pair<Header, List<ByteArray>> = try {
        val r = ByteReader(bytes)
        if (!r.bytes(4).contentEquals(MAGIC) || r.u8() != VERSION) throw IdentityCorruptException()
        val flags = r.u8()
        if (flags !in 0..1) throw IdentityCorruptException()
        val alias = String(r.bytes(r.u8()), Charsets.US_ASCII)
        val blobs = List(3) {
            val n = r.u32()
            if (n > 64 * 1024) throw IdentityCorruptException()
            r.bytes(n.toInt())
        }
        r.expectEnd()
        Header(flags == 1, alias) to blobs
    } catch (e: FormatException) {
        throw IdentityCorruptException()
    }

    companion object {
        private val MAGIC = "SSPK".toByteArray(Charsets.US_ASCII)
        private const val VERSION = 1
        private val AD_HPKE = "secureshare/identity/hpke/v1".toByteArray()
        private val AD_SIG = "secureshare/identity/sig/v1".toByteArray()
        private val AD_DATA = "secureshare/identity/data/v1".toByteArray()
    }
}

/** Write to a temp file in the same directory, fsync, then atomically rename over the target. */
fun atomicWrite(target: File, data: ByteArray) {
    target.parentFile?.mkdirs()
    val tmp = File(target.parentFile, target.name + ".tmp-" + randomBytes(4).toHex())
    try {
        java.io.FileOutputStream(tmp).use { out ->
            out.write(data)
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            // renameTo over an existing file works on Android/Linux; this path is for exotic filesystems.
            java.nio.file.Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        if (tmp.exists()) tmp.delete()
    }
}
