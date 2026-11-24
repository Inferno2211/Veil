package app.secureshare

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import app.secureshare.ui.AppRoot
import app.secureshare.ui.MainViewModel
import app.secureshare.ui.SecureShareTheme

/**
 * Single activity. Inbound shares/views arrive through the two exported activity-aliases in the
 * manifest; every inbound URI is validated and dispatched by magic bytes in [MainViewModel].
 */
class MainActivity : FragmentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Block screenshots, screen recording and recent-apps thumbnails app-wide.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        enableEdgeToEdge()

        // A fresh ViewModel (first launch or after process death) re-handles the launching intent so an
        // interrupted share resumes; configuration changes keep the ViewModel and skip this.
        if (!vm.inboundHandled) handleIntent(intent)

        setContent {
            val settings by vm.session.settings.state.collectAsState()
            SecureShareTheme(settings.theme) { AppRoot(this, vm) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val uris = try { extractUris(intent) } catch (e: Exception) { emptyList() }
        if (uris.isEmpty()) return
        vm.inboundHandled = true
        vm.handleInbound(uris)
    }

    /** Collects content URIs from VIEW data, EXTRA_STREAM and ClipData. Other schemes are dropped. */
    private fun extractUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val out = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let(out::add)
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(out::add)
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { out.addAll(it.filterNotNull()) }
            else -> return emptyList()
        }
        intent.clipData?.let { clip -> for (i in 0 until minOf(clip.itemCount, MainViewModel.MAX_ITEMS)) clip.getItemAt(i).uri?.let(out::add) }
        return out.filter { it.scheme == "content" && it.authority != app.secureshare.platform.Outbox.AUTHORITY }
    }
}
