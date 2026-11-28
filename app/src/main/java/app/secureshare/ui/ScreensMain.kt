package app.secureshare.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.secureshare.UnlockResult
import app.secureshare.data.SettingsRepository
import app.secureshare.data.ThemeMode
import app.secureshare.platform.AuthGate
import kotlinx.coroutines.flow.first

const val THREAT_MODEL_SHORT =
    "Veil encrypts files on this phone so that only the people you choose can open them. " +
        "It works fully offline: no account, no server, no internet permission.\n\n" +
        "It protects files from anyone who gets the attachment or a chat backup without the recipient's keys, and it detects tampering. " +
        "It does not hide who you chat with, file sizes or timing, does not protect your original gallery photos, " +
        "cannot stop a recipient from saving or photographing what you sent, and cannot protect a rooted or compromised phone."

/** Big centered mark with a soft accent glow, used on onboarding and lock screens. */
@Composable
private fun Hero(icon: ImageVector, title: String, subtitle: String) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(110.dp).clip(CircleShape)
                .background(Brush.radialGradient(listOf(cs.primary.copy(alpha = 0.32f), cs.primary.copy(alpha = 0.08f), Color.Transparent))),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = cs.primary, modifier = Modifier.size(46.dp)) }
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun CenteredPage(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

/** Card-style toggle row. */
@Composable
fun SwitchRow(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
fun Group(content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().border(1.dp, cs.outlineVariant, MaterialTheme.shapes.medium)) {
        Column(content = content)
    }
}

@Composable
fun OnboardingScreen(a: Actions) {
    val canAuth = remember { AuthGate.available(a.activity) }
    var protect by rememberSaveable { mutableStateOf(canAuth) }
    var busy by remember { mutableStateOf(false) }
    CenteredPage {
        Hero(VeilIcons.Lock, "Veil", "Private files over any chat app.\nOffline. No account. No servers.")
        InfoCard(
            "Photos and files are encrypted on this phone so only the people you choose can open them, even if the chat or its backup leaks.",
            positive = true,
        )
        InfoCard(
            title = "Your keys live only on this phone",
            text = "Uninstalling, clearing app data, losing the phone, or removing the screen lock permanently loses access to old files. There is no recovery.",
            warning = true,
        )
        Group {
            SwitchRow(
                "Lock with fingerprint / screen lock",
                if (canAuth) "Recommended. Keys are bound to your device lock." else "Set a screen lock in Android settings first.",
                protect, enabled = canAuth,
            ) { protect = it }
        }
        Button(enabled = !busy, modifier = Modifier.fillMaxWidth().height(54.dp), onClick = {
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
        }) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Get started")
        }
    }
}

@Composable
fun UnlockScreen(a: Actions) {
    var busy by remember { mutableStateOf(false) }
    val protected = remember { a.vm.session.protectionEnabled }
    val owner = LocalLifecycleOwner.current
    val unlock = {
        busy = true
        val load = { a.withAuth("Unlock Veil", { a.vm.session.unlock() }) { busy = false } }
        // Always require an explicit authentication to unlock. Without this, a Keystore key that is
        // still inside its auth-validity window would unwrap silently and bypass the app lock.
        // If no screen lock exists any more, skip the prompt so the Keystore reports the invalidated key.
        if (protected && AuthGate.available(a.activity)) a.prompt("Unlock Veil", onSuccess = { load() }, onFailure = { busy = false; it?.let(a::toast) })
        else load()
    }
    // Auto-prompt once, but only after the activity is actually RESUMED. Prompting while the activity is still
    // coming back from the background (e.g. a share from the gallery) is silently dropped by BiometricPrompt.
    LaunchedEffect(owner) {
        owner.lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        unlock()
    }
    CenteredPage {
        Spacer(Modifier.height(56.dp))
        Hero(VeilIcons.Lock, "Veil is locked", "Decrypted previews were cleared when the app locked.")
        Spacer(Modifier.height(20.dp))
        // Never disabled: if a prompt was dismissed or lost, tapping simply shows a new one.
        Button(onClick = unlock, modifier = Modifier.fillMaxWidth().height(54.dp)) {
            Icon(VeilIcons.LockOpen, null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (busy) "Waiting for authentication…" else "Unlock")
        }
    }
}

@Composable
fun RecoveryScreen(a: Actions, invalidated: Boolean) {
    var confirm by remember { mutableStateOf(false) }
    CenteredPage {
        Hero(VeilIcons.Warning, "Identity unavailable", "Veil never replaces your identity without asking.")
        InfoCard(
            warning = true,
            text = if (invalidated) "Android has permanently invalidated the key that protects your identity " +
                "(usually because the screen lock was removed or reset). Your private keys cannot be recovered, and files encrypted to you can no longer be opened."
            else "Your identity file could not be read or failed its integrity check.",
        )
        Text("You can create a new identity. Your contacts will need to import and verify your new identity again.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Delete and start over…") }
    }
    if (confirm) ConfirmDialog(
        "Delete identity?", "This deletes your keys and contacts on this phone. It cannot be undone.", "Delete",
        onConfirm = { a.vm.session.resetIdentity() }, onDismiss = { confirm = false }, destructive = true,
    )
}

