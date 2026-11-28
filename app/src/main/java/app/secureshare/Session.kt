package app.secureshare

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.secureshare.crypto.AndroidWrappingKeys
import app.secureshare.crypto.FormatException
import app.secureshare.crypto.IdentityCorruptException
import app.secureshare.crypto.IdentityStore
import app.secureshare.crypto.KeyInvalidatedException
import app.secureshare.crypto.KeystoreAead
import app.secureshare.crypto.KnownSender
import app.secureshare.crypto.NeedsAuthException
import app.secureshare.crypto.PrivateIdentity
import app.secureshare.crypto.PublicIdentity
import app.secureshare.crypto.SenderDirectory
import app.secureshare.data.Contact
import app.secureshare.data.ContactStore
import app.secureshare.data.SettingsRepository
import app.secureshare.platform.Outbox
import app.secureshare.platform.UriReader
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface LockState {
    data object NoIdentity : LockState
    data object Locked : LockState
    class Unlocked(val identity: PrivateIdentity) : LockState
    /** Keystore key gone (screen lock removed, data partially cleared). Old files are unrecoverable. */
    data object KeyInvalidated : LockState
    data object Corrupt : LockState
}

sealed interface UnlockResult {
    data object Ok : UnlockResult
    data object NeedsAuth : UnlockResult
    data object Failed : UnlockResult
}

/**
 * App-wide unlocked state. Shared by all activity instances (share targets can start a new
 * activity inside another app's task). Holds private keys only while unlocked.
 */
class Session(app: Application) {
    val settings = SettingsRepository(app)
    val outbox = Outbox(app)
    val uriReader = UriReader(app)
    private val identityStore = IdentityStore(File(app.filesDir, "identity"), AndroidWrappingKeys)
    private val contactStore = ContactStore(File(app.filesDir, "contacts.bin"))

    private val _lock = MutableStateFlow<LockState>(if (identityStore.exists()) LockState.Locked else LockState.NoIdentity)
    val lock: StateFlow<LockState> = _lock.asStateFlow()

    private val _contacts = MutableStateFlow<List<Contact>>(emptyList())
    val contacts: StateFlow<List<Contact>> = _contacts.asStateFlow()

    /** The contacts file exists but could not be read. The UI warns; nothing writes over it. */
    private val _contactsUnreadable = MutableStateFlow(false)
    val contactsUnreadable: StateFlow<Boolean> = _contactsUnreadable.asStateFlow()

    /** Incremented on every lock so screens can drop decrypted previews. */
    private val _lockEpoch = MutableStateFlow(0)
    val lockEpoch: StateFlow<Int> = _lockEpoch.asStateFlow()

    val identity: PrivateIdentity? get() = (_lock.value as? LockState.Unlocked)?.identity

    val protectionEnabled: Boolean
        get() = try { identityStore.exists() && identityStore.header().requireAuth } catch (e: Exception) { true }

    fun securityLevel(): String = try { KeystoreAead.securityLevel(identityStore.header().alias) } catch (e: Exception) { "Unavailable" }

    fun create(requireAuth: Boolean): UnlockResult = try {
        val id = identityStore.create(requireAuth)
        contactStore.delete() // stale contacts from an earlier identity cannot be decrypted anyway
        _contacts.value = emptyList()
        _contactsUnreadable.value = false
        _lock.value = LockState.Unlocked(id)
        UnlockResult.Ok
    } catch (e: NeedsAuthException) {
        identityStore.destroy()
        UnlockResult.NeedsAuth
    } catch (e: Exception) {
        identityStore.destroy()
        UnlockResult.Failed
    }

    fun unlock(): UnlockResult {
        if (_lock.value is LockState.Unlocked) return UnlockResult.Ok
        return try {
            val id = identityStore.load()
            _contacts.value = try {
                contactStore.load(id.dataAead)
            } catch (e: FormatException) {
                emptyList() // trust nothing from it, but keep the file (see contactsUnreadable)
            }
            _contactsUnreadable.value = contactStore.unreadable
            _lock.value = LockState.Unlocked(id)
            UnlockResult.Ok
        } catch (e: NeedsAuthException) {
            UnlockResult.NeedsAuth
        } catch (e: KeyInvalidatedException) {
            _lock.value = LockState.KeyInvalidated
            UnlockResult.Failed
        } catch (e: IdentityCorruptException) {
            _lock.value = LockState.Corrupt
            UnlockResult.Failed
        } catch (e: Exception) {
            _lock.value = LockState.Corrupt
            UnlockResult.Failed
        }
    }

