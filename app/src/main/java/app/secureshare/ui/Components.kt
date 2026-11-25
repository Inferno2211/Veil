package app.secureshare.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Page with a large title header, optional back arrow, and a scrolling column body. */
@Composable
fun ScreenScaffold(
    title: String,
    snackbar: SnackbarHostState,
    onBack: (() -> Unit)? = null,
    scroll: Boolean = true,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        val m = Modifier.padding(pad).fillMaxSize().let { if (scroll) it.verticalScroll(rememberScrollState()) else it }
        Column(m.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp)) {
                        Icon(VeilIcons.Back, contentDescription = "Back")
                    }
                }
            }
            Column(Modifier.padding(bottom = 4.dp)) {
                Text(title, style = MaterialTheme.typography.headlineMedium)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Soft tinted callout. */
@Composable
fun InfoCard(text: String, warning: Boolean = false, title: String? = null, positive: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg, accent, icon) = when {
        warning -> Quad(cs.errorContainer, cs.onErrorContainer, cs.error, VeilIcons.Warning)
        positive -> Quad(cs.primaryContainer, cs.onPrimaryContainer, cs.primary, VeilIcons.Check)
        else -> Quad(cs.surfaceContainerHigh, cs.onSurface, cs.primary, null)
    }
    Surface(color = bg, contentColor = fg, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
            if (icon != null) {
                Icon(icon, null, tint = accent, modifier = Modifier.padding(end = 12.dp, top = 1.dp).size(20.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (title != null) Text(title, style = MaterialTheme.typography.titleSmall)
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private data class Quad(val a: Color, val b: Color, val c: Color, val d: ImageVector?)

/** Large tappable card with an accent icon badge. */
@Composable
fun ActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val border = if (highlighted) Brush.linearGradient(listOf(cs.primary.copy(alpha = 0.7f), cs.secondary.copy(alpha = 0.5f)))
    else Brush.linearGradient(listOf(cs.outlineVariant, cs.outlineVariant))
    Surface(
        color = cs.surfaceContainer, shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
            .border(1.dp, border, MaterialTheme.shapes.large).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Icon(VeilIcons.ChevronRight, null, tint = cs.onSurfaceVariant)
        }
    }
}

/** Small square tile for secondary navigation. */
@Composable
fun TileButton(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainer, shape = MaterialTheme.shapes.medium,
        modifier = modifier.clip(MaterialTheme.shapes.medium).border(1.dp, cs.outlineVariant, MaterialTheme.shapes.medium)
            .clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(vertical = 16.dp, horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = cs.primary, modifier = Modifier.size(24.dp))
            Spacer(Modifier.height(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

@Composable
fun IconBadge(icon: ImageVector, size: Int = 46) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(cs.primaryContainer),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = cs.primary, modifier = Modifier.size((size * 0.5).dp)) }
}

@Composable
fun FingerprintGrid(groups: List<String>) {
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().border(1.dp, cs.outlineVariant, MaterialTheme.shapes.medium)) {
        Column(Modifier.padding(vertical = 16.dp, horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            groups.chunked(4).forEach { row ->
                Row {
                    row.forEachIndexed { i, g ->
                        if (i > 0) Spacer(Modifier.width(14.dp))
                        Text(g, fontFamily = FontFamily.Monospace, fontSize = 19.sp, fontWeight = FontWeight.Medium,
                            color = if (i % 2 == 0) cs.onSurface else cs.primary)
                    }
                }
            }
        }
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
    dismissLabel: String = "Cancel",
    onDismissButton: (() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm() }) {
                Text(confirm, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = { onDismiss(); onDismissButton?.invoke() }) { Text(dismissLabel) } },
    )
}

@Composable
fun SectionTitle(t: String) = Text(
    t.uppercase(), style = MaterialTheme.typography.labelMedium, letterSpacing = 1.2.sp,
    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp),
)

val NoPadding = PaddingValues(0.dp)

