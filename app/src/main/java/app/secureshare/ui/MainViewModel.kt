package app.secureshare.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.secureshare.SecureShareApp
import app.secureshare.crypto.ContainerHeader
import app.secureshare.crypto.DecryptError
import app.secureshare.crypto.Decrypted
import app.secureshare.crypto.Envelope
import app.secureshare.crypto.FormatException
import app.secureshare.crypto.InnerPayload
import app.secureshare.crypto.Limits
import app.secureshare.crypto.PublicIdentity
import app.secureshare.data.Contact
import app.secureshare.platform.FileNames
import app.secureshare.platform.InputInfo
import app.secureshare.platform.ReadError
import app.secureshare.platform.SafeImage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Home : Screen
    data object Encrypt : Screen
    data object Decrypt : Screen
    data object Contacts : Screen
    data class ContactDetail(val localId: String) : Screen
    data object ImportContact : Screen
    data object ScanQr : Screen
    data object MyIdentity : Screen
    data object Settings : Screen
    data object About : Screen
}

class EncryptState {
    val items = mutableStateListOf<InputInfo>()
    val selected = mutableStateListOf<String>() // contact localIds
    val includeSelf = mutableStateOf(false)
    val busy = mutableStateOf(false)
    val progress = mutableStateOf(0 to 0)
    val error = mutableStateOf<String?>(null)
    val outputs = mutableStateListOf<File>()
}

class DecryptState {
    val busy = mutableStateOf(false)
    val error = mutableStateOf<DecryptError?>(null)
    val otherError = mutableStateOf<String?>(null)
    val result = mutableStateOf<Decrypted?>(null)
    val image = mutableStateOf<Bitmap?>(null)
    val text = mutableStateOf<String?>(null)
    /** Kept in memory so the user can import an unknown sender and retry. Ciphertext only. */
    var container: ByteArray? = null
    fun clear() {
        result.value = null; image.value = null; text.value = null; error.value = null
        otherError.value = null; container = null
    }
}

