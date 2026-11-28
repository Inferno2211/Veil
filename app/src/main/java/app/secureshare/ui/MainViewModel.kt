package app.secureshare.ui

import android.app.Application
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
    data object Note : Screen
    data object Camera : Screen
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
    /** With two or more items: put them all in one container (format v2) instead of one each. */
    val asOneFile = mutableStateOf(true)
    val knownSize get() = items.sumOf { it.size ?: 0L }
    val tooBigForOneFile get() = knownSize > Limits.MAX_BUNDLE_BYTES
    val bundling get() = items.size >= Limits.MIN_BUNDLE_ITEMS && asOneFile.value && !tooBigForOneFile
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
    /** Kept in memory so the user can import an unknown sender and retry. Ciphertext only. */
    var container: ByteArray? = null
    fun clear() {
        result.value = null; error.value = null; otherError.value = null; container = null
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

/** Bytes waiting for a "Save as" destination. [plaintext] ones are dropped when the app locks. */
class PendingExport(val bytes: ByteArray, val plaintext: Boolean)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val session = (app as SecureShareApp).session

    val backStack = mutableStateListOf<Screen>(Screen.Home)
    val current get() = backStack.last()
    val encrypt = EncryptState()
    val decrypt = DecryptState()
    val import = ImportState()
    val snackbar = mutableStateOf<String?>(null)

    /** Plaintext made inside Veil. Memory only; cleared when the screen is left and on lock. */
    val note = mutableStateOf("")
    val captures = mutableStateListOf<ByteArray>()

    /** True while an inbound share/view intent is being handled (survives process death via savedState flag). */
    var inboundHandled = false

    /** Waiting for the user to pick an explicit SAF export destination. */
    var pendingExport: PendingExport? = null

    /** Decrypted files waiting for a folder choice ("Save all"). Plaintext: dropped when the app locks. */
    var pendingPlainFiles: List<InnerPayload> = emptyList()

    /** Set when a lock dropped a pending plaintext export, so the picker result can say so. */
    var exportDropped = false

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
        if (leaving == Screen.Note) note.value = ""
        if (leaving == Screen.Camera) captures.clear()
        if (leaving == Screen.ImportContact || leaving == Screen.Contacts) {
            val keep = if (leaving == Screen.ImportContact) import.replaceTarget.value else null
            import.clear(); import.replaceTarget.value = keep
        }
        if (leaving == Screen.Encrypt && !encrypt.busy.value) resetEncrypt()
        return true
    }
    fun home() { while (backStack.size > 1) back() }

    /** Lock: drop every decrypted preview and pending plaintext export immediately. */
    fun onLocked() {
        decrypt.clear()
        if (pendingExport?.plaintext == true) { pendingExport = null; exportDropped = true }
        if (pendingPlainFiles.isNotEmpty()) { pendingPlainFiles = emptyList(); exportDropped = true }
        // Notes and camera photos are plaintext too. References are dropped, not zeroed: a running
        // encryption may still be reading them.
        if (note.value.isNotEmpty() || captures.isNotEmpty() || encrypt.items.any { it.inMemory != null }) {
            encryptJob?.cancel()
            note.value = ""
            captures.clear()
            resetEncrypt()
            home()
        }
        if (current == Screen.Decrypt) home()
    }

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
            if (encrypt.busy.value) { snackbar.value = BUSY_MESSAGE; return@launch }
            home(); startEncrypt(valid)
        }
    }

    // ---- Encrypt ------------------------------------------------------------------------

    fun resetEncrypt() {
        encrypt.items.clear(); encrypt.selected.clear(); encrypt.includeSelf.value = false; encrypt.asOneFile.value = true
        encrypt.error.value = null; encrypt.outputs.clear(); encrypt.progress.value = 0 to 0
    }

    fun startEncrypt(uris: List<Uri>) {
        if (encrypt.busy.value) { snackbar.value = BUSY_MESSAGE; return }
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

    private fun encryptInMemory(items: List<InputInfo>) {
        if (encrypt.busy.value) { snackbar.value = BUSY_MESSAGE; return }
        resetEncrypt()
        encrypt.items.addAll(items)
        navigate(Screen.Encrypt)
    }

    private fun inMemory(name: String, mime: String, bytes: ByteArray) = InputInfo(null, name, bytes.size.toLong(), mime, bytes)

    fun encryptNote() {
        if (note.value.isBlank()) return
        encryptInMemory(listOf(inMemory("note.txt", "text/plain", note.value.toByteArray(Charsets.UTF_8))))
    }

    /** [takenBy] is the identity that was unlocked when the shutter was pressed. */
    fun addCapture(jpeg: ByteArray, takenBy: Any?) {
        // The callback can arrive after a lock or after the user left the camera: drop the photo then.
        if (takenBy == null || session.identity !== takenBy || current != Screen.Camera) return
        val total = captures.sumOf { it.size.toLong() } + jpeg.size
        if (captures.size >= MAX_ITEMS || jpeg.size > Limits.MAX_CONTENT_BYTES || total > Limits.MAX_BUNDLE_BYTES) {
            snackbar.value = "That photo does not fit. Send the ones you have first."
        } else captures.add(jpeg)
    }

    fun encryptCaptures() =
        encryptInMemory(captures.mapIndexed { i, jpeg -> inMemory("veil-photo-${i + 1}.jpg", "image/jpeg", jpeg) })

    fun recipients(): List<PublicIdentity> {
        val contacts = session.contacts.value.filter { it.localId in encrypt.selected }
        val me = session.identity?.public
        return contacts.map { it.identity } + listOfNotNull(if (encrypt.includeSelf.value) me else null)
    }

    /** Encrypts into the outbox, as one bundle or one container per item; calls [onReady] with outbox files for the chooser. */
    fun runEncrypt(onReady: (List<File>) -> Unit) {
        if (encrypt.busy.value) return
        val me = session.identity ?: return
        val allowUnverified = session.settings.state.value.allowUnverifiedRecipients
        val chosen = session.contacts.value.filter { it.localId in encrypt.selected }
        if (!allowUnverified && chosen.any { !it.verified }) { encrypt.error.value = "Verify every recipient before sending."; return }
        val recips = recipients()
        if (recips.isEmpty()) { encrypt.error.value = "Choose at least one recipient."; return }
        val items = encrypt.items.toList()
        val bundle = encrypt.bundling
        encrypt.busy.value = true; encrypt.error.value = null; encrypt.outputs.clear()
        encryptJob = viewModelScope.launch {
            val produced = mutableListOf<File>()
            try {
                withContext(Dispatchers.IO) {
                    fun read(item: InputInfo): InnerPayload {
                        // A copy: the payload is zeroed after use, and the user may encrypt the source again.
                        val bytes = item.inMemory?.copyOf()
                            ?: session.uriReader.readBounded(item.uri ?: throw ReadError.Unavailable(), Limits.MAX_CONTENT_BYTES)
                        return InnerPayload(InnerPayload.clampName(item.displayName), InnerPayload.clampMime(item.mime), bytes)
                    }
                    if (bundle) {
                        val payloads = ArrayList<InnerPayload>(items.size)
                        try {
                            var total = 0L
                            items.forEachIndexed { i, item ->
                                ensureActive()
                                encrypt.progress.value = i to items.size
                                val p = read(item)
                                payloads += p
                                total += p.content.size
                                // Providers may report no size or a wrong one, so check what was actually read.
                                if (total > Limits.MAX_BUNDLE_BYTES) throw BundleTooLarge()
                            }
                            encrypt.progress.value = items.size to items.size
                            val ct = Envelope.encryptBundle(me, recips, payloads)
                            ensureActive()
                            produced += session.outbox.write(ct)
                        } finally {
                            payloads.forEach { it.content.fill(0) }
                        }
                    } else {
                        items.forEachIndexed { i, item ->
                            ensureActive()
                            encrypt.progress.value = i to items.size
                            val payload = read(item)
                            val ct = Envelope.encrypt(me, recips, payload)
                            payload.content.fill(0)
                            ensureActive()
                            produced += session.outbox.write(ct)
                        }
                    }
                }
                encrypt.progress.value = items.size to items.size
                encrypt.outputs.addAll(produced)
                onReady(produced)
            } catch (e: BundleTooLarge) {
                encrypt.error.value = "Together these files are over ${Limits.MAX_BUNDLE_BYTES / (1024 * 1024)} MiB. " +
                    "Turn off “Send as one file”."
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

    private class BundleTooLarge : Exception()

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
            } catch (e: OutOfMemoryError) {
                decrypt.otherError.value = "Not enough memory to open this file."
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
            // Locked, left the screen or opened another file meanwhile: drop the plaintext.
            if (session.identity !== me || decrypt.container !== c) return
            decrypt.result.value = d
            decrypt.container = null // no longer needed
        } catch (e: DecryptError) {
            if (decrypt.container === c) decrypt.error.value = e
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
            import.error.value = if (session.contactsUnreadable.value) "Your contact list could not be read. Open Contacts first."
            else "Could not save the contact."
            null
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
        /** The viewer shows at most this many characters of a text file. */
        const val MAX_NOTE_CHARS = 20_000
        private const val BUSY_MESSAGE = "Finish or cancel the current encryption first."
        fun displayName(item: InnerPayload) = FileNames.sanitize(item.name)
    }
}
