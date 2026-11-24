package app.secureshare.crypto

/** Limits for format v1. Allocation is bounded by these before any buffer is created. */
object Limits {
    const val MAX_CONTENT_BYTES: Long = 25L * 1024 * 1024
    const val MAX_RECIPIENTS = 16
    const val MAX_NAME_BYTES = 255
    const val MAX_MIME_BYTES = 127
    /** Inner plaintext header overhead: version, kind, nameLen, name, mimeLen, mime, contentLen. */
    const val MAX_INNER_OVERHEAD = 1 + 1 + 2 + MAX_NAME_BYTES + 1 + MAX_MIME_BYTES + 4
    const val MAX_PAYLOAD_CT: Long = Suite1.GCM_IV_LEN + MAX_INNER_OVERHEAD + MAX_CONTENT_BYTES + Suite1.GCM_TAG_LEN
    const val MIN_PAYLOAD_CT: Long = Suite1.GCM_IV_LEN + 9L + Suite1.GCM_TAG_LEN
    val MAX_CONTAINER_BYTES: Long = ContainerHeader.lengthFor(MAX_RECIPIENTS) + MAX_PAYLOAD_CT + Suite1.ED25519_SIG_LEN
}

class RecipientEntry(val recipientId: ByteArray, val wrappedKey: ByteArray) {
    init {
        require(recipientId.size == PublicIdentity.ID_LEN && wrappedKey.size == Suite1.WRAPPED_KEY_LEN)
    }
}

/** Public container header (docs/WIRE_FORMAT.md section 3). Immutable, canonical encoding. */
class ContainerHeader(
    val containerId: ByteArray,
    val senderId: ByteArray,
    val recipients: List<RecipientEntry>,
    val payloadLength: Long,
) {
    val version = VERSION
    val suite = Suite1.ID

    init {
        require(containerId.size == CONTAINER_ID_LEN && senderId.size == PublicIdentity.ID_LEN)
        require(recipients.size in 1..Limits.MAX_RECIPIENTS)
        require(payloadLength in Limits.MIN_PAYLOAD_CT..Limits.MAX_PAYLOAD_CT)
        val ids = recipients.map { it.recipientId.toHex() }
        require(ids.toSet().size == ids.size) { "duplicate recipient" }
    }

    fun encode(): ByteArray {
        val w = ByteWriter(lengthFor(recipients.size))
            .bytes(MAGIC).u8(VERSION).u8(Suite1.ID).u16(0)
            .bytes(containerId).bytes(senderId).u8(recipients.size)
        recipients.forEach { w.bytes(it.recipientId).bytes(it.wrappedKey) }
        return w.u32(payloadLength).toByteArray()
    }

    val encodedLength: Int get() = lengthFor(recipients.size)

    companion object {
        const val VERSION = 0x01
        const val CONTAINER_ID_LEN = 16
        val MAGIC = byteArrayOf(0x89.toByte(), 0x53, 0x53, 0x45, 0x4E, 0x43, 0x0D, 0x0A)
        private const val FIXED_LEN = 8 + 1 + 1 + 2 + CONTAINER_ID_LEN + PublicIdentity.ID_LEN + 1 + 4
        private const val ENTRY_LEN = PublicIdentity.ID_LEN + Suite1.WRAPPED_KEY_LEN

        fun lengthFor(recipientCount: Int): Int = FIXED_LEN + ENTRY_LEN * recipientCount

        fun hasMagic(prefix: ByteArray): Boolean =
            prefix.size >= MAGIC.size && prefix.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

        /** Strictly parse a header from the start of [buf]. */
        internal fun decode(r: ByteReader): ContainerHeader {
            if (!r.bytes(MAGIC.size).contentEquals(MAGIC)) throw FormatException("magic")
            val version = r.u8()
            if (version != VERSION) throw UnsupportedVersionException(version)
            if (r.u8() != Suite1.ID) throw UnsupportedVersionException(version)
            if (r.u16() != 0) throw FormatException("flags")
            val containerId = r.bytes(CONTAINER_ID_LEN)
            val senderId = r.bytes(PublicIdentity.ID_LEN)
            val n = r.u8()
            if (n !in 1..Limits.MAX_RECIPIENTS) throw FormatException("recipient count")
            val entries = ArrayList<RecipientEntry>(n)
            val seen = HashSet<String>()
            repeat(n) {
                val id = r.bytes(PublicIdentity.ID_LEN)
                if (!seen.add(id.toHex())) throw FormatException("duplicate recipient")
                entries += RecipientEntry(id, r.bytes(Suite1.WRAPPED_KEY_LEN))
            }
            val len = r.u32()
            if (len !in Limits.MIN_PAYLOAD_CT..Limits.MAX_PAYLOAD_CT) throw FormatException("payload length")
            return ContainerHeader(containerId, senderId, entries, len)
        }
    }
}