    fun lockNow() {
        if (_lock.value is LockState.Unlocked && protectionEnabled) {
            _lock.value = LockState.Locked
            _contacts.value = emptyList()
            _lockEpoch.value++
        }
    }

    /** Re-encrypt identity under a new Keystore key with/without device-lock binding. */
    fun setProtection(requireAuth: Boolean): UnlockResult {
        val id = identity ?: return UnlockResult.Failed
        return try {
            identityStore.rewrap(id, requireAuth)
            UnlockResult.Ok
        } catch (e: NeedsAuthException) {
            UnlockResult.NeedsAuth
        } catch (e: Exception) {
            UnlockResult.Failed
        }
    }

    /** Explicit, user-confirmed only. Never called automatically on failure. */
    fun resetIdentity() {
        identityStore.destroy()
        contactStore.delete()
        outbox.clearAll()
        _contacts.value = emptyList()
        _contactsUnreadable.value = false
        _lock.value = LockState.NoIdentity
        _lockEpoch.value++
    }

    // ---- Contacts -----------------------------------------------------------------------

    fun saveContacts(list: List<Contact>) {
        val id = identity ?: throw IllegalStateException("locked")
        contactStore.save(id.dataAead, list)
        _contacts.value = list
    }

    /** Explicit, user-confirmed only: keep a copy of the unreadable file and start an empty list. */
    fun setAsideUnreadableContacts(): Boolean = try {
        contactStore.setAside()
        _contactsUnreadable.value = false
        true
    } catch (e: Exception) {
        false
    }

    fun updateContact(localId: String, f: (Contact) -> Contact) =
        saveContacts(_contacts.value.map { if (it.localId == localId) f(it) else it })

    fun findByIdentity(p: PublicIdentity): Contact? = _contacts.value.firstOrNull { it.identity == p }

    val senderDirectory = SenderDirectory { sid ->
        val me = identity?.public
        if (me != null && me.id.contentEquals(sid)) return@SenderDirectory KnownSender(me, "You", true, isSelf = true, archivedKey = false)
        for (c in _contacts.value) {
            if (c.identity.id.contentEquals(sid)) return@SenderDirectory KnownSender(c.identity, c.nickname, c.verified, false, false)
        }
        for (c in _contacts.value) {
            c.previousKeys.firstOrNull { it.id.contentEquals(sid) }?.let {
                return@SenderDirectory KnownSender(it, c.nickname, false, false, archivedKey = true)
            }
        }
        null
    }

    // ---- Background lock ----------------------------------------------------------------

    private var stoppedAt = 0L
    /** Set while a system picker / chooser we launched is in front, to avoid locking mid-flow. */
    @Volatile var externalFlow = false

    fun attachLifecycle() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                stoppedAt = SystemClock.elapsedRealtime()
                android.util.Log.i(TAG, "background: externalFlow=$externalFlow timeout=${settings.state.value.lockTimeoutSec} protected=$protectionEnabled state=${_lock.value::class.simpleName}")
                if (!externalFlow && settings.state.value.lockTimeoutSec == 0) lockNow()
            }

            override fun onStart(owner: LifecycleOwner) {
                if (stoppedAt == 0L) return
                val elapsed = (SystemClock.elapsedRealtime() - stoppedAt) / 1000
                val timeout = settings.state.value.lockTimeoutSec.toLong()
                val limit = if (externalFlow) maxOf(timeout, EXTERNAL_FLOW_GRACE_SEC) else timeout
                externalFlow = false
                android.util.Log.i(TAG, "foreground: elapsed=$elapsed limit=$limit")
                if (elapsed >= limit) lockNow()
            }
        })
    }

    companion object {
        const val EXTERNAL_FLOW_GRACE_SEC = 300L
        private const val TAG = "SecureShare" // debug builds only; release strips Log.i (proguard-rules.pro)
    }
}

class SecureShareApp : Application() {
    lateinit var session: Session
        private set

    override fun onCreate() {
        super.onCreate()
        session = Session(this)
        session.outbox.cleanup()
        session.attachLifecycle()
    }
}
