package app.secureshare

import app.secureshare.crypto.FormatException
import app.secureshare.crypto.IdentityCorruptException
import app.secureshare.crypto.IdentityStore
import app.secureshare.crypto.KeyInvalidatedException
import app.secureshare.crypto.PrivateIdentity
import app.secureshare.crypto.WrappingKeys
import app.secureshare.data.Contact
import app.secureshare.data.ContactCodec
import app.secureshare.data.ContactStore
import app.secureshare.platform.FileNames
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.PredefinedAeadParameters
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Stand-in for Android Keystore: in-memory AES-GCM keys per alias. */
class FakeWrappingKeys : WrappingKeys {
    val keys = HashMap<String, Aead>()
    override fun generate(alias: String, requireAuth: Boolean) {
        keys[alias] = KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM, RegistryConfiguration.get())
            .getPrimitive(RegistryConfiguration.get(), Aead::class.java)
    }
    override fun aead(alias: String): Aead = keys[alias] ?: object : Aead {
        override fun encrypt(p: ByteArray, a: ByteArray?) = throw KeyInvalidatedException()
        override fun decrypt(c: ByteArray, a: ByteArray?) = throw KeyInvalidatedException()
    }
    override fun delete(alias: String) { keys.remove(alias) }
}

class StorageTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun identityPersistsAndReloads() {
        val keys = FakeWrappingKeys()
        val store = IdentityStore(tmp.newFolder(), keys)
        assertFalse(store.exists())
        val id = store.create(requireAuth = true)
        assertTrue(store.exists())
        assertTrue(store.header().requireAuth)
        val loaded = store.load()
        assertEquals(id.public, loaded.public)
        // Private keys actually work after reload.
        val sig = loaded.signer.sign("x".toByteArray())
        id.public.verifier().verify(sig, "x".toByteArray())
        // Never silently overwrites.
        try { store.create(false); fail() } catch (e: IllegalStateException) {}
    }

    @Test
    fun rewrapSwitchesKeyAndDeletesOld() {
        val keys = FakeWrappingKeys()
        val store = IdentityStore(tmp.newFolder(), keys)
        val id = store.create(requireAuth = false)
        val oldAlias = store.header().alias
        store.rewrap(id, requireAuth = true)
        assertTrue(store.header().requireAuth)
        assertFalse(keys.keys.containsKey(oldAlias))
        assertEquals(1, keys.keys.size)
        assertEquals(id.public, store.load().public)
    }

    @Test
    fun invalidatedKeystoreKeyIsReportedNotRegenerated() {
        val keys = FakeWrappingKeys()
        val store = IdentityStore(tmp.newFolder(), keys)
        store.create(requireAuth = true)
        keys.keys.clear() // simulates KeyPermanentlyInvalidatedException / lost key
        try { store.load(); fail() } catch (e: KeyInvalidatedException) {}
        assertTrue(store.exists())
    }

    @Test
    fun tamperedIdentityFileDetected() {
        val dir = tmp.newFolder()
        val store = IdentityStore(dir, FakeWrappingKeys())
        store.create(false)
        val f = java.io.File(dir, "identity.bin")
        val b = f.readBytes()
        b[b.size - 5] = (b[b.size - 5].toInt() xor 1).toByte()
        f.writeBytes(b)
        try { store.load(); fail() } catch (e: IdentityCorruptException) {}
        f.writeBytes(b.copyOf(10))
        try { store.load(); fail() } catch (e: IdentityCorruptException) {}
    }

    @Test
    fun contactsRoundTripEncryptedAndAuthenticated() {
        val me = PrivateIdentity.generate()
        val a = PrivateIdentity.generate().public
        val b = PrivateIdentity.generate().public
        val list = listOf(
            Contact("0011223344556677", "Ünïcødé 😀", a, true, 1_700_000_000_123L, listOf(b)),
            Contact(Contact.newLocalId(), "Bob", b, false, 5L),
        )
        assertEquals(list, ContactCodec.decode(ContactCodec.encode(list)))
        val f = java.io.File(tmp.newFolder(), "contacts.bin")
        val store = ContactStore(f)
        store.save(me.dataAead, list)
        assertEquals(list, store.load(me.dataAead))
        assertFalse(String(f.readBytes(), Charsets.ISO_8859_1).contains("Bob"))
        // Another identity's data key cannot read or forge it.
        try { store.load(PrivateIdentity.generate().dataAead); fail() } catch (e: FormatException) {}
        val bytes = f.readBytes(); bytes[20] = (bytes[20].toInt() xor 1).toByte(); f.writeBytes(bytes)
        try { store.load(me.dataAead); fail() } catch (e: FormatException) {}
    }

    @Test
    fun unreadableContactsFileIsKeptAndNeverOverwritten() {
        val me = PrivateIdentity.generate()
        val dir = tmp.newFolder()
        val f = java.io.File(dir, "contacts.bin")
        val garbage = ByteArray(64) { 5 }
        f.writeBytes(garbage)
        val store = ContactStore(f)
        try { store.load(me.dataAead); fail() } catch (e: FormatException) {}
        assertTrue(store.unreadable)
        try { store.save(me.dataAead, emptyList()); fail() } catch (e: IllegalStateException) {}
        assertArrayEquals(garbage, f.readBytes())
        store.setAside(now = 42)
        assertFalse(store.unreadable)
        assertArrayEquals(garbage, java.io.File(dir, "contacts.bin.unreadable-42").readBytes())
        store.save(me.dataAead, emptyList())
        assertEquals(emptyList<Contact>(), store.load(me.dataAead))
        store.delete()
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test
    fun contactCodecRejectsGarbage() {
        val good = ContactCodec.encode(listOf(Contact("aa", "n", PrivateIdentity.generate().public, true, 1)))
        for (n in listOf(0, 4, 5, 10, good.size - 1)) {
            try { ContactCodec.decode(good.copyOf(n)); fail("len $n") } catch (e: FormatException) {}
        }
        try { ContactCodec.decode(good + 0); fail() } catch (e: FormatException) {}
    }

    @Test
    fun exportNamesSanitized() {
        assertEquals("passwd", FileNames.sanitize("../../etc/passwd"))
        assertEquals("evil.jpg", FileNames.sanitize("C:\\x\\evil.jpg"))
        assertEquals("decrypted-file", FileNames.sanitize("..."))
        assertEquals("decrypted-file", FileNames.sanitize(""))
        assertEquals("hiddenrc", FileNames.sanitize(".hiddenrc"))
        assertEquals("abcgpj.exe", FileNames.sanitize("abc\u202Egpj.exe")) // RTL override stripped
        assertEquals("ab", FileNames.sanitize("a\u0000\nb"))
        assertTrue(FileNames.sanitize("x".repeat(500) + ".jpeg").let { it.length <= 120 && it.endsWith(".jpeg") })
    }

    @Test
    fun identityFileHasNoCleartextKeys() {
        val dir = tmp.newFolder()
        val keys = FakeWrappingKeys()
        val id = IdentityStore(dir, keys).create(false)
        val raw = java.io.File(dir, "identity.bin").readBytes()
        // The public key is derivable, but private key bytes must never appear in clear.
        val sigPriv = (id.signKeyset.primary.key as com.google.crypto.tink.signature.Ed25519PrivateKey)
            .privateKeyBytes.toByteArray(com.google.crypto.tink.InsecureSecretKeyAccess.get())
        val hpkePriv = (id.hpkeKeyset.primary.key as com.google.crypto.tink.hybrid.HpkePrivateKey)
            .privateKeyBytes.toByteArray(com.google.crypto.tink.InsecureSecretKeyAccess.get())
        assertEquals(32, sigPriv.size)
        assertTrue(indexOf(raw, sigPriv) < 0)
        assertTrue(indexOf(raw, hpkePriv) < 0)
        assertArrayEquals(id.public.encoded, IdentityStore(dir, keys).load().public.encoded)
    }

    private fun indexOf(h: ByteArray, n: ByteArray): Int {
        outer@ for (i in 0..h.size - n.size) { for (j in n.indices) if (h[i + j] != n[j]) continue@outer; return i }
        return -1
    }
}
