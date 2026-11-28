package app.secureshare

import app.secureshare.crypto.BundlePayload
import app.secureshare.crypto.ContainerHeader
import app.secureshare.crypto.DecryptError
import app.secureshare.crypto.Envelope
import app.secureshare.crypto.FormatException
import app.secureshare.crypto.InnerPayload
import app.secureshare.crypto.KnownSender
import app.secureshare.crypto.Limits
import app.secureshare.crypto.ParsedContainer
import app.secureshare.crypto.PrivateIdentity
import app.secureshare.crypto.PublicIdentity
import app.secureshare.crypto.SenderDirectory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.MessageDigest
import kotlin.random.Random

class EnvelopeTest {
    private val alice = PrivateIdentity.generate()
    private val bob = PrivateIdentity.generate()
    private val carol = PrivateIdentity.generate()

    private fun dir(vararg ids: PublicIdentity) = SenderDirectory { sid ->
        ids.firstOrNull { it.id.contentEquals(sid) }?.let { KnownSender(it, "x", true, false, false) }
    }

    private val content = Random(1).nextBytes(100_000)
    private val item = InnerPayload("IMG_20260101_ünïcode.jpg", "image/jpeg", content)

    @Test
    fun roundTripPreservesBytesAndMetadata() {
        val c = Envelope.encrypt(alice, listOf(bob.public), item)
        val d = Envelope.decrypt(bob, dir(alice.public), c)
        assertArrayEquals(sha(content), sha(d.payload.content))
        assertEquals(item.name, d.payload.name)
        assertEquals("image/jpeg", d.payload.mime)
        assertEquals(1, d.recipientCount)
    }

    @Test
    fun sameInputTwiceDiffers() {
        val a = Envelope.encrypt(alice, listOf(bob.public), item)
        val b = Envelope.encrypt(alice, listOf(bob.public), item)
        assertFalse(a.contentEquals(b))
    }

    @Test
    fun originalNameNotInCiphertext() {
        val c = Envelope.encrypt(alice, listOf(bob.public), item)
        val s = String(c, Charsets.ISO_8859_1)
        assertFalse(s.contains("IMG_2026"))
        assertFalse(s.contains("image/jpeg"))
    }

    @Test
    fun multiRecipientAndIncludeSelf() {
        val c = Envelope.encrypt(alice, listOf(bob.public, carol.public, alice.public), item)
        for (r in listOf(bob, carol, alice)) {
            val d = Envelope.decrypt(r, dir(alice.public), c)
            assertArrayEquals(content, d.payload.content)
            assertEquals(3, d.recipientCount)
        }
    }

    @Test
    fun duplicateRecipientsCollapsed() {
        val c = Envelope.encrypt(alice, listOf(bob.public, bob.public), item)
        assertEquals(1, ParsedContainer.parse(c).header.recipients.size)
    }

    @Test
    fun wrongRecipientRejected() {
        val c = Envelope.encrypt(alice, listOf(bob.public), item)
        expect<DecryptError.NotForYou> { Envelope.decrypt(carol, dir(alice.public), c) }
        // Sender without include-self cannot decrypt their own file.
        expect<DecryptError.NotForYou> { Envelope.decrypt(alice, dir(alice.public), c) }
    }

    @Test
    fun unknownSenderRejected() {
        val c = Envelope.encrypt(alice, listOf(bob.public), item)
        expect<DecryptError.UnknownSender> { Envelope.decrypt(bob, dir(carol.public), c) }
    }

    @Test
    fun impersonationRejected() {
        // Carol builds a container claiming Alice's sender ID but signs with her own key.
        val forged = Envelope.encrypt(carol, listOf(bob.public), item)
        val h = ParsedContainer.parse(forged)
        val aliceId = alice.public.id
        val bytes = forged.copyOf()
        System.arraycopy(aliceId, 0, bytes, 28, 16)
        expect<DecryptError.Tampered> { Envelope.decrypt(bob, dir(alice.public), bytes) }
        assertEquals(1, h.header.recipients.size)
    }

    @Test
    fun everySingleBitFlipInHeaderAndTrailerIsRejected() {
        val small = InnerPayload("a.txt", "text/plain", "hello".toByteArray())
        val c = Envelope.encrypt(alice, listOf(bob.public), small)
        val headerLen = ContainerHeader.lengthFor(1)
        val positions = (0 until headerLen) + (headerLen until c.size step 3) + (c.size - 64 until c.size)
        for (i in positions.distinct()) {
            val t = c.copyOf(); t[i] = (t[i].toInt() xor 0x01).toByte()
            try {
                Envelope.decrypt(bob, dir(alice.public), t)
                fail("bit flip at $i accepted")
            } catch (e: DecryptError) {
                // expected: any typed failure, never plaintext
            }
        }
    }