class UnsupportedVersionException(val version: Int) : Exception("unsupported version/suite")

/** A fully framed but not yet authenticated container. */
class ParsedContainer(
    val header: ContainerHeader,
    val headerBytes: ByteArray,
    val payload: ByteArray,
    val signature: ByteArray,
) {
    companion object {
        fun parse(bytes: ByteArray): ParsedContainer {
            if (bytes.size > Limits.MAX_CONTAINER_BYTES) throw FormatException("too large")
            val r = ByteReader(bytes)
            val header = ContainerHeader.decode(r)
            val headerBytes = bytes.copyOfRange(0, r.position)
            // Total-length check before allocating the payload copy.
            val expected = r.position.toLong() + header.payloadLength + Suite1.ED25519_SIG_LEN
            if (bytes.size.toLong() != expected) throw FormatException(if (bytes.size < expected) "truncated" else "trailing bytes")
            val payload = r.bytes(header.payloadLength.toInt())
            val sig = r.bytes(Suite1.ED25519_SIG_LEN)
            r.expectEnd()
            return ParsedContainer(header, headerBytes, payload, sig)
        }
    }
}

/** Inner, encrypted plaintext (docs/WIRE_FORMAT.md section 3.4). */
class InnerPayload(val name: String, val mime: String, val content: ByteArray) {
    fun encode(): ByteArray {
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val mimeBytes = mime.toByteArray(Charsets.US_ASCII)
        require(nameBytes.size <= Limits.MAX_NAME_BYTES && mimeBytes.size <= Limits.MAX_MIME_BYTES)
        require(content.size <= Limits.MAX_CONTENT_BYTES)
        return ByteWriter(content.size + 9 + nameBytes.size + mimeBytes.size)
            .u8(VERSION).u8(KIND_SINGLE_FILE)
            .u16(nameBytes.size).bytes(nameBytes)
            .u8(mimeBytes.size).bytes(mimeBytes)
            .u32(content.size.toLong()).bytes(content)
            .toByteArray()
    }

    companion object {
        const val VERSION = 0x01
        const val KIND_SINGLE_FILE = 0x01

        fun decode(bytes: ByteArray): InnerPayload {
            val r = ByteReader(bytes)
            if (r.u8() != VERSION) throw FormatException("inner version")
            if (r.u8() != KIND_SINGLE_FILE) throw FormatException("inner kind")
            val nameLen = r.u16()
            if (nameLen > Limits.MAX_NAME_BYTES) throw FormatException("name length")
            val name = strictUtf8(r.bytes(nameLen))
            val mimeLen = r.u8()
            if (mimeLen > Limits.MAX_MIME_BYTES) throw FormatException("mime length")
            val mimeBytes = r.bytes(mimeLen)
            if (mimeBytes.any { it < 0x21 || it > 0x7E }) throw FormatException("mime chars")
            val len = r.u32()
            if (len > Limits.MAX_CONTENT_BYTES || len != r.remaining.toLong()) throw FormatException("content length")
            val content = r.bytes(len.toInt())
            r.expectEnd()
            return InnerPayload(name, String(mimeBytes, Charsets.US_ASCII), content)
        }

        /** Truncate a UTF-8 name to at most [Limits.MAX_NAME_BYTES] bytes on a code point boundary. */
        fun clampName(name: String): String {
            var s = name
            while (s.toByteArray(Charsets.UTF_8).size > Limits.MAX_NAME_BYTES) {
                s = s.substring(0, s.offsetByCodePoints(s.length, -1))
            }
            return s
        }

        fun clampMime(mime: String?): String {
            val m = mime?.trim()?.lowercase() ?: return ""
            if (m.length > Limits.MAX_MIME_BYTES || m.any { it.code < 0x21 || it.code > 0x7E }) return ""
            return m
        }
    }
}

fun strictUtf8(b: ByteArray): String = try {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        .decode(java.nio.ByteBuffer.wrap(b)).toString()
} catch (e: java.nio.charset.CharacterCodingException) {
    throw FormatException("invalid utf-8")
}
