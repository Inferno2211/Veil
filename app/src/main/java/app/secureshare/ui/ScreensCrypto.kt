package app.secureshare.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.secureshare.crypto.DecryptError
import app.secureshare.platform.FileNames

@Composable
fun EncryptScreen(a: Actions) {
    val st = a.vm.encrypt
    val contacts by a.vm.session.contacts.collectAsState()
    val settings by a.vm.session.settings.state.collectAsState()
    val busy = st.busy.value
    val totalSize = st.items.sumOf { it.size ?: 0L }
    val unknownSizes = st.items.any { it.size == null }

    ScreenScaffold("Encrypt", a.snackbar, onBack = { if (!busy) a.vm.back() }) {
        SectionTitle("${st.items.size} item(s) · ${FileNames.humanSize(totalSize)}${if (unknownSizes) "+" else ""}")
        st.items.forEach { item ->
            Text(
                "• ${FileNames.sanitize(item.displayName)}  (${item.size?.let { FileNames.humanSize(it) } ?: "size unknown"})",
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
            )
        }
        if (st.items.size > 1) Text("Each item becomes its own encrypted document.", style = MaterialTheme.typography.bodySmall)

        SectionTitle("Recipients")
        if (contacts.isEmpty()) {
            InfoCard("No contacts yet. Import and verify a contact first.")
            OutlinedButton(onClick = { a.vm.navigate(Screen.Contacts) }) { Text("Open contacts") }
        }
        contacts.forEach { c ->
            val allowed = c.verified || settings.allowUnverifiedRecipients
            val checked = c.localId in st.selected
            Row(
                Modifier.fillMaxWidth().toggleable(value = checked, enabled = allowed && !busy, role = Role.Checkbox) { on ->
                    if (on) st.selected.add(c.localId) else st.selected.remove(c.localId)
                }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, enabled = allowed && !busy, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
                Column {
                    Text(c.nickname)
                    Text(
                        if (c.verified) "Verified" else if (allowed) "NOT verified" else "Not verified — verify before sending",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (c.verified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().toggleable(value = st.includeSelf.value, enabled = !busy, role = Role.Switch) { st.includeSelf.value = it },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Include myself")
                Text("Lets you open your own sent copy later.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = st.includeSelf.value, enabled = !busy, onCheckedChange = null)
        }

        st.error.value?.let { InfoCard(it, warning = true) }

        if (busy) {
            val (done, total) = st.progress.value
            LinearProgressIndicator(progress = { if (total == 0) 0f else done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
            Text("Encrypting ${done + 1} of $total…")
            OutlinedButton(onClick = { a.vm.cancelEncrypt() }, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
        } else if (st.outputs.isNotEmpty()) {
            InfoCard(
                title = "Encrypted ${st.outputs.size} file(s)",
                text = "In WhatsApp (or any app), choose the chat yourself and send it as a document. " +
                    "Veil does not pick or verify the chat recipient. Only the people you selected here can decrypt it.",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = { a.shareEncrypted(st.outputs.toList()) }, modifier = Modifier.weight(1f).height(52.dp)) { Text("Share") }
                FilledTonalButton(onClick = { a.saveEncrypted(st.outputs.toList()) }, modifier = Modifier.weight(1f).height(52.dp)) { Text("Save") }
            }
            OutlinedButton(onClick = { a.vm.home() }, modifier = Modifier.fillMaxWidth()) { Text("Done") }
        } else {
            val canRun = st.items.isNotEmpty() && (st.selected.isNotEmpty() || st.includeSelf.value)
            Button(
                enabled = canRun, modifier = Modifier.fillMaxWidth().height(54.dp),
                onClick = { a.vm.runEncrypt { files -> a.shareEncrypted(files) } },
            ) { Text("Encrypt & share") }
            FilledTonalButton(
                enabled = canRun, modifier = Modifier.fillMaxWidth().height(52.dp),
                onClick = { a.vm.runEncrypt { files -> a.saveEncrypted(files) } },
            ) { Text("Encrypt & save to device") }
        }
    }
}

@Composable
fun DecryptScreen(a: Actions) {
    val st = a.vm.decrypt
    var confirmExport by remember { mutableStateOf(false) }
    ScreenScaffold("Decrypt", a.snackbar, onBack = { a.vm.back() }) {
        if (st.busy.value) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.padding(end = 12.dp)); Text("Checking signature and decrypting…")
            }
        }
        st.otherError.value?.let { InfoCard(it, warning = true) }
        st.error.value?.let { e ->
            InfoCard(e.message ?: "Failed.", warning = true, title = "Cannot open this file")
            if (e is DecryptError.UnknownSender) {
                Text("Sender key ID: ${e.senderIdHex.take(16)}…", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { a.vm.navigate(Screen.Contacts) }, modifier = Modifier.fillMaxWidth()) { Text("Import sender's identity") }
                Button(onClick = { a.vm.retryDecrypt() }, modifier = Modifier.fillMaxWidth()) { Text("Retry") }
            }
        }
        val r = st.result.value
        if (r != null) {
            val s = r.sender
            when {
                s.isSelf -> InfoCard("Signed by you.")
                s.archivedKey -> InfoCard("Signed by an OLD key of “${s.label}” that has since been replaced. Treat with care.", warning = true)
                s.verified -> InfoCard("Signed by “${s.label}” (verified). Not modified.")
                else -> InfoCard("Signed by “${s.label}”, but you have NOT verified this contact's fingerprint.", warning = true)
            }
            Text(MainViewModel.displayName(r), style = MaterialTheme.typography.titleMedium)
            Text(
                "${FileNames.humanSize(r.payload.content.size.toLong())} · ${r.payload.mime.ifEmpty { "unknown type" }} · ${r.recipientCount} recipient(s)",
                style = MaterialTheme.typography.bodySmall,
            )
            val img = st.image.value
            val txt = st.text.value
            when {
                img != null -> ZoomableImage(img)
                txt != null -> Card(Modifier.fillMaxWidth()) {
                    Text(txt.take(20_000), fontFamily = FontFamily.Monospace, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }
                else -> InfoCard("No in-app preview for this file type. You can save a copy to open it elsewhere.")
            }
            Button(onClick = { confirmExport = true }, modifier = Modifier.fillMaxWidth()) { Text("Save decrypted copy…") }
            OutlinedButton(onClick = { a.vm.back() }, modifier = Modifier.fillMaxWidth()) { Text("Close & clear") }
        }
    }
    val r = st.result.value
    if (confirmExport && r != null) ConfirmDialog(
        "Save unencrypted copy?",
        "The saved file is NOT encrypted. Other apps, backups and cloud sync may be able to read it.",
        "Choose location",
        onConfirm = { a.export(r.payload.content, MainViewModel.displayName(r), r.payload.mime) },
        onDismiss = { confirmExport = false },
    )
}

@Composable
private fun ZoomableImage(bmp: android.graphics.Bitmap) {
    var scale by remember(bmp) { mutableFloatStateOf(1f) }
    var offset by remember(bmp) { mutableStateOf(Offset.Zero) }
    val image = remember(bmp) { bmp.asImageBitmap() }
    Box(
        Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 520.dp).clipToBounds()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(bmp) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 8f)
                    offset = if (scale == 1f) Offset.Zero else offset + pan
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = image, contentDescription = "Decrypted image", contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().graphicsLayer {
                scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
            },
        )
    }
}
