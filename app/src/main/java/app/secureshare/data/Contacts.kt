package app.secureshare.data

import app.secureshare.crypto.ByteReader
import app.secureshare.crypto.ByteWriter
import app.secureshare.crypto.FormatException
import app.secureshare.crypto.PublicIdentity
import app.secureshare.crypto.atomicWrite
import app.secureshare.crypto.toHex
import com.google.crypto.tink.Aead
import java.io.File
import java.security.GeneralSecurityException
import java.security.SecureRandom

/**
 * A locally trusted public identity. [previousKeys] keeps replaced keys so old files from this
 * contact can still be verified (reported as "signed with an old key").
 */
data class Contact(
    val localId: String,
    val nickname: String,
    val identity: PublicIdentity,
    val verified: Boolean,
    val addedAtMillis: Long,
    val previousKeys: List<PublicIdentity> = emptyList(),
) {
    companion object {
        const val MAX_NICKNAME_CHARS = 40
        fun newLocalId(): String = ByteArray(8).also { SecureRandom().nextBytes(it) }.toHex().lowercase()
    }
}

/** Pure binary codec for the contacts list (no Android dependencies, unit-tested). */
object ContactCodec {
    private val MAGIC = "SSCT".toByteArray(Charsets.US_ASCII)
    private const val VERSION = 1
    private const val MAX_CONTACTS = 1000
    private const val MAX_PREVIOUS = 32

    fun encode(list: List<Contact>): ByteArray {
        require(list.size <= MAX_CONTACTS)
        val w = ByteWriter()
        w.bytes(MAGIC).u8(VERSION).u16(list.size)
        for (c in list) {
            val id = c.localId.toByteArray(Charsets.US_ASCII)
            val nick = c.nickname.toByteArray(Charsets.UTF_8)
            w.u8(id.size).bytes(id).u16(nick.size).bytes(nick).bytes(c.identity.encoded)
                .u8(if (c.verified) 1 else 0)
                .u32(c.addedAtMillis ushr 32).u32(c.addedAtMillis and 0xFFFF_FFFFL)
            val prev = c.previousKeys.takeLast(MAX_PREVIOUS)
            w.u8(prev.size)
            prev.forEach { w.bytes(it.encoded) }
        }
        return w.toByteArray()
    }

    fun decode(bytes: ByteArray): List<Contact> {
        val r = ByteReader(bytes)
        if (!r.bytes(4).contentEquals(MAGIC) || r.u8() != VERSION) throw FormatException("contacts header")
        val n = r.u16()
        if (n > MAX_CONTACTS) throw FormatException("contacts count")
        val out = ArrayList<Contact>(n)
        repeat(n) {
            val id = String(r.bytes(r.u8()), Charsets.US_ASCII)
            val nick = String(r.bytes(r.u16()), Charsets.UTF_8)
            val identity = PublicIdentity.decode(r.bytes(PublicIdentity.LENGTH))
            val verified = when (r.u8()) { 0 -> false; 1 -> true; else -> throw FormatException("verified flag") }
            val added = (r.u32() shl 32) or r.u32()
            val pc = r.u8()
            if (pc > MAX_PREVIOUS) throw FormatException("previous keys")
            val prev = List(pc) { PublicIdentity.decode(r.bytes(PublicIdentity.LENGTH)) }
            out += Contact(id, nick, identity, verified, added, prev)
        }
        r.expectEnd()
        return out
    }
}

/**
 * Contacts persisted as one file encrypted with the identity's local data keyset (AES-256-GCM),
 * so verification state cannot be edited without the unlocked identity. Atomic writes.
 */
class ContactStore(private val file: File) {
    fun load(aead: Aead): List<Contact> {
        if (!file.isFile) return emptyList()
        val pt = try {
            aead.decrypt(file.readBytes(), AD)
        } catch (e: GeneralSecurityException) {
            throw FormatException("contacts authentication failed")
        }
        return ContactCodec.decode(pt)
    }

    fun save(aead: Aead, list: List<Contact>) = atomicWrite(file, aead.encrypt(ContactCodec.encode(list), AD))

    fun delete() { file.delete() }

    private companion object {
        val AD = "secureshare/contacts/v1".toByteArray()
    }
}
