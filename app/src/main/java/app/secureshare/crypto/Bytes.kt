package app.secureshare.crypto

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom

internal val secureRandom: SecureRandom by lazy { SecureRandom() }

internal fun randomBytes(n: Int): ByteArray = ByteArray(n).also { secureRandom.nextBytes(it) }

internal fun sha256(vararg parts: ByteArray): ByteArray {
    val md = MessageDigest.getInstance("SHA-256")
    parts.forEach { md.update(it) }
    return md.digest()
}

private const val HEX = "0123456789ABCDEF"

fun ByteArray.toHex(): String {
    val sb = StringBuilder(size * 2)
    for (b in this) {
        sb.append(HEX[(b.toInt() shr 4) and 0xF]); sb.append(HEX[b.toInt() and 0xF])
    }
    return sb.toString()
}

/** Bounds-checked big-endian reader over a byte array. Throws [FormatException] on any overrun. */
class ByteReader(private val buf: ByteArray, private var pos: Int = 0, private val end: Int = buf.size) {
    val position get() = pos
    val remaining get() = end - pos

    fun u8(): Int { need(1); return buf[pos++].toInt() and 0xFF }
    fun u16(): Int { need(2); return ((buf[pos++].toInt() and 0xFF) shl 8) or (buf[pos++].toInt() and 0xFF) }
    fun u32(): Long {
        need(4)
        var v = 0L
        repeat(4) { v = (v shl 8) or (buf[pos++].toLong() and 0xFF) }
        return v
    }
    fun bytes(n: Int): ByteArray {
        if (n < 0) throw FormatException("negative length")
        need(n)
        return buf.copyOfRange(pos, pos + n).also { pos += n }
    }
    fun expectEnd() { if (pos != end) throw FormatException("trailing bytes") }
    private fun need(n: Int) { if (n > end - pos) throw FormatException("truncated") }
}

class ByteWriter(capacity: Int = 64) {
    private val out = ByteArrayOutputStream(capacity)
    fun u8(v: Int) = apply { require(v in 0..0xFF); out.write(v) }
    fun u16(v: Int) = apply { require(v in 0..0xFFFF); out.write(v ushr 8); out.write(v and 0xFF) }
    fun u32(v: Long) = apply {
        require(v in 0..0xFFFF_FFFFL)
        for (s in intArrayOf(24, 16, 8, 0)) out.write(((v ushr s) and 0xFF).toInt())
    }
    fun bytes(b: ByteArray) = apply { out.write(b) }
    fun toByteArray(): ByteArray = out.toByteArray()
}

/** Malformed or unsupported encoding. Message is for developers; never contains user data. */
class FormatException(message: String) : Exception(message)
