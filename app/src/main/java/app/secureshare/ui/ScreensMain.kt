package app.secureshare.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.first
import app.secureshare.UnlockResult
import app.secureshare.data.SettingsRepository
import app.secureshare.data.ThemeMode
import app.secureshare.platform.AuthGate

const val THREAT_MODEL_SHORT =
    "SecureShare encrypts files on this phone so that only the recipients you choose can open them. " +
        "It works fully offline: no account, no server, no internet permission.\n\n" +
        "It protects files from anyone who gets the attachment or a chat backup without the recipient's keys, and it detects tampering. " +
        "It does not hide who you chat with, file sizes or timing, does not protect your original gallery photos, " +
        "cannot stop a recipient from saving or photographing what you sent, and cannot protect a rooted or compromised phone."

@Composable
fun OnboardingScreen(a: Actions) {
    val canAuth = remember { AuthGate.available(a.activity) }
    var protect by rememberSaveable { mutableStateOf(canAuth) }
    var busy by remember { mutableStateOf(false) }
    ScreenScaffold("Welcome to SecureShare", a.snackbar) {
        Text(THREAT_MODEL_SHORT)
        InfoCard(
            title = "Your keys exist only on this phone",
            text = "Uninstalling, clearing app data, losing the phone, or removing the screen lock can make old files permanently undecryptable. " +
                "There is no recovery service.",
            warning = true,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Protect keys with fingerprint / screen lock")
                Text(
                    if (canAuth) "Recommended. Keys are bound to your device lock via Android Keystore."
                    else "Unavailable: set a screen lock in Android settings first.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = protect, onCheckedChange = { protect = it }, enabled = canAuth)
        }
        if (busy) CircularProgressIndicator()
        Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
            busy = true
            val op = { a.vm.session.create(protect) }
            val finish: (UnlockResult) -> Unit = { r ->
                busy = false
                if (r != UnlockResult.Ok) a.toast("Could not create identity. Nothing was saved.")
            }
            if (protect) {
                a.prompt("Create protected identity",
                    onSuccess = { a.withAuth("Create protected identity", op, finish) },
                    onFailure = { busy = false; it?.let(a::toast) })
            } else a.withAuth("Create identity", op, finish)
        }) { Text("Create my identity") }
    }
}

@Composable
fun UnlockScreen(a: Actions) {
    var busy by remember { mutableStateOf(false) }
    val protected = remember { a.vm.session.protectionEnabled }
    val owner = LocalLifecycleOwner.current
    val unlock = {
        busy = true
        val load = { a.withAuth("Unlock SecureShare", { a.vm.session.unlock() }) { busy = false } }
        // Always require an explicit authentication to unlock. Without this, a Keystore key that is
        // still inside its auth-validity window would unwrap silently and bypass the app lock.
        // If no screen lock exists any more, skip the prompt so the Keystore reports the invalidated key.
        if (protected && AuthGate.available(a.activity)) a.prompt("Unlock SecureShare", onSuccess = { load() }, onFailure = { busy = false; it?.let(a::toast) })
        else load()
    }
    // Auto-prompt once, but only after the activity is actually RESUMED. Prompting while the activity is still
    // coming back from the background (e.g. a share from the gallery) is silently dropped by BiometricPrompt.
    LaunchedEffect(owner) {
        owner.lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        unlock()
    }
    ScreenScaffold("SecureShare is locked", a.snackbar) {
        Text("Authenticate to unlock your keys. Decrypted previews were cleared when the app locked.")
        // Never disabled: if a prompt was dismissed or lost, tapping simply shows a new one.
        Button(onClick = unlock, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Unlock (waiting…)" else "Unlock") }
    }
}

@Composable
fun RecoveryScreen(a: Actions, invalidated: Boolean) {
    var confirm by remember { mutableStateOf(false) }
    ScreenScaffold("Identity unavailable", a.snackbar) {
        InfoCard(
            warning = true,
            text = if (invalidated) "Android has permanently invalidated the key that protects your identity " +
                "(usually because the screen lock was removed or reset). Your private keys cannot be recovered, and files encrypted to you can no longer be opened."
            else "Your identity file could not be read or failed its integrity check. SecureShare will not replace it automatically.",
        )
        Text("You can create a new identity. Contacts will need to import and verify your new public identity again.")
        OutlinedButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete and create a new identity…") }
    }
    if (confirm) ConfirmDialog(
        "Delete identity?", "This deletes your keys and contacts on this phone. It cannot be undone.", "Delete",
        onConfirm = { a.vm.session.resetIdentity() }, onDismiss = { confirm = false }, destructive = true,
    )
}

@Composable
fun HomeScreen(a: Actions) {
    val contacts by a.vm.session.contacts.collectAsState()
    ScreenScaffold("SecureShare", a.snackbar) {
        if (contacts.none { it.verified }) InfoCard(
            title = "Pair first",
            text = "Before you can send, import a contact's public identity and verify their fingerprint. Open Contacts or My identity.",
        )
        SectionTitle("Encrypt")
        Button(onClick = a::pickMedia, modifier = Modifier.fillMaxWidth()) { Text("Encrypt photos / videos") }
        FilledTonalButton(onClick = a::pickFiles, modifier = Modifier.fillMaxWidth()) { Text("Encrypt files") }
        Text("Tip: you can also share from Gallery or Files and pick “Encrypt & share”.", style = MaterialTheme.typography.bodySmall)
        SectionTitle("Decrypt")
        Button(onClick = a::pickEncrypted, modifier = Modifier.fillMaxWidth()) { Text("Open encrypted file (.ssenc)") }
        Text("From WhatsApp: tap the document and choose SecureShare, or Share → SecureShare.", style = MaterialTheme.typography.bodySmall)
        SectionTitle("Keys")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { a.vm.navigate(Screen.Contacts) }, modifier = Modifier.weight(1f)) { Text("Contacts (${contacts.size})") }
            OutlinedButton(onClick = { a.vm.navigate(Screen.MyIdentity) }, modifier = Modifier.weight(1f)) { Text("My identity") }
        }
        OutlinedButton(onClick = { a.vm.navigate(Screen.Settings) }, modifier = Modifier.fillMaxWidth()) { Text("Settings") }
    }
}