/** Pending contact import (from QR, paste or file). */
class ImportState {
    val identity = mutableStateOf<PublicIdentity?>(null)
    val nickname = mutableStateOf("")
    val scannedInPerson = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)
    /** When set, the import replaces this contact's key (key rotation) instead of adding. */
    val replaceTarget = mutableStateOf<String?>(null)
    fun clear() {
        identity.value = null; nickname.value = ""; scannedInPerson.value = false; error.value = null; replaceTarget.value = null
    }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val session = (app as SecureShareApp).session

    val backStack = mutableStateListOf<Screen>(Screen.Home)
    val current get() = backStack.last()
    val encrypt = EncryptState()
    val decrypt = DecryptState()
    val import = ImportState()
    val snackbar = mutableStateOf<String?>(null)

    /** True while an inbound share/view intent is being handled (survives process death via savedState flag). */
    var inboundHandled = false

    /** Decrypted bytes waiting for the user to pick an explicit SAF export destination. */
    var pendingExport: ByteArray? = null

    /** Encrypted outbox files waiting for a folder choice (save without sharing). */
    var pendingSaveFiles: List<File> = emptyList()

    private var encryptJob: Job? = null

    init {
        // Runs immediately when the session locks (even while backgrounded), before any new intent is handled.
        viewModelScope.launch { session.lockEpoch.drop(1).collect { onLocked() } }
    }

    fun navigate(s: Screen) { backStack.add(s) }
    fun back(): Boolean {
        if (backStack.size <= 1) return false
        val leaving = backStack.removeAt(backStack.lastIndex)
        if (leaving == Screen.Decrypt) decrypt.clear()
        if (leaving == Screen.ImportContact || leaving == Screen.Contacts) {
            val keep = if (leaving == Screen.ImportContact) import.replaceTarget.value else null
            import.clear(); import.replaceTarget.value = keep
        }
        if (leaving == Screen.Encrypt && !encrypt.busy.value) resetEncrypt()
        return true
    }
    fun home() { while (backStack.size > 1) back() }

    /** Lock: drop every decrypted preview immediately. */
    fun onLocked() { decrypt.clear(); if (current == Screen.Decrypt) home() }

    // ---- Inbound ------------------------------------------------------------------------

    /** Dispatch by magic bytes, never by extension or declared MIME. */
    fun handleInbound(uris: List<Uri>) {
        viewModelScope.launch {
            val valid = uris.filter { it.scheme == "content" }.distinct().take(MAX_ITEMS)
            if (valid.isEmpty()) { snackbar.value = "Nothing usable was shared (only content:// files are accepted)."; return@launch }
            if (valid.size == 1) {
                val prefix = withContext(Dispatchers.IO) { session.uriReader.readPrefix(valid[0], ContainerHeader.MAGIC.size) }
                if (prefix != null && ContainerHeader.hasMagic(prefix)) {
                    home(); navigate(Screen.Decrypt); decryptUri(valid[0]); return@launch
                }
            }
            home(); startEncrypt(valid)
        }
    }

    // ---- Encrypt ------------------------------------------------------------------------

    fun resetEncrypt() {
        encrypt.items.clear(); encrypt.selected.clear(); encrypt.includeSelf.value = false
        encrypt.error.value = null; encrypt.outputs.clear(); encrypt.progress.value = 0 to 0
    }

    fun startEncrypt(uris: List<Uri>) {
        resetEncrypt()
        viewModelScope.launch {
            val infos = withContext(Dispatchers.IO) {
                uris.take(MAX_ITEMS).mapNotNull { u -> try { session.uriReader.info(u) } catch (e: ReadError) { null } }
            }
            encrypt.items.addAll(infos)
            if (infos.isEmpty()) encrypt.error.value = "None of the selected items could be opened."
            if (uris.size > MAX_ITEMS) snackbar.value = "Only the first $MAX_ITEMS items were added."
            if (current != Screen.Encrypt) navigate(Screen.Encrypt)
        }
    }

    fun recipients(): List<PublicIdentity> {
        val contacts = session.contacts.value.filter { it.localId in encrypt.selected }
        val me = session.identity?.public
        return contacts.map { it.identity } + listOfNotNull(if (encrypt.includeSelf.value) me else null)
    }

    /** Encrypts items one at a time into the outbox; calls [onReady] with outbox files for the chooser. */
    fun runEncrypt(onReady: (List<File>) -> Unit) {
        if (encrypt.busy.value) return
        val me = session.identity ?: return
        val allowUnverified = session.settings.state.value.allowUnverifiedRecipients
        val chosen = session.contacts.value.filter { it.localId in encrypt.selected }
        if (!allowUnverified && chosen.any { !it.verified }) { encrypt.error.value = "Verify every recipient before sending."; return }
        val recips = recipients()
        if (recips.isEmpty()) { encrypt.error.value = "Choose at least one recipient."; return }
        val items = encrypt.items.toList()
        encrypt.busy.value = true; encrypt.error.value = null; encrypt.outputs.clear()
        encryptJob = viewModelScope.launch {
            val produced = mutableListOf<File>()
            try {
                withContext(Dispatchers.IO) {
                    items.forEachIndexed { i, item ->
                        ensureActive()
                        encrypt.progress.value = i to items.size
                        val bytes = session.uriReader.readBounded(item.uri, Limits.MAX_CONTENT_BYTES)
                        val payload = InnerPayload(InnerPayload.clampName(item.displayName), InnerPayload.clampMime(item.mime), bytes)
                        val ct = Envelope.encrypt(me, recips, payload)
                        bytes.fill(0)
                        ensureActive()
                        produced += session.outbox.write(ct)
                    }
                }
                encrypt.progress.value = items.size to items.size
                encrypt.outputs.addAll(produced)
                onReady(produced)
            } catch (e: ReadError) {
                session.outbox.delete(produced); encrypt.error.value = e.message
            } catch (e: kotlinx.coroutines.CancellationException) {
                session.outbox.delete(produced); encrypt.error.value = "Cancelled."
                throw e
            } catch (e: OutOfMemoryError) {
                session.outbox.delete(produced); encrypt.error.value = "Not enough memory for this file."
            } catch (e: Exception) {
                session.outbox.delete(produced); encrypt.error.value = "Encryption failed. Nothing was shared."
            } finally {
                encrypt.busy.value = false
            }
        }
    }

    fun cancelEncrypt() { encryptJob?.cancel() }

    // ---- Decrypt ------------------------------------------------------------------------

    fun decryptUri(uri: Uri) {
        decrypt.clear()
        decrypt.busy.value = true
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { session.uriReader.readBounded(uri, Limits.MAX_CONTAINER_BYTES) }
                if (!ContainerHeader.hasMagic(bytes)) {
                    decrypt.otherError.value = "This is not a Veil encrypted file."
                } else {
                    decrypt.container = bytes
                    runDecrypt()
                }
            } catch (e: ReadError) {
                decrypt.otherError.value = if (e is ReadError.TooLarge) "File is too large to be a Veil file." else e.message
            } finally {
                decrypt.busy.value = false
            }
        }
    }

    fun retryDecrypt() {
        if (decrypt.container == null) return
        viewModelScope.launch { decrypt.busy.value = true; try { runDecrypt() } finally { decrypt.busy.value = false } }
    }

    private suspend fun runDecrypt() {
        val me = session.identity ?: return
        val c = decrypt.container ?: return
        decrypt.error.value = null
        try {
            val d = withContext(Dispatchers.Default) { Envelope.decrypt(me, session.senderDirectory, c) }
            val mime = d.payload.mime
            val content = d.payload.content
            val img = if (mime.startsWith("image/") || mime.isEmpty()) withContext(Dispatchers.Default) { SafeImage.decode(content) } else null
            val txt = if (img == null && mime.startsWith("text/") && content.size <= MAX_TEXT_PREVIEW) {
                try { app.secureshare.crypto.strictUtf8(content) } catch (e: FormatException) { null }
            } else null
            decrypt.result.value = d
            decrypt.image.value = img
            decrypt.text.value = txt
            if (decrypt.error.value == null) decrypt.container = null // no longer needed
        } catch (e: DecryptError) {
            decrypt.error.value = e
        } catch (e: OutOfMemoryError) {
            decrypt.otherError.value = "Not enough memory to open this file."
        }
    }

    // ---- Contacts -----------------------------------------------------------------------

    fun beginImport(text: String, inPersonScan: Boolean) {
        val keepTarget = import.replaceTarget.value
        import.clear()
        import.replaceTarget.value = keepTarget
        try {
            val id = PublicIdentity.importValidated(text)
            if (id == session.identity?.public) { import.error.value = "That is your own identity."; return }
            import.identity.value = id
            import.scannedInPerson.value = inPersonScan
            session.findByIdentity(id)?.let { import.error.value = "Already in your contacts as “${it.nickname}”." }
        } catch (e: FormatException) {
            import.error.value = "Not a valid Veil identity."
        }
    }

    /** Returns the saved contact id, or null with [ImportState.error] set. */
    fun saveImport(markVerified: Boolean, replaceExistingId: String?): String? {
        val id = import.identity.value ?: return null
        val nick = import.nickname.value.trim().take(Contact.MAX_NICKNAME_CHARS)
        if (nick.isEmpty()) { import.error.value = "Enter a nickname."; return null }
        if (session.findByIdentity(id) != null) { import.error.value = "Already in your contacts."; return null }
        val list = session.contacts.value
        val target = replaceExistingId ?: import.replaceTarget.value
        return try {
            if (target != null) {
                // Key change: archive old key, require fresh verification.
                session.updateContact(target) { old ->
                    old.copy(nickname = nick, identity = id, verified = markVerified, previousKeys = (old.previousKeys + old.identity).takeLast(32))
                }
                target
            } else {
                val c = Contact(Contact.newLocalId(), nick, id, markVerified, System.currentTimeMillis())
                session.saveContacts(list + c)
                c.localId
            }
        } catch (e: Exception) {
            import.error.value = "Could not save the contact."; null
        }
    }

    fun nicknameConflict(): Contact? {
        val n = import.nickname.value.trim()
        if (import.replaceTarget.value != null) return null
        return session.contacts.value.firstOrNull { it.nickname.equals(n, ignoreCase = true) }
    }

    fun setVerified(localId: String, v: Boolean) = session.updateContact(localId) { it.copy(verified = v) }
    fun rename(localId: String, name: String) {
        val n = name.trim().take(Contact.MAX_NICKNAME_CHARS)
        if (n.isNotEmpty()) session.updateContact(localId) { it.copy(nickname = n) }
    }
    fun deleteContact(localId: String) {
        session.saveContacts(session.contacts.value.filterNot { it.localId == localId })
        encrypt.selected.remove(localId)
    }

    companion object {
        const val MAX_ITEMS = 20
        const val MAX_TEXT_PREVIEW = 256 * 1024
        fun displayName(d: Decrypted) = FileNames.sanitize(d.payload.name)
    }
}
