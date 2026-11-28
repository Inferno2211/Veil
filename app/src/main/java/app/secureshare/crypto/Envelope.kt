package app.secureshare.crypto

import com.google.crypto.tink.aead.AesGcmKey
import com.google.crypto.tink.subtle.AesGcmJce
import com.google.crypto.tink.util.SecretBytes
import com.google.crypto.tink.InsecureSecretKeyAccess
import java.security.GeneralSecurityException

/** Result of resolving a container's sender ID against locally trusted keys. */
class KnownSender(val identity: PublicIdentity, val label: String, val verified: Boolean, val isSelf: Boolean, val archivedKey: Boolean)

fun interface SenderDirectory {
    fun lookup(senderId: ByteArray): KnownSender?
}

sealed class DecryptError(message: String) : Exception(message) {
    class Malformed : DecryptError("Not a valid Veil file, or it is damaged/truncated.")
    class Unsupported : DecryptError("This file was made by a newer, unsupported Veil version.")
    class NotForYou : DecryptError("This file was not encrypted for your identity.")
    class UnknownSender(val senderIdHex: String) : DecryptError("The sender is not in your contacts. Import and verify their identity, then retry.")
    class Tampered : DecryptError("Authentication failed: the file was modified, corrupted, or not signed by the claimed sender.")
}

/** [items] has one entry for a v1 container and two or more for a v2 bundle. */
class Decrypted(val items: List<InnerPayload>, val sender: KnownSender, val recipientCount: Int) {
    /** The only file of a single-file container. Throws for a bundle. */
    val payload: InnerPayload get() = items.single()
}

/**
 * Envelope encryption, formats v1 and v2 (docs/WIRE_FORMAT.md). Fresh 256-bit data key per container,
 * HPKE-wrapped per recipient, AES-256-GCM payload bound to the header, Ed25519 signature.
 */
object Envelope {
    private val WRAP_DS = "SecureShare/v1/wrap".toByteArray(Charsets.US_ASCII) + 0.toByte()
    private val SIG_DS = "SecureShare/v1/sig".toByteArray(Charsets.US_ASCII) + 0.toByte()

    // The "v1" in the domain strings names the scheme, not the container version, which follows as a byte.
    internal fun wrapInfo(version: Int, containerId: ByteArray, senderId: ByteArray, recipientId: ByteArray): ByteArray =
        ByteWriter(64).bytes(WRAP_DS).u8(version).u8(Suite1.ID)
            .bytes(containerId).bytes(senderId).bytes(recipientId).toByteArray()

    internal fun signatureInput(headerBytes: ByteArray, payload: ByteArray): ByteArray =
        ByteWriter(headerBytes.size + 64).bytes(SIG_DS).bytes(headerBytes).bytes(sha256(payload)).toByteArray()

    private fun payloadAead(dataKey: ByteArray) = AesGcmJce.create(
        AesGcmKey.builder().setParameters(Suite1.aesGcm256)
            .setKeyBytes(SecretBytes.copyFrom(dataKey, InsecureSecretKeyAccess.get())).build()
    )

    /** One file, format v1. */
    fun encrypt(sender: PrivateIdentity, recipients: List<PublicIdentity>, item: InnerPayload): ByteArray =
        seal(sender, recipients, ContainerHeader.VERSION) { item.encode() }

    /** Two or more files in one container, format v2. */
    fun encryptBundle(sender: PrivateIdentity, recipients: List<PublicIdentity>, items: List<InnerPayload>): ByteArray =
        seal(sender, recipients, ContainerHeader.VERSION_BUNDLE) { BundlePayload.encode(items) }

    private fun seal(sender: PrivateIdentity, recipients: List<PublicIdentity>, version: Int, encodeInner: () -> ByteArray): ByteArray {
        Suite1.register()
        val distinct = recipients.distinctBy { it.id.toHex() }
        require(distinct.isNotEmpty() && distinct.size <= Limits.MAX_RECIPIENTS) { "recipient count" }
        val inner = encodeInner()
        val containerId = randomBytes(ContainerHeader.CONTAINER_ID_LEN)
        val senderId = sender.public.id
        val dataKey = randomBytes(Suite1.DATA_KEY_LEN)
        try {
            val entries = distinct.map { r ->
                val wrapped = r.hybridEncrypt().encrypt(dataKey, wrapInfo(version, containerId, senderId, r.id))
                check(wrapped.size == Suite1.WRAPPED_KEY_LEN) { "unexpected HPKE output length" }
                RecipientEntry(r.id, wrapped)
            }
            val payloadLen = Suite1.GCM_IV_LEN.toLong() + inner.size + Suite1.GCM_TAG_LEN
            val header = ContainerHeader(containerId, senderId, entries, payloadLen, version)
            val headerBytes = header.encode()
            val payload = payloadAead(dataKey).encrypt(inner, headerBytes)
            check(payload.size.toLong() == payloadLen) { "unexpected AEAD output length" }
            val signature = sender.signer.sign(signatureInput(headerBytes, payload))
            check(signature.size == Suite1.ED25519_SIG_LEN)
            val out = ByteArray(headerBytes.size + payload.size + signature.size)
            headerBytes.copyInto(out)
            payload.copyInto(out, headerBytes.size)
            signature.copyInto(out, headerBytes.size + payload.size)
            return out
        } finally {
            dataKey.fill(0)
            inner.fill(0)
        }
    }

    /** Authenticate and decrypt. Returns plaintext only after every check in section 3.5 passes. */
    fun decrypt(me: PrivateIdentity, senders: SenderDirectory, container: ByteArray): Decrypted {
        Suite1.register()
        val parsed = try {
            ParsedContainer.parse(container)
        } catch (e: UnsupportedVersionException) {
            throw DecryptError.Unsupported()
        } catch (e: FormatException) {
            throw DecryptError.Malformed()
        } catch (e: IllegalArgumentException) {
            throw DecryptError.Malformed()
        }
        val h = parsed.header
        val myId = me.public.id
        val entry = h.recipients.firstOrNull { it.recipientId.contentEquals(myId) } ?: throw DecryptError.NotForYou()
        val sender = senders.lookup(h.senderId) ?: throw DecryptError.UnknownSender(h.senderId.toHex())
        if (!sender.identity.id.contentEquals(h.senderId)) throw DecryptError.UnknownSender(h.senderId.toHex())
        try {
            sender.identity.verifier().verify(parsed.signature, signatureInput(parsed.headerBytes, parsed.payload))
        } catch (e: GeneralSecurityException) {
            throw DecryptError.Tampered()
        }
        val dataKey = try {
            me.hybridDecrypt.decrypt(entry.wrappedKey, wrapInfo(h.version, h.containerId, h.senderId, myId))
        } catch (e: GeneralSecurityException) {
            throw DecryptError.Tampered()
        }
        try {
            if (dataKey.size != Suite1.DATA_KEY_LEN) throw DecryptError.Tampered()
            val inner = try {
                payloadAead(dataKey).decrypt(parsed.payload, parsed.headerBytes)
            } catch (e: GeneralSecurityException) {
                throw DecryptError.Tampered()
            }
            val items = try {
                if (h.version == ContainerHeader.VERSION_BUNDLE) BundlePayload.decode(inner) else listOf(InnerPayload.decode(inner))
            } catch (e: FormatException) {
                // Authenticated but malformed: only a buggy or malicious *trusted* sender can produce this.
                throw DecryptError.Malformed()
            } finally {
                inner.fill(0)
            }
            return Decrypted(items, sender, h.recipients.size)
        } finally {
            dataKey.fill(0)
        }
    }
}
