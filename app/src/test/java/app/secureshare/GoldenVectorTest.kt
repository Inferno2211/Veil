package app.secureshare

import app.secureshare.crypto.ContainerHeader
import app.secureshare.crypto.Envelope
import app.secureshare.crypto.InnerPayload
import app.secureshare.crypto.KnownSender
import app.secureshare.crypto.ParsedContainer
import app.secureshare.crypto.PrivateIdentity
import app.secureshare.crypto.SenderDirectory
import app.secureshare.crypto.Suite1
import app.secureshare.crypto.toHex
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.TinkProtoKeysetFormat
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Golden fixtures in src/test/resources/golden/v1 guard against accidental wire-format changes:
 * a container produced by an earlier build must keep decrypting forever.
 *
 * The keysets in that directory are DUMMY TEST KEYS, generated only for this fixture. They are
 * stored in cleartext on purpose and must never be used for anything else.
 *
 * Regenerate (only when intentionally creating a new format version):
 *   SECURESHARE_GEN_GOLDEN=1 gradlew testDebugUnitTest --tests '*GoldenVectorTest*'
 */
class GoldenVectorTest {
    private val dir = File("src/test/resources/golden/v1")
    private val plaintext = "SecureShare golden vector v1 — test data only.\n".toByteArray()

    private fun save(name: String, id: PrivateIdentity) {
        listOf("hpke" to id.hpkeKeyset, "sig" to id.signKeyset, "data" to id.dataKeyset).forEach { (k, h) ->
            File(dir, "$name.$k.keyset").writeBytes(TinkProtoKeysetFormat.serializeKeyset(h, InsecureSecretKeyAccess.get(), com.google.crypto.tink.RegistryConfiguration.get()))
        }
    }

    private fun load(name: String): PrivateIdentity {
        Suite1.register()
        fun h(k: String) = TinkProtoKeysetFormat.parseKeyset(File(dir, "$name.$k.keyset").readBytes(), InsecureSecretKeyAccess.get(), com.google.crypto.tink.RegistryConfiguration.get())
        return PrivateIdentity(h("hpke"), h("sig"), h("data"))
    }

    @Test
    fun generateIfRequested() {
        assumeTrue(System.getenv("SECURESHARE_GEN_GOLDEN") == "1")
        dir.mkdirs()
        val alice = PrivateIdentity.generate()
        val bob = PrivateIdentity.generate()
        save("alice", alice); save("bob", bob)
        val c = Envelope.encrypt(alice, listOf(bob.public, alice.public), InnerPayload("golden.txt", "text/plain", plaintext))
        File(dir, "alice-to-bob.ssenc").writeBytes(c)
        File(dir, "README.txt").writeText(
            "DUMMY TEST KEYS ONLY - generated for SecureShare format v1 golden vectors. Never use for real data.\n" +
                "alice identity: ${alice.public.toText()}\nbob identity:   ${bob.public.toText()}\n" +
                "container plaintext SHA-256: ${MessageDigest.getInstance("SHA-256").digest(plaintext).toHex()}\n"
        )
    }

    @Test
    fun goldenContainerStillDecrypts() {
        val f = File(dir, "alice-to-bob.ssenc")
        assumeTrue("golden fixture missing", f.isFile)
        val alice = load("alice")
        val bob = load("bob")
        val container = f.readBytes()
        val parsed = ParsedContainer.parse(container)
        assertEquals(ContainerHeader.lengthFor(2), parsed.headerBytes.size)
        assertEquals(alice.public.id.toHex(), parsed.header.senderId.toHex())
        val dir = SenderDirectory { sid -> if (sid.contentEquals(alice.public.id)) KnownSender(alice.public, "alice", true, false, false) else null }
        for (r in listOf(bob, alice)) {
            val d = Envelope.decrypt(r, dir, container)
            assertEquals("golden.txt", d.payload.name)
            assertEquals("text/plain", d.payload.mime)
            assertEquals(plaintext.toHex(), d.payload.content.toHex())
        }
        // Byte-exact layout: magic, version, suite, flags.
        assertEquals("89535345 4E430D0A".replace(" ", ""), container.copyOfRange(0, 8).toHex())
        assertEquals(1, container[8].toInt()); assertEquals(1, container[9].toInt())
        assertEquals(0, container[10].toInt()); assertEquals(0, container[11].toInt())
        assertEquals(2, container[44].toInt())
    }
}
