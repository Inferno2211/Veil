package app.secureshare.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.fragment.app.FragmentActivity
import app.secureshare.LockState
import app.secureshare.UnlockResult
import app.secureshare.crypto.InnerPayload
import app.secureshare.platform.AuthGate
import app.secureshare.platform.ShareIntents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ACTION_CREATE_DOCUMENT with a per-call suggested name and MIME type. */
class CreateDocument : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>) =
        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.second.ifEmpty { "application/octet-stream" })
            .putExtra(Intent.EXTRA_TITLE, input.first)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = intent?.data
}

/** Everything screens need that touches the Activity (pickers, prompts, chooser). */
class Actions(
    val activity: FragmentActivity,
    val scope: CoroutineScope,
    val vm: MainViewModel,
    val snackbar: SnackbarHostState,
    private val media: ActivityResultLauncher<PickVisualMediaRequest>,
    private val files: ActivityResultLauncher<Array<String>>,
    private val encryptedFile: ActivityResultLauncher<Array<String>>,
    private val contactFile: ActivityResultLauncher<Array<String>>,
    private val createDoc: ActivityResultLauncher<Pair<String, String>>,
    private val chooser: ActivityResultLauncher<Intent>,
    private val folder: ActivityResultLauncher<Uri?>,
    private val plainFolder: ActivityResultLauncher<Uri?>,
) {
    private fun external() { vm.session.externalFlow = true }

    fun pickMedia() { external(); media.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
    fun pickFiles() { external(); files.launch(arrayOf("*/*")) }
    fun pickEncrypted() { external(); encryptedFile.launch(arrayOf("*/*")) }
    fun pickContactFile() { external(); contactFile.launch(arrayOf("*/*")) }

    fun export(bytes: ByteArray, name: String, mime: String, plaintext: Boolean = false) {
        vm.pendingExport = PendingExport(bytes, plaintext); vm.exportDropped = false
        external(); createDoc.launch(name to mime)
    }

    /** Save several decrypted files into a folder the user picks. */
    fun exportAll(items: List<InnerPayload>) {
        vm.pendingPlainFiles = items; vm.exportDropped = false
        external(); plainFolder.launch(null)
    }

    fun share(intent: Intent) {
        external()
        try { chooser.launch(intent) } catch (e: Exception) { toast("No app available to share with.") }
    }

    /** Save encrypted outbox files without sharing: one file -> "Save as", several -> pick a folder. */
    fun saveEncrypted(files: List<java.io.File>) {
        if (files.isEmpty()) return
        if (files.size == 1) {
            val bytes = try { files[0].readBytes() } catch (e: Exception) { toast("File is no longer in the outbox."); return }
            export(bytes, files[0].name, "application/octet-stream")
        } else {
            vm.pendingSaveFiles = files
            external(); folder.launch(null)
        }
    }

    fun shareEncrypted(files: List<java.io.File>) = share(ShareIntents.encryptedFiles(files.map { vm.session.outbox.uriFor(it) }))

    /** BiometricPrompt; may briefly background the activity (device credential UI), so suppress auto-lock meanwhile. */
    fun prompt(title: String, onSuccess: () -> Unit, onFailure: (String?) -> Unit) {
        vm.session.externalFlow = true
        AuthGate.prompt(activity, title,
            onSuccess = { vm.session.externalFlow = false; onSuccess() },
            onFailure = { vm.session.externalFlow = false; onFailure(it) })
    }

    fun toast(msg: String) { scope.launch { snackbar.showSnackbar(msg) } }

    /**
     * Run a Keystore-backed operation off the main thread. If the auth-bound key needs a fresh
     * authentication, show BiometricPrompt and retry once.
     */
    fun withAuth(title: String, op: () -> UnlockResult, done: (UnlockResult) -> Unit = {}) {
        scope.launch {
            val r = withContext(Dispatchers.IO) { op() }
            if (r != UnlockResult.NeedsAuth) { done(r); return@launch }
            prompt(title, onSuccess = {
                scope.launch { done(withContext(Dispatchers.IO) { op() }) }
            }, onFailure = { msg -> msg?.let { toast(it) }; done(UnlockResult.Failed) })
        }
    }
}

private fun writeTo(context: Context, uri: Uri, data: ByteArray): Boolean = try {
    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(data) } != null
} catch (e: Exception) {
    false
}

private fun delete(context: Context, uri: Uri) {
    try { DocumentsContract.deleteDocument(context.contentResolver, uri) } catch (e: Exception) { }
}

/**
 * Remove the placeholder "Save as" created. The picker can also return an existing file the user chose to
 * overwrite, so delete only when the provider reports a size of exactly zero.
 */
private fun deleteIfEmpty(context: Context, uri: Uri) {
    val empty = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            c.moveToFirst() && !c.isNull(0) && c.getLong(0) == 0L
        } == true
    } catch (e: Exception) {
        false
    }
    if (empty) delete(context, uri)
}

