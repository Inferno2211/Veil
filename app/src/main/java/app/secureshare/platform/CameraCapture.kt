package app.secureshare.platform

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Takes JPEG photos into memory only. Never use the file or OutputStream variants of takePicture: they
 * write the unencrypted photo to the gallery or to a temporary file.
 */
class PhotoCapture {
    internal val useCase = ImageCapture.Builder().build()

    /** Callbacks run on the main thread. [onPhoto] gets null if the capture failed. */
    fun take(context: android.content.Context, onPhoto: (ByteArray?) -> Unit) {
        try {
            useCase.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val jpeg = try {
                        val buffer = image.planes[0].buffer
                        ByteArray(buffer.remaining()).also { buffer.get(it) }
                    } catch (e: Exception) {
                        null
                    } catch (e: OutOfMemoryError) {
                        null
                    } finally {
                        image.close()
                    }
                    onPhoto(jpeg)
                }

                override fun onError(exception: ImageCaptureException) = onPhoto(null)
            })
        } catch (e: Exception) {
            onPhoto(null)
        }
    }
}

@Composable
fun CameraPreview(capture: PhotoCapture, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }

    DisposableEffect(owner, capture) {
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var disposed = false
        future.addListener({
            if (disposed) return@addListener
            val p = try { future.get() } catch (e: Exception) { return@addListener }
            provider = p
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            previewView.display?.let { capture.useCase.targetRotation = it.rotation }
            try {
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture.useCase)
            } catch (e: Exception) {
                // No usable camera; a capture then reports failure.
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed = true
            provider?.unbindAll()
        }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}