@Composable
fun SettingsScreen(a: Actions) {
    val s by a.vm.session.settings.state.collectAsState()
    val repo = a.vm.session.settings
    var protected by remember { mutableStateOf(a.vm.session.protectionEnabled) }
    var outboxCount by remember { mutableIntStateOf(a.vm.session.outbox.count()) }
    var level by remember { mutableStateOf("…") }
    var resetStep by remember { mutableIntStateOf(0) }
    LaunchedEffect(protected) { level = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { a.vm.session.securityLevel() } }
    val canAuth = remember { AuthGate.available(a.activity) }

    ScreenScaffold("Settings", a.snackbar, onBack = { a.vm.back() }) {
        SectionTitle("Security")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Require fingerprint / screen lock")
                Text("Keystore: $level", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = protected, enabled = canAuth || protected, onCheckedChange = { want ->
                a.withAuth("Change protection", { a.vm.session.setProtection(want) }) { r ->
                    if (r == UnlockResult.Ok) protected = want else a.toast("Could not change protection.")
                }
            })
        }
        Text("Lock after leaving the app", style = MaterialTheme.typography.bodyMedium)
        SettingsRepository.LOCK_TIMEOUT_OPTIONS.forEach { sec ->
            RadioRow(if (sec == 0) "Immediately" else if (sec < 60) "$sec seconds" else "${sec / 60} min", s.lockTimeoutSec == sec) {
                repo.update { it.copy(lockTimeoutSec = sec) }
            }
        }
        if (!protected) Text("Locking only applies when protection is on.", style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Allow sending to unverified contacts")
                Text("Not recommended: you may be encrypting to an impostor's key.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = s.allowUnverifiedRecipients, onCheckedChange = { v -> repo.update { it.copy(allowUnverifiedRecipients = v) } })
        }
        SectionTitle("Appearance")
        ThemeMode.entries.forEach { m ->
            RadioRow(m.name.lowercase().replaceFirstChar { it.uppercase() }, s.theme == m) { repo.update { it.copy(theme = m) } }
        }
        SectionTitle("Encrypted outbox")
        Text("$outboxCount encrypted file(s) waiting. They are deleted automatically after 24 hours.")
        OutlinedButton(onClick = { a.vm.session.outbox.clearAll(); outboxCount = 0; a.toast("Outbox cleared.") }) { Text("Clear outbox now") }
        Text("Clearing may break a share that is still uploading.", style = MaterialTheme.typography.bodySmall)
        SectionTitle("About")
        OutlinedButton(onClick = { a.vm.navigate(Screen.About) }) { Text("Threat model & limitations") }
        SectionTitle("Danger zone")
        OutlinedButton(onClick = { resetStep = 1 }) { Text("Delete identity…", color = MaterialTheme.colorScheme.error) }
    }
    if (resetStep == 1) ConfirmDialog(
        "Delete identity?", "Files encrypted to you will become permanently unreadable. Contacts must re-verify a new identity.",
        "Continue", onConfirm = { resetStep = 2 }, onDismiss = { if (resetStep == 1) resetStep = 0 }, destructive = true,
    )
    if (resetStep == 2) ConfirmDialog(
        "Really delete?", "This cannot be undone. There is no backup.", "Delete forever",
        onConfirm = { resetStep = 0; a.vm.home(); a.vm.session.resetIdentity() }, onDismiss = { resetStep = 0 }, destructive = true,
    )
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label)
    }
}

@Composable
fun AboutScreen(a: Actions) {
    ScreenScaffold("Threat model", a.snackbar, onBack = { a.vm.back() }) {
        Text(THREAT_MODEL_SHORT)
        SectionTitle("How it works")
        Text(
            "Each file gets a fresh random 256-bit key. The file is encrypted with AES-256-GCM, and the key is wrapped for each recipient " +
                "with HPKE (X25519, HKDF-SHA256, AES-256-GCM). The sender signs every file with Ed25519, and the app checks that signature " +
                "against a contact you verified before showing anything. All cryptography comes from Google Tink."
        )
        SectionTitle("Limitations")
        Text(
            "• WhatsApp or other apps still see who you send to, when, and the approximate size.\n" +
                "• The file's recipient and sender key IDs are visible and can link files to the same people.\n" +
                "• No forward secrecy: if a recipient's phone and keys are later compromised, past files they received can be opened.\n" +
                "• Delivered files cannot be revoked.\n" +
                "• Private keys are protected at rest by an Android Keystore key, but are decrypted into app memory while unlocked.\n" +
                "• Screenshot blocking and biometric prompts are defense in depth, not guarantees.\n" +
                "• Deleted files may persist in flash storage; secure erasure is not possible.\n" +
                "• A valid signature proves possession of the verified key, not human intent.\n" +
                "• This app has not been independently audited."
        )
    }
}
