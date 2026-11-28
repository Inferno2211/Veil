package app.secureshare.platform

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.nio.ByteBuffer

object QrCode {
    fun render(text: String, sizePx: Int = 768): Bitmap {
        val m = QRCodeWriter().encode(
            text, BarcodeFormat.QR_CODE, sizePx, sizePx,
            mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 2),
        )
        val px = IntArray(m.width * m.height)
        for (y in 0 until m.height) for (x in 0 until m.width) px[y * m.width + x] = if (m[x, y]) Color.BLACK else Color.WHITE
        return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
    }
}

/**
 * In-memory image decoding for decrypted content. No disk cache, no third-party loader. Bounds
 * decoded pixels and rejects absurd dimensions before allocating (decompression / pixel bombs).
 */
object SafeImage {
    const val MAX_SOURCE_PIXELS = 200_000_000L
    const val MAX_DIMENSION = 4096
    const val MAX_OUTPUT_PIXELS = 16_000_000L

    class TooLarge : Exception("image dimensions too large")

    fun decode(bytes: ByteArray, maxOutputPixels: Long = MAX_OUTPUT_PIXELS): Bitmap? = try {
        val src = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
        ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            val w = info.size.width.toLong()
            val h = info.size.height.toLong()
            if (w <= 0 || h <= 0 || w * h > MAX_SOURCE_PIXELS) throw TooLarge()
            var scale = 1.0
            val maxSide = maxOf(w, h)
            if (maxSide > MAX_DIMENSION) scale = MAX_DIMENSION.toDouble() / maxSide
            val px = w * h * scale * scale
            if (px > maxOutputPixels) scale *= Math.sqrt(maxOutputPixels / px)
            if (scale < 1.0) decoder.setTargetSize(maxOf(1, (w * scale).toInt()), maxOf(1, (h * scale).toInt()))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = false
        }
    } catch (e: TooLarge) {
        null
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }
}

object FileNames {
    /** Safe display/export name: no path separators, control chars, leading dots; bounded length. */
    fun sanitize(name: String, fallback: String = "decrypted-file"): String {
        var s = name.substringAfterLast('/').substringAfterLast('\\')
        s = s.filter { it.code >= 0x20 && it != '\u007F' && it !in "<>:\"|?*" && !Character.isISOControl(it) }
        s = s.filterNot { Character.getType(it) == Character.FORMAT.toInt() } // strips RTL overrides etc.
        s = s.trim().trimStart('.').trim()
        if (s.length > 120) {
            val ext = s.substringAfterLast('.', "").take(10)
            s = s.take(100) + if (ext.isNotEmpty()) ".$ext" else ""
        }
        return s.ifEmpty { fallback }
    }

    fun humanSize(n: Long): String = when {
        n < 1024 -> "$n B"
        n < 1024 * 1024 -> "%.1f KiB".format(n / 1024.0)
        else -> "%.1f MiB".format(n / (1024.0 * 1024))
    }
}
