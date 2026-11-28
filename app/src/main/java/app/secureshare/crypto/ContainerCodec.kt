package app.secureshare.crypto

/** Limits for formats v1 (single file) and v2 (bundle). Allocation is bounded by these before any buffer is created. */
object Limits {
    const val MAX_CONTENT_BYTES: Long = 25L * 1024 * 1024
    const val MAX_RECIPIENTS = 16
    const val MAX_NAME_BYTES = 255
    const val MAX_MIME_BYTES = 127
    /** Inner plaintext header overhead: version, kind, nameLen, name, mimeLen, mime, contentLen. */
    const val MAX_INNER_OVERHEAD = 1 + 1 + 2 + MAX_NAME_BYTES + 1 + MAX_MIME_BYTES + 4
    const val MAX_PAYLOAD_CT: Long = Suite1.GCM_IV_LEN + MAX_INNER_OVERHEAD + MAX_CONTENT_BYTES + Suite1.GCM_TAG_LEN
    const val MIN_PAYLOAD_CT: Long = Suite1.GCM_IV_LEN + 9L + Suite1.GCM_TAG_LEN

    /** v2 bundle: each item keeps the [MAX_CONTENT_BYTES] limit; this bounds the sum of all item contents. */
    const val MAX_BUNDLE_BYTES: Long = 50L * 1024 * 1024
    const val MIN_BUNDLE_ITEMS = 2
    const val MAX_BUNDLE_ITEMS = 100
    /** Per-item overhead: nameLen, name, mimeLen, mime, contentLen. */
    private const val MAX_ITEM_OVERHEAD = 2 + MAX_NAME_BYTES + 1 + MAX_MIME_BYTES + 4
    const val MAX_BUNDLE_PAYLOAD_CT: Long =
        Suite1.GCM_IV_LEN + 3 + MAX_BUNDLE_ITEMS * MAX_ITEM_OVERHEAD + MAX_BUNDLE_BYTES + Suite1.GCM_TAG_LEN

    fun maxPayloadCt(version: Int): Long = if (version == ContainerHeader.VERSION_BUNDLE) MAX_BUNDLE_PAYLOAD_CT else MAX_PAYLOAD_CT

    /** Largest container of any supported version. A getter: [ContainerHeader] reads this object's limits too. */
    val MAX_CONTAINER_BYTES: Long get() = ContainerHeader.lengthFor(MAX_RECIPIENTS) + MAX_BUNDLE_PAYLOAD_CT + Suite1.ED25519_SIG_LEN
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
    val version: Int = VERSION,
) {
    val suite = Suite1.ID

    init {
        require(containerId.size == CONTAINER_ID_LEN && senderId.size == PublicIdentity.ID_LEN)
        require(recipients.size in 1..Limits.MAX_RECIPIENTS)
        require(version == VERSION || version == VERSION_BUNDLE)
        require(payloadLength in Limits.MIN_PAYLOAD_CT..Limits.maxPayloadCt(version))
        val ids = recipients.map { it.recipientId.toHex() }
        require(ids.toSet().size == ids.size) { "duplicate recipient" }
    }

    fun encode(): ByteArray {
        val w = ByteWriter(lengthFor(recipients.size))
            .bytes(MAGIC).u8(version).u8(Suite1.ID).u16(0)
            .bytes(containerId).bytes(senderId).u8(recipients.size)
        recipients.forEach { w.bytes(it.recipientId).bytes(it.wrappedKey) }
        return w.u32(payloadLength).toByteArray()
    }

    val encodedLength: Int get() = lengthFor(recipients.size)

    companion object {
        /** Single file. */
        const val VERSION = 0x01
        /** Several files in one container (docs/WIRE_FORMAT.md section 3.7). */
        const val VERSION_BUNDLE = 0x02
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
            if (version != VERSION && version != VERSION_BUNDLE) throw UnsupportedVersionException(version)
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
            if (len !in Limits.MIN_PAYLOAD_CT..Limits.maxPayloadCt(version)) throw FormatException("payload length")
            return ContainerHeader(containerId, senderId, entries, len, version)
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
            val item = readFields(r)
            r.expectEnd()
            return item
        }

        /** name, mime, content: the same layout in a single file and in each bundle item. */
        internal fun readFields(r: ByteReader): InnerPayload {
            val nameLen = r.u16()
            if (nameLen > Limits.MAX_NAME_BYTES) throw FormatException("name length")
            val name = strictUtf8(r.bytes(nameLen))
            val mimeLen = r.u8()
            if (mimeLen > Limits.MAX_MIME_BYTES) throw FormatException("mime length")
            val mimeBytes = r.bytes(mimeLen)
            if (mimeBytes.any { it < 0x21 || it > 0x7E }) throw FormatException("mime chars")
            val len = r.u32()
            if (len > Limits.MAX_CONTENT_BYTES || len > r.remaining) throw FormatException("content length")
            val content = r.bytes(len.toInt())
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

/**
 * Inner plaintext of a v2 container (docs/WIRE_FORMAT.md section 3.7): 2..[Limits.MAX_BUNDLE_ITEMS] files.
 * Deliberately not an archive format: no paths, compression or optional fields.
 */
object BundlePayload {
    private const val VERSION = 0x02
    private const val KIND_BUNDLE = 0x02

    fun encode(items: List<InnerPayload>): ByteArray {
        require(items.size in Limits.MIN_BUNDLE_ITEMS..Limits.MAX_BUNDLE_ITEMS) { "item count" }
        val names = items.map { it.name.toByteArray(Charsets.UTF_8) }
        val mimes = items.map { it.mime.toByteArray(Charsets.US_ASCII) }
        var total = 0L
        var size = 3L
        items.forEachIndexed { i, item ->
            require(names[i].size <= Limits.MAX_NAME_BYTES && mimes[i].size <= Limits.MAX_MIME_BYTES)
            require(item.content.size <= Limits.MAX_CONTENT_BYTES)
            total += item.content.size
            size += 2 + names[i].size + 1 + mimes[i].size + 4 + item.content.size
        }
        require(total <= Limits.MAX_BUNDLE_BYTES) { "bundle too large" }
        // Exact-size buffer: a growing stream would hold two or three copies of up to 50 MiB.
        val out = java.nio.ByteBuffer.allocate(size.toInt())
        out.put(VERSION.toByte()).put(KIND_BUNDLE.toByte()).put(items.size.toByte())
        items.forEachIndexed { i, item ->
            out.putShort(names[i].size.toShort()).put(names[i])
            out.put(mimes[i].size.toByte()).put(mimes[i])
            out.putInt(item.content.size).put(item.content)
        }
        return out.array()
    }

    fun decode(bytes: ByteArray): List<InnerPayload> {
        val r = ByteReader(bytes)
        if (r.u8() != VERSION) throw FormatException("bundle version")
        if (r.u8() != KIND_BUNDLE) throw FormatException("bundle kind")
        val count = r.u8()
        if (count !in Limits.MIN_BUNDLE_ITEMS..Limits.MAX_BUNDLE_ITEMS) throw FormatException("item count")
        var total = 0L
        val items = ArrayList<InnerPayload>(count)
        repeat(count) {
            val item = InnerPayload.readFields(r)
            total += item.content.size
            if (total > Limits.MAX_BUNDLE_BYTES) throw FormatException("bundle too large")
            items += item
        }
        r.expectEnd()
        return items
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
