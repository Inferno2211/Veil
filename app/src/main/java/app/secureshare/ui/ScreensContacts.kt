package app.secureshare.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.secureshare.platform.QrCode
import app.secureshare.platform.QrScannerView
import app.secureshare.platform.ShareIntents
import java.text.DateFormat
import java.util.Date

@Composable
private fun ImportSources(a: Actions) {
    var paste by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth()) {
        Button(onClick = { a.vm.navigate(Screen.ScanQr) }, modifier = Modifier.weight(1f).padding(end = 4.dp)) { Text("Scan QR") }
        FilledTonalButton(onClick = { paste = true }, modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) { Text("Paste") }
        FilledTonalButton(onClick = a::pickContactFile, modifier = Modifier.weight(1f).padding(start = 4.dp)) { Text("File") }
    }
    if (paste) PasteDialog(onDismiss = { paste = false }) { text ->
        paste = false
        a.vm.beginImport(text, inPersonScan = false)
        a.vm.navigate(Screen.ImportContact)
    }
}

@Composable
private fun PasteDialog(onDismiss: () -> Unit, onImport: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste public identity") },
        text = { OutlinedTextField(text, { text = it.take(400) }, label = { Text("secureshare-id:v1:…") }, minLines = 3) },
        confirmButton = { TextButton(onClick = { onImport(text) }, enabled = text.isNotBlank()) { Text("Import") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Shown while the contacts file cannot be read. Nothing overwrites it without this confirmation. */
@Composable
fun ContactsUnreadableCard(a: Actions) {
    val unreadable by a.vm.session.contactsUnreadable.collectAsState()
    if (!unreadable) return
    var confirm by remember { mutableStateOf(false) }
    InfoCard(
        title = "Your contacts could not be read",
        text = "The file is damaged or unreadable. Veil has left it untouched and will not save over it. " +
            "Restarting the app tries again.",
        warning = true,
    )
    OutlinedButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) { Text("Start a new contact list…") }
    if (confirm) ConfirmDialog(
        "Start a new contact list?",
        "The unreadable file is kept on this phone under another name. You will need to import and verify your contacts again.",
        "Start new list",
        onConfirm = { if (!a.vm.session.setAsideUnreadableContacts()) a.toast("Could not move the old file.") },
        onDismiss = { confirm = false },
        destructive = true,
    )
}

@Composable
fun ContactsScreen(a: Actions) {
    val contacts by a.vm.session.contacts.collectAsState()
    ScreenScaffold("Contacts", a.snackbar, onBack = { a.vm.back() }) {
        ContactsUnreadableCard(a)
        Text("Add someone by importing their public identity, then verify their fingerprint in person or over a trusted call.")
        ImportSources(a)
        if (contacts.isEmpty()) Text("No contacts yet.", style = MaterialTheme.typography.bodySmall)
        contacts.sortedBy { it.nickname.lowercase() }.forEach { c ->
            Card(Modifier.fillMaxWidth().clickable { a.vm.navigate(Screen.ContactDetail(c.localId)) }) {
                Column(Modifier.padding(12.dp)) {
                    Text(c.nickname, style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (c.verified) "Verified" else "Not verified",
                        color = if (c.verified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
fun ImportContactScreen(a: Actions) {
    val st = a.vm.import
    val id = st.identity.value
    var conflictPrompt by remember { mutableStateOf(false) }
    var verifyPrompt by remember { mutableStateOf(false) }
    var replaceId by remember { mutableStateOf<String?>(null) }
    val contacts by a.vm.session.contacts.collectAsState()
    val replacing = st.replaceTarget.value?.let { t -> contacts.firstOrNull { it.localId == t } }
    val done = { savedId: String? ->
        if (savedId != null) {
            val retry = a.vm.decrypt.container != null
            a.vm.back()
            if (a.vm.current == Screen.Contacts && retry) a.vm.back()
            if (retry && a.vm.current == Screen.Decrypt) a.vm.retryDecrypt()
            a.toast("Contact saved.")
        }
    }
    ScreenScaffold(if (replacing != null) "Replace key" else "New contact", a.snackbar, onBack = { a.vm.back() },
        subtitle = if (id != null) "Their fingerprint" else null) {
        st.error.value?.let { InfoCard(it, warning = true) }
        if (id == null) {
            OutlinedButton(onClick = { a.vm.back() }) { Text("Back") }
            return@ScreenScaffold
        }
        if (replacing != null) InfoCard(
            warning = true, title = "Key change for \u201C${replacing.nickname}\u201D",
            text = "Only continue if ${replacing.nickname} told you they changed phones or reset the app. The old key is archived.",
        )
        FingerprintGrid(id.fingerprintGroups())
        OutlinedTextField(
            value = st.nickname.value, onValueChange = { st.nickname.value = it.take(40) },
            label = { Text("Nickname") }, supportingText = { Text("Only stored on this phone") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        Button(
            enabled = st.nickname.value.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp),
            onClick = {
                replaceId = null
                if (a.vm.nicknameConflict() != null) conflictPrompt = true else verifyPrompt = true
            },
        ) { Text("Save contact") }
    }
    val conflict = if (conflictPrompt) a.vm.nicknameConflict() else null
    if (conflict != null) ConfirmDialog(
        "Different key for \u201C${conflict.nickname}\u201D",
        "You already have a contact with this name but a different key. This could be a new phone, or an impostor. " +
            "Replacing archives the old key.",
        "Replace key",
        onConfirm = { replaceId = conflict.localId; verifyPrompt = true },
        onDismiss = { conflictPrompt = false },
        onDismissButton = { a.vm.import.error.value = "Choose a different nickname to save as a separate contact." },
    )
    if (verifyPrompt) ConfirmDialog(
        "Did you check the fingerprint?",
        "Compare the 16 groups above with what ${st.nickname.value.trim()} sees under My identity (in person, on a call, " +
            "or over a chat you trust). Only confirm if every group matches.\n\nYou can save now and verify later, but you can't send to unverified contacts.",
        "They match",
        onConfirm = { done(a.vm.saveImport(markVerified = true, replaceExistingId = replaceId)) },
        onDismiss = { verifyPrompt = false },
        dismissLabel = "Verify later",
        onDismissButton = { done(a.vm.saveImport(markVerified = false, replaceExistingId = replaceId)) },
    )
}

@Composable
fun ContactDetailScreen(a: Actions, localId: String) {
    val contacts by a.vm.session.contacts.collectAsState()
    val c = contacts.firstOrNull { it.localId == localId }
    var verifyDialog by remember { mutableStateOf(false) }
    var deleteDialog by remember { mutableStateOf(false) }
    var renameDialog by remember { mutableStateOf(false) }
    if (c == null) { LaunchedEffect(Unit) { a.vm.back() }; return }
    ScreenScaffold(c.nickname, a.snackbar, onBack = { a.vm.back() }) {
        if (c.verified) InfoCard("Verified. You can send files to this contact.")
        else InfoCard("Not verified. Compare the fingerprint below with ${c.nickname} before sending.", warning = true)
        FingerprintGrid(c.identity.fingerprintGroups())
        Text("Added ${DateFormat.getDateInstance().format(Date(c.addedAtMillis))}", style = MaterialTheme.typography.bodySmall)
        if (c.previousKeys.isNotEmpty()) Text("${c.previousKeys.size} previous key(s) kept to check older files.", style = MaterialTheme.typography.bodySmall)
        if (!c.verified) Button(onClick = { verifyDialog = true }, modifier = Modifier.fillMaxWidth()) { Text("Mark as verified…") }
        else OutlinedButton(onClick = { a.vm.setVerified(localId, false) }, modifier = Modifier.fillMaxWidth()) { Text("Mark as not verified") }
        OutlinedButton(onClick = { renameDialog = true }, modifier = Modifier.fillMaxWidth()) { Text("Rename") }
        OutlinedButton(onClick = {
            a.vm.import.clear(); a.vm.import.replaceTarget.value = localId; a.vm.navigate(Screen.Contacts)
            a.toast("Import the new key for ${c.nickname} (scan, paste or file).")
        }, modifier = Modifier.fillMaxWidth()) { Text("Replace key (new phone)…") }
        OutlinedButton(onClick = { deleteDialog = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete", color = MaterialTheme.colorScheme.error) }
    }
    if (verifyDialog) ConfirmDialog(
        "Verify ${c.nickname}?",
        "Only confirm if ${c.nickname} showed or read you their fingerprint on their own phone, in person or over a call where you recognise them, and all 16 groups match.",
        "They match", onConfirm = { a.vm.setVerified(localId, true) }, onDismiss = { verifyDialog = false },
    )
    if (deleteDialog) ConfirmDialog(
        "Delete ${c.nickname}?", "You will no longer be able to verify files from this contact.", "Delete",
        onConfirm = { a.vm.deleteContact(localId) }, onDismiss = { deleteDialog = false }, destructive = true,
    )
    if (renameDialog) {
        var name by remember { mutableStateOf(c.nickname) }
        AlertDialog(
            onDismissRequest = { renameDialog = false },
            title = { Text("Rename") },
            text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { renameDialog = false; a.vm.rename(localId, name) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renameDialog = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun ScanQrScreen(a: Actions) {
    val ctx = a.activity
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var asked by remember { mutableStateOf(false) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; asked = true }
    LaunchedEffect(Unit) { if (!granted) perm.launch(Manifest.permission.CAMERA) }
    ScreenScaffold("Scan identity QR", a.snackbar, onBack = { a.vm.back() }, scroll = false) {
        if (granted) {
            Text("Point the camera at the QR code on the other person's My identity screen.")
            QrScannerView(Modifier.fillMaxWidth().aspectRatio(1f)) { text ->
                val replace = a.vm.import.replaceTarget.value
                a.vm.beginImport(text, inPersonScan = true)
                a.vm.import.replaceTarget.value = replace
                a.vm.back(); a.vm.navigate(Screen.ImportContact)
            }
        } else {
            InfoCard(if (asked) "Camera permission denied. You can paste the identity text or import a contact file instead." else "Camera permission is needed to scan.")
            if (asked) OutlinedButton(onClick = { perm.launch(Manifest.permission.CAMERA) }) { Text("Ask again") }
            ImportSources(a)
        }
    }
}

@Composable
fun MyIdentityScreen(a: Actions) {
    val me = a.vm.session.identity?.public ?: return
    val text = remember(me) { me.toText() }
    val qr = remember(me) { QrCode.render(text).asImageBitmap() }
    ScreenScaffold("My identity", a.snackbar, onBack = { a.vm.back() }) {
        Text("Others scan this to send you encrypted files. It contains only your PUBLIC keys — never your private keys.")
        Card(Modifier.fillMaxWidth()) {
            Image(qr, contentDescription = "Public identity QR code", modifier = Modifier.fillMaxWidth().aspectRatio(1f).padding(8.dp))
        }
        Text("Your fingerprint", style = MaterialTheme.typography.titleSmall)
        FingerprintGrid(me.fingerprintGroups())
        Text("Read this to your contact so they can verify it matches what they imported.", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = {
                val cm = a.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Veil public identity", text))
                a.toast("Copied public identity.")
            }, modifier = Modifier.weight(1f).padding(end = 4.dp)) { Text("Copy") }
            OutlinedButton(onClick = { a.share(ShareIntents.publicIdentityText(text)) }, modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) { Text("Share") }
            OutlinedButton(onClick = { a.export((text + "\n").toByteArray(), "secureshare-contact.sscontact", "application/octet-stream") },
                modifier = Modifier.weight(1f).padding(start = 4.dp)) { Text("Save file") }
        }
        Text(
            "Sharing this text over chat is fine, but the recipient must still verify the fingerprint with you through a separate trusted channel.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Whole row toggles, not just the box. */
@Composable
fun CheckRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}
