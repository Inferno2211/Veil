package app.secureshare.crypto

import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.PublicKeyVerify
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.hybrid.HpkePublicKey
import com.google.crypto.tink.signature.Ed25519PublicKey
import com.google.crypto.tink.util.Bytes
import java.security.GeneralSecurityException
import java.util.Base64

/**
 * Public half of an identity: X25519 (HPKE) + Ed25519 keys in the canonical 70-byte encoding
 * defined in docs/WIRE_FORMAT.md section 2. Contains no private material by construction.
 */
class PublicIdentity private constructor(private val bytes: ByteArray) {
    val encoded: ByteArray get() = bytes.copyOf()
    val encPublicKey: ByteArray get() = bytes.copyOfRange(6, 38)
    val sigPublicKey: ByteArray get() = bytes.copyOfRange(38, 70)
    val fingerprint: ByteArray = sha256(bytes)
    val id: ByteArray get() = fingerprint.copyOfRange(0, ID_LEN)

    fun toText(): String = TEXT_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** 16 groups of 4 hex digits. */
    fun fingerprintGroups(): List<String> = fingerprint.toHex().chunked(4)

    fun hybridEncrypt(): HybridEncrypt {
        Suite1.register()
        val key = HpkePublicKey.create(Suite1.hpke, Bytes.copyFrom(encPublicKey), null)
        return KeysetHandle.newBuilder()
            .addEntry(KeysetHandle.importKey(key).withRandomId().makePrimary()).build()
            .getPrimitive(RegistryConfiguration.get(), HybridEncrypt::class.java)
    }

    fun verifier(): PublicKeyVerify {
        Suite1.register()
        val key = Ed25519PublicKey.create(Bytes.copyFrom(sigPublicKey))
        return KeysetHandle.newBuilder()
            .addEntry(KeysetHandle.importKey(key).withRandomId().makePrimary()).build()
            .getPrimitive(RegistryConfiguration.get(), PublicKeyVerify::class.java)
    }

    override fun equals(other: Any?) = other is PublicIdentity && other.bytes.contentEquals(bytes)
    override fun hashCode() = bytes.contentHashCode()

    companion object {
        const val LENGTH = 70
        const val ID_LEN = 16
        const val TEXT_PREFIX = "secureshare-id:v1:"
        private val MAGIC = byteArrayOf(0x53, 0x53, 0x49, 0x44) // "SSID"
        private const val VERSION = 0x01

        fun fromKeys(encPub: ByteArray, sigPub: ByteArray): PublicIdentity {
            require(encPub.size == Suite1.X25519_PUBLIC_LEN && sigPub.size == Suite1.ED25519_PUBLIC_LEN)
            val enc = ByteWriter(LENGTH).bytes(MAGIC).u8(VERSION).u8(Suite1.ID).bytes(encPub).bytes(sigPub)
            return PublicIdentity(enc.toByteArray())
        }

        /** Strict structural parse; does not validate keys. Use [importValidated] for untrusted input. */
        fun decode(bytes: ByteArray): PublicIdentity {
            if (bytes.size != LENGTH) throw FormatException("identity length")
            val r = ByteReader(bytes)
            if (!r.bytes(4).contentEquals(MAGIC)) throw FormatException("identity magic")
            if (r.u8() != VERSION) throw FormatException("identity version")
            if (r.u8() != Suite1.ID) throw FormatException("identity suite")
            return PublicIdentity(bytes.copyOf())
        }

        /** Parse the text form (whitespace tolerant) and validate both keys with Tink. */
        fun importValidated(text: String): PublicIdentity {
            val t = text.filterNot { it.isWhitespace() }
            if (t.length > 200 || !t.startsWith(TEXT_PREFIX)) throw FormatException("identity text")
            val raw = try {
                Base64.getUrlDecoder().decode(t.substring(TEXT_PREFIX.length))
            } catch (e: IllegalArgumentException) {
                throw FormatException("identity base64")
            }
            return validate(decode(raw))
        }

        fun validate(id: PublicIdentity): PublicIdentity {
            if (id.encPublicKey.all { it == 0.toByte() } || id.sigPublicKey.all { it == 0.toByte() }) {
                throw FormatException("identity keys invalid")
            }
            try {
                // A test wrap rejects invalid / low-order X25519 points.
                id.hybridEncrypt().encrypt(ByteArray(Suite1.DATA_KEY_LEN), "secureshare/v1/import-check".toByteArray())
                // Ed25519 point decoding happens on verify; a dummy signature must fail cleanly, not crash.
                try {
                    id.verifier().verify(ByteArray(Suite1.ED25519_SIG_LEN), byteArrayOf(0))
                } catch (_: GeneralSecurityException) {
                }
            } catch (e: Exception) {
                throw FormatException("identity keys invalid")
            }
            return id
        }
    }
}