@Composable
fun HomeScreen(a: Actions) {
    val contacts by a.vm.session.contacts.collectAsState()
    val cs = MaterialTheme.colorScheme
    Scaffold(containerColor = cs.background, snackbarHost = { SnackbarHost(a.snackbar) }) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Veil", style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp))
                    val n = contacts.count { it.verified }
                    Text("$n verified contact${if (n == 1) "" else "s"} · offline", style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant)
                }
                IconButton(onClick = { a.vm.navigate(Screen.Settings) }) { Icon(VeilIcons.Settings, "Settings", tint = cs.onSurfaceVariant) }
            }
            val contactsUnreadable by a.vm.session.contactsUnreadable.collectAsState()
            ContactsUnreadableCard(a)
            if (!contactsUnreadable && contacts.none { it.verified }) InfoCard(
                title = "Pair with someone first",
                text = "Show your QR in My identity, or scan theirs in Contacts, then confirm the fingerprint together.",
            )
            SectionTitle("Send")
            ActionCard("Veil photos & videos", "Pick from your gallery", VeilIcons.Photo, a::pickMedia, highlighted = true)
            ActionCard("Veil files", "Documents, PDFs, anything up to 25 MiB", VeilIcons.File, a::pickFiles)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                TileButton("Take photo", VeilIcons.Camera, { a.vm.navigate(Screen.Camera) }, Modifier.weight(1f))
                TileButton("Text note", VeilIcons.Edit, { a.vm.navigate(Screen.Note) }, Modifier.weight(1f))
            }
            SectionTitle("Receive")
            ActionCard("Open a veiled file", "A .ssenc file someone sent you", VeilIcons.LockOpen, a::pickEncrypted)
            Text(
                "Tip: share straight from Gallery with “Veil & share”, and open WhatsApp documents with “Open with Veil”.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            )
            SectionTitle("Keys")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                TileButton("Contacts", VeilIcons.People, { a.vm.navigate(Screen.Contacts) }, Modifier.weight(1f))
                TileButton("My identity", VeilIcons.Qr, { a.vm.navigate(Screen.MyIdentity) }, Modifier.weight(1f))
            }
            Spacer(Modifier.height(24.dp))
        }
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
        Group {
            SwitchRow("Require fingerprint / screen lock", "Keystore: $level", protected, enabled = canAuth || protected) { want ->
                a.withAuth("Change protection", { a.vm.session.setProtection(want) }) { r ->
                    if (r == UnlockResult.Ok) protected = want else a.toast("Could not change protection.")
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                "Lock after leaving the app" + if (!protected) " (only when protection is on)" else "",
                style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp),
            )
            SettingsRepository.LOCK_TIMEOUT_OPTIONS.forEach { sec ->
                RadioRow(if (sec == 0) "Immediately" else if (sec < 60) "$sec seconds" else "${sec / 60} min", s.lockTimeoutSec == sec) {
                    repo.update { it.copy(lockTimeoutSec = sec) }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SwitchRow("Allow sending to unverified contacts", "Not recommended: you may be encrypting to an impostor's key.",
                s.allowUnverifiedRecipients) { v -> repo.update { it.copy(allowUnverifiedRecipients = v) } }
        }
        SectionTitle("Appearance")
        Group {
            ThemeMode.entries.forEach { m ->
                RadioRow(when (m) { ThemeMode.SYSTEM -> "Follow system"; ThemeMode.LIGHT -> "Light"; ThemeMode.DARK -> "Dark (OLED black)" },
                    s.theme == m) { repo.update { it.copy(theme = m) } }
            }
        }
        SectionTitle("Encrypted outbox")
        Group {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$outboxCount encrypted file(s) waiting. They're deleted automatically after 24 hours.")
                Text("Clearing may break a share that is still uploading.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { a.vm.session.outbox.clearAll(); outboxCount = 0; a.toast("Outbox cleared.") }) { Text("Clear outbox now") }
            }
        }
        SectionTitle("About")
        Group {
            TextButton(onClick = { a.vm.navigate(Screen.About) }, modifier = Modifier.fillMaxWidth().padding(4.dp)) {
                Text("Threat model & limitations", modifier = Modifier.weight(1f))
                Icon(VeilIcons.ChevronRight, null)
            }
        }
        SectionTitle("Danger zone")
        OutlinedButton(onClick = { resetStep = 1 }, modifier = Modifier.fillMaxWidth()) {
            Text("Delete identity…", color = MaterialTheme.colorScheme.error)
        }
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
        Modifier.fillMaxWidth().selectable(selected = selected, onClick = onClick, role = Role.RadioButton).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(12.dp))
        Text(label)
    }
}

@Composable
fun AboutScreen(a: Actions) {
    ScreenScaffold("Threat model", a.snackbar, onBack = { a.vm.back() }) {
        Text(THREAT_MODEL_SHORT)
        SectionTitle("How it works")
        Text(
            "Each encrypted document gets a fresh random 256-bit key. It can hold one file or several. It is encrypted with AES-256-GCM, and the key is wrapped for each recipient " +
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
