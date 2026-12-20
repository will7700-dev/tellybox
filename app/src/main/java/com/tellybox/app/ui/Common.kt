package com.tellybox.app.ui

import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.material3.OutlinedTextField as M3TextField
import androidx.compose.material3.darkColorScheme as m3DarkColorScheme

val Accent = Color(0xFF4FC3F7)
val Background = Color(0xFF0E1116)
val Panel = Color(0xFF161B22)
val PanelHigh = Color(0xFF222A35)
val Dim = Color(0xFF9AA4B2)
val ErrorRed = Color(0xFFFF6B6B)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val tvScheme = darkColorScheme(
        primary = Accent, onPrimary = Color.Black,
        background = Background, surface = Panel, surfaceVariant = PanelHigh,
        onSurface = Color.White, onSurfaceVariant = Dim,
    )
    MaterialTheme(colorScheme = tvScheme) {
        M3Theme(colorScheme = m3DarkColorScheme(primary = Accent, background = Background, surface = Panel)) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                colors = SurfaceDefaults.colors(containerColor = Background, contentColor = Color.White),
            ) { content() }
        }
    }
}

/** Current time, ticking every [periodMs]. */
@Composable
fun rememberNow(periodMs: Long = 30_000): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(periodMs)
            value = System.currentTimeMillis()
        }
    }
    return now
}

@Composable
fun rememberTimeFormat(): (Long) -> String {
    val ctx = LocalContext.current
    val is24 = DateFormat.is24HourFormat(ctx)
    val f = remember(is24) { SimpleDateFormat(if (is24) "HH:mm" else "h:mm a", Locale.getDefault()) }
    return { f.format(Date(it)) }
}

fun formatDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

fun formatShift(min: Int): String = when {
    min == 0 -> "none"
    else -> (if (min > 0) "+" else "-") + "%d:%02d".format(kotlin.math.abs(min) / 60, kotlin.math.abs(min) % 60)
}

@Composable
fun TvItem(
    headline: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    supporting: String? = null,
    trailing: String? = null,
    dim: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    ListItem(
        selected = selected,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.then(if (dim) Modifier.alpha(0.5f) else Modifier),
        headlineContent = { Text(headline, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = supporting?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = trailing?.let { { Text(it, maxLines = 1) } },
    )
}

@Composable
fun TvButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = modifier, enabled = enabled) { Text(text) }
}

@Composable
fun FocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    focusedScale: Float = 1.02f,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) PanelHigh else Color.Transparent,
            contentColor = Color.White,
            focusedContainerColor = Color(0xFF2E3B4E),
            focusedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = focusedScale),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(2.dp, Accent), shape = RoundedCornerShape(8.dp)),
        ),
    ) { content() }
}

@Composable
fun Logo(url: String?, modifier: Modifier = Modifier) {
    if (url.isNullOrBlank()) {
        Box(modifier.background(PanelHigh, RoundedCornerShape(6.dp)))
    } else {
        AsyncImage(model = url, contentDescription = null, modifier = modifier, contentScale = ContentScale.Fit)
    }
}

@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.2f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(Accent))
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = Accent, modifier = modifier.padding(bottom = 8.dp))
}

@Composable
fun TvDialog(onDismiss: () -> Unit, width: Dp = 640.dp, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.width(width).heightIn(max = 640.dp),
            shape = RoundedCornerShape(16.dp),
            colors = SurfaceDefaults.colors(containerColor = Panel, contentColor = Color.White),
        ) {
            Column(Modifier.padding(24.dp), content = content)
        }
    }
}

/** A field that opens the on-screen keyboard in a dialog when clicked (works well with a remote). */
@Composable
fun TvTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    var editing by remember { mutableStateOf(false) }
    FocusCard(onClick = { editing = true }, modifier = modifier.fillMaxWidth(), selected = true) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Dim)
            val shown = when {
                value.isEmpty() -> placeholder
                password -> "•".repeat(value.length)
                else -> value
            }
            Text(shown, style = MaterialTheme.typography.bodyLarge, color = if (value.isEmpty()) Dim else Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (editing) {
        TextEntryDialog(label, value, password, keyboardType,
            onDismiss = { editing = false },
            onDone = { onValueChange(it); editing = false })
    }
}

@Composable
fun TextEntryDialog(
    title: String,
    initial: String,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    error: String? = null,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    var text by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    TvDialog(onDismiss) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(12.dp))
        M3TextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Done,
                keyboardType = if (password && keyboardType == KeyboardType.Text) KeyboardType.Password else keyboardType,
            ),
            keyboardActions = KeyboardActions(onDone = { onDone(text.text) }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        error?.let { Text(it, color = ErrorRed, modifier = Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("OK") { onDone(text.text) }
            TvButton("Cancel", onClick = onDismiss)
        }
        LaunchedEffect(Unit) {
            delay(100)
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
    }
}

@Composable
fun <T> PickerDialog(
    title: String,
    items: List<T>,
    label: (T) -> String,
    onDismiss: () -> Unit,
    selected: ((T) -> Boolean)? = null,
    onPick: (T) -> Unit,
) {
    val start = selected?.let { s -> items.indexOfFirst(s) }?.coerceAtLeast(0) ?: 0
    val state = rememberLazyListState((start - 3).coerceAtLeast(0))
    val focus = remember { FocusRequester() }
    TvDialog(onDismiss) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 12.dp))
        LazyColumn(state = state, modifier = Modifier.heightIn(max = 480.dp)) {
            itemsIndexed(items) { i, item ->
                TvItem(
                    label(item),
                    selected = selected?.invoke(item) == true,
                    modifier = if (i == start) Modifier.focusRequester(focus) else Modifier,
                ) { onPick(item) }
            }
        }
        LaunchedEffect(Unit) { delay(50); runCatching { focus.requestFocus() } }
    }
}

@Composable
fun ConfirmDialog(title: String, message: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val focus = remember { FocusRequester() }
    TvDialog(onDismiss) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(message, color = Dim)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("Cancel", Modifier.focusRequester(focus), onClick = onDismiss)
            TvButton(confirm, onClick = onConfirm)
        }
        LaunchedEffect(Unit) { delay(50); runCatching { focus.requestFocus() } }
    }
}

@Composable
fun EmptyMessage(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = Dim, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Asks for the parental PIN and unlocks locked content for this session. */
@Composable
fun PinPrompt(onDismiss: () -> Unit, onUnlocked: () -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    androidx.compose.runtime.key(attempt) {
        TextEntryDialog("Enter PIN", "", password = true, keyboardType = KeyboardType.NumberPassword, error = error,
            onDismiss = onDismiss) { pin ->
            if (com.tellybox.app.App.repo.unlock(pin)) onUnlocked()
            else { error = "Wrong PIN"; attempt++ }
        }
    }
}

/** A simple list of actions, e.g. for a programme or a recording. */
@Composable
fun ActionDialog(title: String, subtitle: String?, actions: List<Pair<String, () -> Unit>>, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    TvDialog(onDismiss) {
        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        subtitle?.let { Text(it, color = Dim, maxLines = 4, overflow = TextOverflow.Ellipsis) }
        Spacer(Modifier.height(12.dp))
        actions.forEachIndexed { i, (label, action) ->
            TvItem(label, modifier = if (i == 0) Modifier.focusRequester(focus) else Modifier) { action() }
        }
        LaunchedEffect(Unit) { delay(60); runCatching { focus.requestFocus() } }
    }
}

fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "%.0f MB".format(b / (1L shl 20).toDouble())
    else -> "${b / 1024} KB"
}