    @Test
    fun truncationAndTrailingBytesRejected() {
        val c = Envelope.encrypt(alice, listOf(bob.public), item)
        for (n in listOf(0, 1, 8, 44, 100, c.size / 2, c.size - 65, c.size - 64, c.size - 1)) {
            expect<DecryptError.Malformed> { Envelope.decrypt(bob, dir(alice.public), c.copyOf(n)) }
        }
        expect<DecryptError.Malformed> { Envelope.decrypt(bob, dir(alice.public), c + byteArrayOf(0)) }
    }

    @Test
    fun unsupportedVersionReported() {
        val c = Envelope.encrypt(alice, listOf(bob.public), item)
        val t = c.copyOf(); t[8] = 3
        expect<DecryptError.Unsupported> { Envelope.decrypt(bob, dir(alice.public), t) }
        val s = c.copyOf(); s[9] = 9
        expect<DecryptError.Unsupported> { Envelope.decrypt(bob, dir(alice.public), s) }
    }

    @Test
    fun malformedSizesRejected() {
        val c = Envelope.encrypt(alice, listOf(bob.public), item)
        // recipient count 0 and 255
        for (v in listOf(0, 17, 255)) {
            val t = c.copyOf(); t[44] = v.toByte()
            expect<DecryptError.Malformed> { Envelope.decrypt(bob, dir(alice.public), t) }
        }
        // payload length 0xFFFFFFFF
        val off = ContainerHeader.lengthFor(1) - 4
        val t = c.copyOf(); for (i in 0..3) t[off + i] = 0xFF.toByte()
        expect<DecryptError.Malformed> { Envelope.decrypt(bob, dir(alice.public), t) }
        // non-zero flags
        val f = c.copyOf(); f[11] = 1
        expect<DecryptError.Malformed> { Envelope.decrypt(bob, dir(alice.public), f) }
    }

    @Test
    fun emptyFileSupported() {
        val c = Envelope.encrypt(alice, listOf(bob.public), InnerPayload("", "", ByteArray(0)))
        assertEquals(0, Envelope.decrypt(bob, dir(alice.public), c).payload.content.size)
    }

    @Test
    fun randomFuzzNeverCrashes() {
        val rnd = Random(42)
        val c = Envelope.encrypt(alice, listOf(bob.public), InnerPayload("f", "x/y", ByteArray(64)))
        repeat(3000) {
            val t = when (it % 3) {
                0 -> rnd.nextBytes(rnd.nextInt(0, 400))
                1 -> c.copyOf().also { b -> repeat(rnd.nextInt(1, 6)) { b[rnd.nextInt(b.size)] = rnd.nextInt().toByte() } }
                else -> ContainerHeader.MAGIC + rnd.nextBytes(rnd.nextInt(0, 400))
            }
            try {
                Envelope.decrypt(bob, dir(alice.public), t)
                if (!t.contentEquals(c)) fail("fuzz input accepted")
            } catch (e: DecryptError) {
            }
        }
    }

    @Test
    fun innerPayloadStrictParsing() {
        val good = InnerPayload("n", "a/b", byteArrayOf(1, 2)).encode()
        assertEquals("n", InnerPayload.decode(good).name)
        // invalid UTF-8 in name
        val bad = good.copyOf(); bad[4] = 0xC3.toByte()
        expectFormat { InnerPayload.decode(bad) }
        // trailing byte
        expectFormat { InnerPayload.decode(good + 0) }
        // content length mismatch
        val short = good.copyOf(good.size - 1)
        expectFormat { InnerPayload.decode(short) }
        // control char in mime
        val m = good.copyOf(); m[6] = 0x0A
        expectFormat { InnerPayload.decode(m) }
    }

    @Test
    fun nameClampingRespectsUtf8() {
        val long = "é".repeat(300)
        val c = InnerPayload.clampName(long)
        assertTrue(c.toByteArray().size <= Limits.MAX_NAME_BYTES)
        assertEquals("", InnerPayload.clampMime("bad mime\n"))
        assertEquals("image/png", InnerPayload.clampMime("Image/PNG"))
    }

    @Test
    fun publicIdentityTextRoundTripAndValidation() {
        val t = alice.public.toText()
        assertTrue(t.startsWith("secureshare-id:v1:"))
        val back = PublicIdentity.importValidated(" $t\n")
        assertEquals(alice.public, back)
        assertEquals(16, back.fingerprintGroups().size)
        expectFormat { PublicIdentity.importValidated("secureshare-id:v1:AAAA") }
        expectFormat { PublicIdentity.importValidated("hello") }
        expectFormat { PublicIdentity.importValidated(t.dropLast(2)) }
        // all-zero keys
        val zero = PublicIdentity.fromKeys(ByteArray(32), ByteArray(32))
        expectFormat { PublicIdentity.validate(zero) }
    }

