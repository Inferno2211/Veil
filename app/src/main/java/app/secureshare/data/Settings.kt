package app.secureshare.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class SettingsState(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Seconds in background before locking; 0 = immediately. */
    val lockTimeoutSec: Int = 0,
    val allowUnverifiedRecipients: Boolean = false,
)

/** Non-secret preferences only. No file names, URIs, keys or history are ever stored here. */
class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<SettingsState> = _state.asStateFlow()

    private fun read() = SettingsState(
        theme = ThemeMode.entries.getOrElse(prefs.getInt("theme", 0)) { ThemeMode.SYSTEM },
        lockTimeoutSec = prefs.getInt("lockTimeoutSec", 0).coerceIn(0, 600),
        allowUnverifiedRecipients = prefs.getBoolean("allowUnverified", false),
    )

    fun update(f: (SettingsState) -> SettingsState) {
        val s = f(_state.value)
        prefs.edit {
            putInt("theme", s.theme.ordinal)
            putInt("lockTimeoutSec", s.lockTimeoutSec)
            putBoolean("allowUnverified", s.allowUnverifiedRecipients)
        }
        _state.value = s
    }

    companion object {
        val LOCK_TIMEOUT_OPTIONS = listOf(0, 30, 60, 300)
    }
}