/** Create a new document in a picked folder. The provider renames duplicates; nothing is overwritten. */
private fun createIn(context: Context, tree: Uri, name: String, mime: String, data: () -> ByteArray): Boolean = try {
    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    val doc = DocumentsContract.createDocument(context.contentResolver, parent, mime.ifEmpty { "application/octet-stream" }, name)
    doc != null && writeTo(context, doc, data()).also { ok -> if (!ok) delete(context, doc) }
} catch (e: Exception) {
    false
}

@Composable
fun AppRoot(activity: FragmentActivity, vm: MainViewModel) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val lock by vm.session.lock.collectAsState()

    // A file opened while locked is decrypted as soon as the identity is unlocked.
    LaunchedEffect(lock) {
        if (lock is LockState.Unlocked && vm.decrypt.container != null && vm.decrypt.result.value == null && vm.decrypt.error.value == null) {
            vm.retryDecrypt()
        }
    }
    LaunchedEffect(vm.snackbar.value) { vm.snackbar.value?.let { snackbar.showSnackbar(it); vm.snackbar.value = null } }

    val ready = { vm.session.externalFlow = false }
    val media = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MainViewModel.MAX_ITEMS)) { uris ->
        ready(); if (uris.isNotEmpty()) vm.startEncrypt(uris)
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        ready(); if (uris.isNotEmpty()) vm.startEncrypt(uris)
    }
    val encryptedFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        ready(); if (uri != null) { vm.home(); vm.navigate(Screen.Decrypt); vm.decryptUri(uri) }
    }
    val contactFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        ready()
        if (uri != null) scope.launch {
            val bytes = withContext(Dispatchers.IO) { try { vm.session.uriReader.readBounded(uri, 4096) } catch (e: Exception) { null } }
            if (bytes == null) snackbar.showSnackbar("Could not read that file.")
            else { vm.beginImport(String(bytes, Charsets.UTF_8), inPersonScan = false); vm.navigate(Screen.ImportContact) }
        }
    }

    val lockedMessage = "Veil locked before saving. Nothing was saved."
    val createDoc = rememberLauncherForActivityResult(CreateDocument()) { uri ->
        ready()
        val data = vm.pendingExport?.bytes
        vm.pendingExport = null
        if (uri != null && data != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { writeTo(activity, uri, data) }
            snackbar.showSnackbar(if (ok) "Saved." else "Saving failed.")
        } else if (uri != null && vm.exportDropped) scope.launch {
            withContext(Dispatchers.IO) { deleteIfEmpty(activity, uri) }
            snackbar.showSnackbar(lockedMessage)
        }
    }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { ready() }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        ready()
        val files = vm.pendingSaveFiles
        vm.pendingSaveFiles = emptyList()
        if (tree != null && files.isNotEmpty()) scope.launch {
            val saved = withContext(Dispatchers.IO) {
                files.count { f -> createIn(activity, tree, f.name, "application/octet-stream") { f.readBytes() } }
            }
            snackbar.showSnackbar(if (saved == files.size) "Saved $saved encrypted file(s)." else "Saved $saved of ${files.size} file(s).")
        }
    }
    val plainFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        ready()
        val items = vm.pendingPlainFiles
        vm.pendingPlainFiles = emptyList()
        if (tree != null && items.isNotEmpty()) scope.launch {
            val saved = withContext(Dispatchers.IO) {
                items.count { i -> createIn(activity, tree, MainViewModel.displayName(i), i.mime) { i.content } }
            }
            snackbar.showSnackbar(if (saved == items.size) "Saved $saved file(s)." else "Saved $saved of ${items.size} file(s).")
        } else if (tree != null && vm.exportDropped) scope.launch { snackbar.showSnackbar(lockedMessage) }
    }

    val actions = remember(vm) {
        Actions(activity, scope, vm, snackbar, media, files, encryptedFile, contactFile, createDoc, chooser, folder, plainFolder)
    }

    when (lock) {
        LockState.NoIdentity -> OnboardingScreen(actions)
        LockState.Locked -> UnlockScreen(actions)
        LockState.KeyInvalidated -> RecoveryScreen(actions, invalidated = true)
        LockState.Corrupt -> RecoveryScreen(actions, invalidated = false)
        is LockState.Unlocked -> {
            BackHandler(enabled = vm.backStack.size > 1) { vm.back() }
            when (val s = vm.current) {
                Screen.Home -> HomeScreen(actions)
                Screen.Encrypt -> EncryptScreen(actions)
                Screen.Note -> NoteScreen(actions)
                Screen.Camera -> CameraScreen(actions)
                Screen.Decrypt -> DecryptScreen(actions)
                Screen.Contacts -> ContactsScreen(actions)
                is Screen.ContactDetail -> ContactDetailScreen(actions, s.localId)
                Screen.ImportContact -> ImportContactScreen(actions)
                Screen.ScanQr -> ScanQrScreen(actions)
                Screen.MyIdentity -> MyIdentityScreen(actions)
                Screen.Settings -> SettingsScreen(actions)
                Screen.About -> AboutScreen(actions)
            }
        }
    }
}
