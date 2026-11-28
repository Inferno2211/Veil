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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Golden fixtures in src/test/resources/golden/v1 guard against accidental wire-format changes:
 * a container produced by an earlier build must keep decrypting forever.
 *
 * The keysets in that directory are DUMMY TEST KEYS, generated only for this fixture. They are
 * stored in cleartext on purpose and must never be used for anything else.
 *
 * The generator only creates a fixture that does not exist yet, and never rewrites v1. For a new format
 * version, add a new directory and file, then run:
 *   SECURESHARE_GEN_GOLDEN=1 gradlew testDebugUnitTest --tests '*GoldenVectorTest*' --rerun
 */
class GoldenVectorTest {
    private val dir = File("src/test/resources/golden/v1")
    private val plaintext = "SecureShare golden vector v1 — test data only.\n".toByteArray()

    private val bundle = File("src/test/resources/golden/v2/alice-to-bob-bundle.ssenc")
    private val second = byteArrayOf(0, 1, 2, 3, -1)

    private fun load(name: String): PrivateIdentity {
        Suite1.register()
        fun h(k: String) = TinkProtoKeysetFormat.parseKeyset(File(dir, "$name.$k.keyset").readBytes(), InsecureSecretKeyAccess.get(), com.google.crypto.tink.RegistryConfiguration.get())
        return PrivateIdentity(h("hpke"), h("sig"), h("data"))
    }

    @Test
    fun generateIfRequested() {
        assumeTrue(System.getenv("SECURESHARE_GEN_GOLDEN") == "1")
        assumeTrue("fixture exists; never overwritten", !bundle.exists())
        // Reuses the v1 dummy keys. Only the new container is written.
        val alice = load("alice")
        val bob = load("bob")
        bundle.parentFile!!.mkdirs()
        bundle.writeBytes(
            Envelope.encryptBundle(
                alice, listOf(bob.public, alice.public),
                listOf(InnerPayload("golden.txt", "text/plain", plaintext), InnerPayload("two.bin", "", second)),
            ),
        )
    }

    @Test
    fun goldenBundleStillDecrypts() {
        val alice = load("alice")
        val bob = load("bob")
        val container = bundle.readBytes()
        assertEquals(2, container[8].toInt()); assertEquals(1, container[9].toInt())
        val senders = SenderDirectory { sid -> if (sid.contentEquals(alice.public.id)) KnownSender(alice.public, "alice", true, false, false) else null }
        for (r in listOf(bob, alice)) {
            val items = Envelope.decrypt(r, senders, container).items
            assertEquals(listOf("golden.txt", "two.bin"), items.map { it.name })
            assertEquals(listOf("text/plain", ""), items.map { it.mime })
            assertEquals(plaintext.toHex(), items[0].content.toHex())
            assertEquals(second.toHex(), items[1].content.toHex())
        }
    }

    @Test
    fun goldenContainerStillDecrypts() {
        val f = File(dir, "alice-to-bob.ssenc")
        assertTrue("golden fixture missing", f.isFile) // a missing fixture must fail, not skip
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
