package app.secureshare

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.secureshare.crypto.AndroidWrappingKeys
import app.secureshare.crypto.Envelope
import app.secureshare.crypto.IdentityStore
import app.secureshare.crypto.InnerPayload
import app.secureshare.crypto.KeyInvalidatedException
import app.secureshare.crypto.KeystoreAead
import app.secureshare.crypto.KnownSender
import app.secureshare.crypto.Limits
import app.secureshare.crypto.PrivateIdentity
import app.secureshare.crypto.SenderDirectory
import app.secureshare.platform.Outbox
import app.secureshare.platform.SafeImage
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceCryptoTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun keystoreWrappedIdentityRoundTrip() {
        val dir = File(ctx.cacheDir, "test-identity-" + System.nanoTime())
        val store = IdentityStore(dir, AndroidWrappingKeys)
        try {
            val id = store.create(requireAuth = false)
            val level = KeystoreAead.securityLevel(store.header().alias)
            android.util.Log.i("DeviceCryptoTest", "keystore level: $level")
            val loaded = store.load()
            assertEquals(id.public, loaded.public)

            // Real envelope round trip using the reloaded (Keystore-unwrapped) keys.
            val other = PrivateIdentity.generate()
            val c = Envelope.encrypt(loaded, listOf(other.public), InnerPayload("a.bin", "application/x-test", ByteArray(1 shl 20) { it.toByte() }))
            val d = Envelope.decrypt(other, SenderDirectory { KnownSender(loaded.public, "x", true, false, false) }, c)
            assertEquals(1 shl 20, d.payload.content.size)

            // Deleting the Keystore key must surface as "invalidated", never as a silent regenerate.
            KeystoreAead.delete(store.header().alias)
            try { store.load(); fail() } catch (e: KeyInvalidatedException) {}
            assertTrue(store.exists())
        } finally {
            store.destroy(); dir.deleteRecursively()
        }
    }

    /** Largest bundle, inside the app's own heap limit: guards the in-memory (non-streaming) design. */
    @Test
    fun largestBundleRoundTripFitsInMemory() {
        val me = PrivateIdentity.generate()
        val half = (Limits.MAX_BUNDLE_BYTES / 2).toInt()
        val items = listOf(0, 1).map { n -> InnerPayload("$n.bin", "application/x-test", ByteArray(half) { (it + n).toByte() }) }
        val c = Envelope.encryptBundle(me, listOf(me.public), items)
        // The app holds the container while it decrypts, so keep it alive here too.
        val d = Envelope.decrypt(me, SenderDirectory { KnownSender(me.public, "x", true, true, false) }, c)
        assertEquals(2, d.items.size)
        assertArrayEquals(items[1].content, d.items[1].content)
        assertTrue(c.size > Limits.MAX_BUNDLE_BYTES)
    }

    @Test
    fun outboxFileProviderServesExactBytes() {
        val outbox = Outbox(ctx)
        val data = ByteArray(300_000) { (it * 31).toByte() }
        val f = outbox.write(data)
        try {
            assertTrue(f.name.matches(Regex("veil-[0-9a-f]{16}\\.ssenc")))
            val uri = outbox.uriFor(f)
            assertEquals("content", uri.scheme)
            val read = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            assertArrayEquals(data, read)
        } finally {
            f.delete()
        }
    }

    @Test
    fun boundedImageDecode() {
        // A real tiny PNG decodes; garbage does not crash.
        val bmp = android.graphics.Bitmap.createBitmap(64, 32, android.graphics.Bitmap.Config.ARGB_8888)
        val png = java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val out = SafeImage.decode(png)
        assertNotNull(out)
        assertEquals(64, out!!.width)
        assertEquals(null, SafeImage.decode(ByteArray(1000) { 7 }))
        // Pixel bomb: header claims 60000 x 60000 (3.6 gigapixels); must be refused before allocation.
        assertEquals(null, SafeImage.decode(pngWithHeader(60_000, 60_000)))
    }

    private fun pngWithHeader(w: Int, h: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, body: ByteArray) {
            val d = java.io.DataOutputStream(out)
            d.writeInt(body.size)
            val t = type.toByteArray()
            d.write(t); d.write(body)
            val crc = java.util.zip.CRC32().apply { update(t); update(body) }
            d.writeInt(crc.value.toInt())
        }
        val ihdr = java.nio.ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(6).put(0).put(0).put(0).array()
        chunk("IHDR", ihdr)
        chunk("IDAT", java.util.zip.Deflater().let { d -> d.setInput(ByteArray(1024)); d.finish(); val b = ByteArray(2048); b.copyOf(d.deflate(b)) })
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }
}
