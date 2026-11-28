package app.secureshare.ui

import android.Manifest
import android.content.pm.PackageManager
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.secureshare.platform.CameraPreview
import app.secureshare.platform.FileNames
import app.secureshare.platform.PhotoCapture

/** Asks the keyboard not to learn from what is typed here. A malicious keyboard can ignore this. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun NoLearningKeyboard(content: @Composable () -> Unit) {
    InterceptPlatformTextInput(
        interceptor = { request, next ->
            next.startInputMethod(
                PlatformTextInputMethodRequest { info ->
                    request.createInputConnection(info).also {
                        info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
                },
            )
        },
        content = content,
    )
}

@Composable
fun NoteScreen(a: Actions) {
    val note = a.vm.note
    ScreenScaffold("Text note", a.snackbar, onBack = { a.vm.back() }, subtitle = "Sent as an encrypted text file") {
        NoLearningKeyboard {
            // Held in the ViewModel only: never in saved instance state, and cleared on lock.
            OutlinedTextField(
                value = note.value,
                onValueChange = { note.value = it.take(MainViewModel.MAX_NOTE_CHARS) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 320.dp),
                label = { Text("Your note") },
                supportingText = { Text("${note.value.length} / ${MainViewModel.MAX_NOTE_CHARS}") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
        }
        Button(
            enabled = note.value.isNotBlank(), modifier = Modifier.fillMaxWidth().height(54.dp),
            onClick = { a.vm.encryptNote() },
        ) { Text("Choose recipients") }
    }
}

@Composable
fun CameraScreen(a: Actions) {
    val ctx = a.activity
    val photos = a.vm.captures
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var asked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val capture = remember { PhotoCapture() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; asked = true }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }

    ScreenScaffold("Take photos", a.snackbar, onBack = { a.vm.back() }) {
        if (!granted) {
            InfoCard(if (asked) "Camera permission denied. Allow it to take photos in Veil." else "Camera permission is needed to take photos.")
            if (asked) OutlinedButton(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("Ask again") }
            return@ScreenScaffold
        }
        CameraPreview(capture, Modifier.fillMaxWidth().height(440.dp))
        Button(
            enabled = !busy && photos.size < MainViewModel.MAX_ITEMS, modifier = Modifier.fillMaxWidth().height(54.dp),
            onClick = {
                busy = true
                val owner = a.vm.session.identity
                capture.take(ctx) { jpeg ->
                    busy = false
                    if (jpeg == null) a.toast("Could not take the photo.") else a.vm.addCapture(jpeg, owner)
                }
            },
        ) { Text(if (busy) "Taking…" else "Take photo") }
        if (photos.isNotEmpty()) {
            FilledTonalButton(enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp), onClick = { a.vm.encryptCaptures() }) {
                Text("Use ${photos.size} photo${if (photos.size == 1) "" else "s"} · ${FileNames.humanSize(photos.sumOf { it.size.toLong() })}")
            }
            OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = { photos.removeAt(photos.lastIndex) }) {
                Text("Discard last photo")
            }
        }
        Text(
            "Photos stay in Veil’s memory. They are not saved to your gallery, and are gone if you leave this screen or Veil locks.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