    private val bundleItems = listOf(
        InnerPayload("one.jpg", "image/jpeg", Random(2).nextBytes(5_000)),
        InnerPayload("zwei-ü.png", "image/png", Random(3).nextBytes(7_000)),
        InnerPayload("", "", ByteArray(0)),
    )

    @Test
    fun bundleRoundTripKeepsOrderNamesAndBytes() {
        val c = Envelope.encryptBundle(alice, listOf(bob.public, alice.public), bundleItems)
        assertEquals(ContainerHeader.VERSION_BUNDLE, ParsedContainer.parse(c).header.version)
        assertFalse(String(c, Charsets.ISO_8859_1).contains("one.jpg"))
        for (r in listOf(bob, alice)) {
            val d = Envelope.decrypt(r, dir(alice.public), c)
            assertEquals(bundleItems.map { it.name }, d.items.map { it.name })
            assertEquals(bundleItems.map { it.mime }, d.items.map { it.mime })
            bundleItems.zip(d.items).forEach { (a, b) -> assertArrayEquals(a.content, b.content) }
        }
    }

    @Test
    fun singleFileStaysVersionOne() {
        val c = Envelope.encrypt(alice, listOf(bob.public), item)
        assertEquals(ContainerHeader.VERSION, ParsedContainer.parse(c).header.version)
    }

    @Test
    fun bundleVersionByteCannotBeSwapped() {
        val v1 = Envelope.encrypt(alice, listOf(bob.public), item).also { it[8] = 2 }
        expect<DecryptError.Tampered> { Envelope.decrypt(bob, dir(alice.public), v1) }
        val v2 = Envelope.encryptBundle(alice, listOf(bob.public), bundleItems).also { it[8] = 1 }
        expect<DecryptError.Tampered> { Envelope.decrypt(bob, dir(alice.public), v2) }
    }

    @Test
    fun bundleTamperingAndTruncationRejected() {
        val c = Envelope.encryptBundle(alice, listOf(bob.public), bundleItems)
        for (i in (0 until c.size step 97) + (c.size - 1)) {
            val t = c.copyOf(); t[i] = (t[i].toInt() xor 1).toByte()
            try { Envelope.decrypt(bob, dir(alice.public), t); fail("bit flip at $i accepted") } catch (e: DecryptError) {}
        }
        expect<DecryptError.Malformed> { Envelope.decrypt(bob, dir(alice.public), c.copyOf(c.size - 1)) }
        expect<DecryptError.Malformed> { Envelope.decrypt(bob, dir(alice.public), c + 0) }
    }

    @Test
    fun bundleStrictParsing() {
        val good = BundlePayload.encode(listOf(InnerPayload("n", "a/b", byteArrayOf(1)), InnerPayload("m", "", byteArrayOf(2, 3))))
        assertEquals(2, BundlePayload.decode(good).size)
        for (n in 0 until good.size) expectFormat { BundlePayload.decode(good.copyOf(n)) }
        expectFormat { BundlePayload.decode(good + 0) }
        for (v in listOf(0, 1, 3, 101, 255)) expectFormat { BundlePayload.decode(good.copyOf().also { it[2] = v.toByte() }) }
        expectFormat { BundlePayload.decode(good.copyOf().also { it[0] = 1 }) }
        expectFormat { BundlePayload.decode(good.copyOf().also { it[1] = 1 }) }
        // A huge content length (first item, offset 10) must be refused before any allocation.
        val huge = good.copyOf().also { for (i in 10..13) it[i] = 0x7F }
        expectFormat { BundlePayload.decode(huge) }
    }

    @Test
    fun bundleLimitsEnforced() {
        expect<IllegalArgumentException> { BundlePayload.encode(listOf(item)) }
        val big = InnerPayload("b", "", ByteArray(Limits.MAX_CONTENT_BYTES.toInt()))
        expect<IllegalArgumentException> { BundlePayload.encode(listOf(big, big, InnerPayload("c", "", ByteArray(1)))) }
        // Exactly at the total limit round-trips.
        val c = Envelope.encryptBundle(alice, listOf(bob.public), listOf(big, big))
        assertTrue(c.size <= Limits.MAX_CONTAINER_BYTES)
        assertEquals(2, Envelope.decrypt(bob, dir(alice.public), c).items.size)
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)

    private inline fun <reified T : Throwable> expect(block: () -> Unit) {
        try {
            block(); fail("expected ${T::class.simpleName}")
        } catch (e: Throwable) {
            if (e !is T) throw AssertionError("expected ${T::class.simpleName} got $e", e)
        }
    }

    private fun expectFormat(block: () -> Unit) = expect<FormatException>(block)
}
