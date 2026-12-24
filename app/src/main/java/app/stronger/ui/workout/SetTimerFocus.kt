package app.stronger.ui.workout

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.stronger.container
import app.stronger.data.SessionExercise
import app.stronger.data.SetTimer
import app.stronger.data.SetType
import app.stronger.ui.components.VSpace
import app.stronger.ui.formatClock
import kotlinx.coroutines.delay

/** What the full-screen set timer shows at one moment, worked out from the timer alone. */
internal data class TimerFace(
    /** The big number: seconds left to get ready, else the time as Done would log it. */
    val clock: String,
    val status: String,
    /** How much of the ring is filled, 0 to 1. */
    val progress: Float,
    val goalHit: Boolean,
)

/** One lap of the ring when a set has no goal to fill it towards. */
private const val LAP_MS = 60_000f

internal fun timerFace(t: SetTimer, now: Long, countdownSeconds: Int): TimerFace {
    val elapsed = t.elapsedMillis(now)
    val target = t.targetSeconds?.takeIf { it > 0 }
    if (elapsed < 0) return TimerFace(
        "${(-elapsed + 999) / 1000}", "Get ready",
        // Empties as the start gets closer, so the ring begins the set at zero.
        (-elapsed / (countdownSeconds.coerceAtLeast(1) * 1000f)).coerceIn(0f, 1f), goalHit = false,
    )
    val seconds = elapsed / 1000
    val hit = target != null && seconds >= target
    return TimerFace(
        clock = formatClock(t.loggedSeconds(now).toLong().coerceAtLeast(0)),
        status = when {
            t.paused -> "Paused"
            hit && seconds > target!! -> "Goal hit · +${formatClock(seconds - target)}"
            hit -> "Goal hit"
            t.milestoneSeconds != null && seconds >= t.milestoneSeconds -> "Past last time"
            else -> "Hold"
        },
        progress = if (target != null) (elapsed / (target * 1000f)).coerceIn(0f, 1f) else elapsed % LAP_MS.toLong() / LAP_MS,
        goalHit = hit,
    )
}

/**
 * The set timer filling the screen, for a set done with the phone propped up: a ring that fills towards
 * the goal around a clock big enough to read from the floor. Same timer and actions as the card it opens
 * from; closing it goes back to the card, with the timer still running.
 */
@Composable
internal fun SetTimerFocus(timer: SetTimer, ex: SessionExercise?, name: String, stepName: String?, countdownSeconds: Int, onCollapse: () -> Unit) {
    val active = LocalContext.current.container.active
    val animated = remember { ValueAnimator.areAnimatorsEnabled() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(timer.paused, animated) {
        // Every frame, so the ring fills smoothly; a few times a second with animations turned off. Paused, it stands still.
        do {
            if (animated) withFrameMillis { now = System.currentTimeMillis() } else { now = System.currentTimeMillis(); delay(200) }
        } while (!timer.paused)
    }
    val progress = remember(timer, countdownSeconds) { { timerFace(timer, now, countdownSeconds).progress } }
    // Changes once a second at most, so the text isn't redrawn on every frame.
    val face by remember(timer, countdownSeconds) { derivedStateOf { timerFace(timer, now, countdownSeconds).copy(progress = 0f) } }
    val ready by remember(timer) { derivedStateOf { timer.elapsedMillis(now) < 0 } }
    BackHandler(onBack = onCollapse)

    val cs = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    // The card's colours, until the goal is hit. In the dark, mostly the background's: a whole screen of the card's would still glow.
    val fill = if (face.goalHit) cs.primaryContainer else cs.tertiaryContainer
    val container by animateColorAsState(if (dark) lerp(cs.surface, fill, 0.4f) else fill, MaterialTheme.motionScheme.slowEffectsSpec(), label = "container")
    val content = if (face.goalHit) cs.onPrimaryContainer else cs.onTertiaryContainer
    val accent by animateColorAsState(if (face.goalHit) cs.primary else cs.tertiary, MaterialTheme.motionScheme.slowEffectsSpec(), label = "accent")
    val onAccent = if (face.goalHit) cs.onPrimary else cs.onTertiary

    Surface(
        color = container, contentColor = content,
        modifier = Modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val wide = maxWidth > maxHeight
            val ring: @Composable (Dp) -> Unit = { size -> TimerRing(timer, face, ready, progress, accent, if (dark) onAccent else content, animated, size) }
            val controls: @Composable () -> Unit = {
                TimerControls(
                    ready, timer.paused, accent, onAccent,
                    onPause = { if (timer.paused) active.resumeSetTimer() else active.pauseSetTimer() },
                    onGo = active::goNow, onDone = active::finishSetTimer, onCancel = active::cancelSetTimer,
                )
            }
            if (wide) Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { ring(minOf(this@BoxWithConstraints.maxHeight - 32.dp, this@BoxWithConstraints.maxWidth / 2 - 48.dp)) }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    TimerTitle(name, stepName, ex, timer.setKey, accent)
                    VSpace(24.dp)
                    controls()
                }
            } else Column(
                Modifier.fillMaxSize().padding(horizontal = 24.dp).padding(top = 64.dp, bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                TimerTitle(name, stepName, ex, timer.setKey, accent)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ring(minOf(maxWidth, maxHeight - 16.dp, 380.dp)) }
                }
                controls()
            }
            IconButton(onClick = onCollapse, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                Icon(Icons.Filled.CloseFullscreen, "Exit full screen")
            }
        }
    }
}

