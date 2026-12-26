package app.stronger.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * An in-app message that slides up above the bottom bar for a moment. Not an OS notification.
 *
 * Toasts with the same [key] replace each other (queued or on screen) instead of piling up, so
 * a burst of the same event shows once, with its latest text.
 */
data class Toast(
    val message: String,
    val icon: ImageVector? = null,
    val tone: ToastTone = ToastTone.Neutral,
    val key: String? = null,
    val durationMs: Long = 2_500,
    val id: Long = nextToastId.incrementAndGet(),
)

enum class ToastTone { Neutral, Error }

private val nextToastId = AtomicLong()

/**
 * Where any part of the app posts toasts (`container.toaster.show(...)`). Toasts posted while no
 * screen is visible (a background sync, say) are dropped rather than replayed on return.
 */
class Toaster {
    private val _toasts = MutableSharedFlow<Toast>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val toasts: SharedFlow<Toast> = _toasts.asSharedFlow()

    fun show(toast: Toast) { _toasts.tryEmit(toast) }
    fun show(message: String, icon: ImageVector? = null, tone: ToastTone = ToastTone.Neutral, key: String? = null) =
        show(Toast(message, icon, tone, key))
}

/** [toast] added to the queue: it replaces one with the same key, else goes to the back. */
fun List<Toast>.enqueue(toast: Toast): List<Toast> {
    val i = if (toast.key == null) -1 else indexOfFirst { it.key == toast.key }
    return if (i >= 0) toMutableList().also { it[i] = toast } else this + toast
}

/** Shows [toaster]'s toasts one at a time. Place it at the bottom of the screen (Scaffold's snackbarHost). */
@Composable
fun ToastHost(toaster: Toaster, modifier: Modifier = Modifier) {
    val queue = remember { mutableStateListOf<Toast>() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(toaster, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            toaster.toasts.collect { t ->
                val next = queue.toList().enqueue(t)
                queue.clear(); queue.addAll(next)
            }
        }
    }
    val current = queue.firstOrNull()
    // Keyed on the toast itself, so a same-key replacement restarts the clock.
    LaunchedEffect(current) {
        if (current != null) { delay(current.durationMs); queue.remove(current) }
    }

    val slideIn = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    AnimatedContent(
        targetState = current,
        // A same-key replacement swaps its text in place rather than sliding out and back in.
        contentKey = { it?.key ?: it?.id },
        transitionSpec = {
            (slideInVertically(slideIn) { it } + fadeIn() + scaleIn(initialScale = 0.9f))
                .togetherWith(slideOutVertically { it } + fadeOut())
                .using(SizeTransform(clip = false))
        },
        contentAlignment = Alignment.BottomCenter,
        modifier = modifier.fillMaxWidth(),
        label = "toast",
    ) { toast ->
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
            if (toast != null) ToastCard(toast, onDismiss = { queue.remove(toast) })
        }
    }
}

@Composable
private fun ToastCard(toast: Toast, onDismiss: () -> Unit) {
    val error = toast.tone == ToastTone.Error
    Surface(
        onClick = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.inverseSurface,
        contentColor = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 6.dp,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).widthIn(max = 480.dp)
            .semantics { liveRegion = if (error) LiveRegionMode.Assertive else LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            toast.icon?.let {
                Icon(it, null, Modifier.size(20.dp), tint = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.inversePrimary)
                HSpace(12.dp)
            }
            Text(toast.message, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
