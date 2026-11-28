package app.secureshare.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.input.pointer.positionChanged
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
import app.secureshare.crypto.FormatException
import app.secureshare.crypto.InnerPayload
import app.secureshare.crypto.Limits
import app.secureshare.crypto.strictUtf8
import app.secureshare.platform.FileNames
import app.secureshare.platform.SafeImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun EncryptScreen(a: Actions) {
    val st = a.vm.encrypt
    val contacts by a.vm.session.contacts.collectAsState()
    val settings by a.vm.session.settings.state.collectAsState()
    val busy = st.busy.value
    val totalSize = st.knownSize
    val bundle = st.bundling
    val unknownSizes = st.items.any { it.size == null }

    ScreenScaffold("Encrypt", a.snackbar, onBack = { if (!busy) a.vm.back() }) {
        SectionTitle("${st.items.size} item(s) · ${FileNames.humanSize(totalSize)}${if (unknownSizes) "+" else ""}")
        st.items.forEach { item ->
            Text(
                "• ${FileNames.sanitize(item.displayName)}  (${item.size?.let { FileNames.humanSize(it) } ?: "size unknown"})",
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
            )
        }
        if (st.items.size > 1) {
            val tooBig = st.tooBigForOneFile
            Group {
                SwitchRow(
                    "Send as one file",
                    when {
                        tooBig -> "Over ${FileNames.humanSize(Limits.MAX_BUNDLE_BYTES)} in total, so each item is sent separately."
                        bundle -> "All ${st.items.size} items in one encrypted document. The recipient needs Veil 0.3 or later."
                        else -> "Off: each item becomes its own encrypted document."
                    },
                    checked = bundle,
                    enabled = !tooBig && !busy && st.outputs.isEmpty(),
                ) { st.asOneFile.value = it }
            }
        }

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
            Text(
                when {
                    done >= total -> "Encrypting…"
                    bundle -> "Adding ${done + 1} of $total…"
                    else -> "Encrypting ${done + 1} of $total…"
                },
            )
            OutlinedButton(onClick = { a.vm.cancelEncrypt() }, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
        } else if (st.outputs.isNotEmpty()) {
            InfoCard(
                title = if (bundle) "Encrypted ${st.items.size} items into one file" else "Encrypted ${st.outputs.size} file(s)",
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
    // The files awaiting the "unencrypted copy" confirmation.
    // Keyed on the result so a dialog opened for one file never returns for another.
    var confirmExport by remember(st.result.value) { mutableStateOf<List<InnerPayload>?>(null) }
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
            val count = r.items.size
            if (count == 1) {
                ItemHeader(r.items[0], r.recipientCount)
                ItemPreview(r.items[0], SafeImage.MAX_OUTPUT_PIXELS, Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 520.dp))
                Button(onClick = { confirmExport = r.items }, modifier = Modifier.fillMaxWidth()) { Text("Save decrypted copy…") }
            } else key(r) {
                val pager = rememberPagerState { count }
                Text("${pager.currentPage + 1} of $count · swipe to see more", style = MaterialTheme.typography.labelLarge)
                // Only the visible page (and its neighbour while swiping) is composed, so only those are decoded.
                HorizontalPager(pager, Modifier.fillMaxWidth(), pageSpacing = 12.dp, verticalAlignment = Alignment.Top) { page ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ItemHeader(r.items[page], r.recipientCount)
                        ItemPreview(r.items[page], PAGE_PIXELS, Modifier.fillMaxWidth().height(420.dp))
                    }
                }
                Button(onClick = { confirmExport = listOf(r.items[pager.currentPage]) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Save this one…")
                }
                FilledTonalButton(onClick = { confirmExport = r.items }, modifier = Modifier.fillMaxWidth()) { Text("Save all $count…") }
            }
            OutlinedButton(onClick = { a.vm.back() }, modifier = Modifier.fillMaxWidth()) { Text("Close & clear") }
        }
    }
    val chosen = confirmExport
    if (chosen != null) ConfirmDialog(
        if (chosen.size == 1) "Save unencrypted copy?" else "Save ${chosen.size} unencrypted copies?",
        "Saved files are NOT encrypted. Other apps, backups and cloud sync may be able to read them.",
        "Choose location",
        onConfirm = {
            val one = chosen.singleOrNull()
            if (one != null) a.export(one.content, MainViewModel.displayName(one), one.mime, plaintext = true) else a.exportAll(chosen)
        },
        onDismiss = { confirmExport = null },
    )
}

@Composable
private fun ItemHeader(item: InnerPayload, recipientCount: Int) {
    Column {
        Text(MainViewModel.displayName(item), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            "${FileNames.humanSize(item.content.size.toLong())} · ${item.mime.ifEmpty { "unknown type" }} · $recipientCount recipient(s)",
            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

private class Preview(val image: android.graphics.Bitmap?, val text: String?)

/** Decodes in memory, only while on screen. Leaving the composition drops the bitmap. */
@Composable
private fun ItemPreview(item: InnerPayload, maxPixels: Long, modifier: Modifier) {
    val preview by produceState<Preview?>(null, item) {
        value = withContext(Dispatchers.Default) {
            val image = if (item.mime.startsWith("image/") || item.mime.isEmpty()) SafeImage.decode(item.content, maxPixels) else null
            val text = if (image == null && item.mime.startsWith("text/") && item.content.size <= MAX_TEXT_PREVIEW) {
                try { strictUtf8(item.content) } catch (e: FormatException) { null }
            } else null
            Preview(image, text)
        }
    }
    val p = preview
    when {
        p == null -> Box(modifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        p.image != null -> ZoomableImage(p.image, modifier)
        p.text != null -> Card(modifier) {
            Text(
                p.text.take(20_000), fontFamily = FontFamily.Monospace,
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(12.dp), style = MaterialTheme.typography.bodySmall,
            )
        }
        else -> Box(modifier, contentAlignment = Alignment.Center) {
            InfoCard("No in-app preview for this file type. You can save a copy to open it elsewhere.")
        }
    }
}

private const val MAX_TEXT_PREVIEW = 256 * 1024
/** Smaller than the single-image limit: two pages are decoded at once during a swipe. */
private const val PAGE_PIXELS = 6_000_000L

/** Pinch to zoom, drag to pan when zoomed. An unzoomed one-finger drag is left to the pager and page scroll. */
@Composable
private fun ZoomableImage(bmp: android.graphics.Bitmap, modifier: Modifier) {
    var scale by remember(bmp) { mutableFloatStateOf(1f) }
    var offset by remember(bmp) { mutableStateOf(Offset.Zero) }
    val image = remember(bmp) { bmp.asImageBitmap() }
    Box(
        modifier.clipToBounds()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(bmp) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (scale > 1f || event.changes.count { it.pressed } > 1) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 8f)
                            offset = if (scale == 1f) Offset.Zero else offset + event.calculatePan()
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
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