/** The exercise, which set this is, and a dot per set: done, now and to come. */
@Composable
private fun TimerTitle(name: String, stepName: String?, ex: SessionExercise?, setKey: Long, accent: Color) {
    Text(
        name, style = MaterialTheme.typography.headlineLargeEmphasized, textAlign = TextAlign.Center,
        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() },
    )
    if (stepName != null) Text(stepName, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    val sets = ex?.sets.orEmpty()
    val current = sets.firstOrNull { it.key == setKey } ?: return
    val warmup = current.type == SetType.WARMUP
    val alike = sets.filter { (it.type == SetType.WARMUP) == warmup }
    VSpace(8.dp)
    Text(
        "${if (warmup) "Warm-up" else "Set"} ${alike.indexOf(current) + 1} of ${alike.size}",
        style = MaterialTheme.typography.titleLarge,
    )
    if (alike.size in 2..10) {
        VSpace(12.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            alike.forEach { s ->
                val isNow = s.key == setKey
                Box(
                    Modifier.size(width = if (isNow) 32.dp else 10.dp, height = 10.dp).clip(CircleShape)
                        .background(if (isNow || s.done) accent else LocalContentColor.current.copy(alpha = 0.24f)),
                )
            }
        }
    }
}

/** The ring, with the clock in the middle and a tick where last time ended, in [passedMark] once the ring covers it. */
@Composable
private fun TimerRing(timer: SetTimer, face: TimerFace, ready: Boolean, progress: () -> Float, accent: Color, passedMark: Color, animated: Boolean, size: Dp) {
    val target = timer.targetSeconds?.takeIf { it > 0 }
    val milestone = timer.milestoneSeconds?.takeIf { target != null && !ready }
    val mark = LocalContentColor.current
    val stroke = with(LocalDensity.current) { Stroke(16.dp.toPx(), cap = StrokeCap.Round) }
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(size)) {
        CircularWavyProgressIndicator(
            progress = progress,
            color = accent, trackColor = mark.copy(alpha = 0.14f),
            stroke = stroke, trackStroke = stroke, gapSize = 10.dp,
            // The wave is the sign it's running: flat while paused or getting ready.
            amplitude = { if (animated && !timer.paused && !ready) 1f else 0f },
            wavelength = 72.dp, waveSpeed = 20.dp,
            modifier = Modifier.fillMaxSize().drawWithContent {
                drawContent()
                if (milestone != null) rotate(360f * milestone / target!!) {
                    drawLine(if (progress() * target >= milestone) passedMark else mark, Offset(center.x, 3.dp.toPx()), Offset(center.x, 30.dp.toPx()), 5.dp.toPx(), StrokeCap.Round)
                }
            },
        )
        Column(Modifier.widthIn(max = size * 0.72f), horizontalAlignment = Alignment.CenterHorizontally) {
            // Said aloud when it changes; the clock itself would never stop talking.
            Text(
                face.status, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Text(
                face.clock,
                style = MaterialTheme.typography.displayLargeEmphasized.copy(fontFeatureSettings = "tnum"),
                autoSize = TextAutoSize.StepBased(minFontSize = 40.sp, maxFontSize = 112.sp), maxLines = 1, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().height(size * 0.36f),
            )
            Text(
                if (target != null) "Goal ${formatClock(target.toLong())}" else "No goal",
                style = MaterialTheme.typography.titleMedium, maxLines = 1,
            )
            timer.milestoneSeconds?.let {
                Text("Last time ${formatClock(it.toLong())}", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
        }
    }
}

/** Pause beside a much bigger Done (or Go), with Cancel set apart below since it throws the time away. */
@Composable
private fun TimerControls(ready: Boolean, paused: Boolean, accent: Color, onAccent: Color, onPause: () -> Unit, onGo: () -> Unit, onDone: () -> Unit, onCancel: () -> Unit) {
    val height = ButtonDefaults.LargeContainerHeight
    Column(Modifier.widthIn(max = 480.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!ready) FilledIconButton(
                onClick = onPause,
                shapes = IconButtonDefaults.shapes(CircleShape, IconButtonDefaults.largePressedShape),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = LocalContentColor.current.copy(alpha = 0.12f), contentColor = LocalContentColor.current),
                modifier = Modifier.size(height),
            ) {
                Icon(if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (paused) "Resume" else "Pause", Modifier.size(IconButtonDefaults.largeIconSize))
            }
            Button(
                onClick = if (ready) onGo else onDone,
                shapes = ButtonDefaults.shapesFor(height),
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = onAccent),
                contentPadding = ButtonDefaults.contentPaddingFor(height),
                modifier = Modifier.weight(1f).height(height),
            ) {
                Icon(if (ready) Icons.Filled.PlayArrow else Icons.Filled.Check, null, Modifier.size(ButtonDefaults.iconSizeFor(height)))
                Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
                Text(if (ready) "Go" else "Done", style = ButtonDefaults.textStyleFor(height), maxLines = 1)
            }
        }
        VSpace(4.dp)
        TextButton(onClick = onCancel, colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current)) { Text("Cancel timer") }
    }
}
