package app.stronger.ui.workout

import androidx.compose.runtime.saveable.rememberSaveable
import app.stronger.data.nextStep
import app.stronger.data.readyForNextStep
import app.stronger.data.withStep
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.toPath
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stronger.container
import app.stronger.data.AppSettings
import app.stronger.data.countsVolume
import app.stronger.data.volumeLiftedKg
import app.stronger.data.Pr
import app.stronger.ui.Nav
import app.stronger.ui.components.HSpace
import app.stronger.ui.components.StatRow
import app.stronger.ui.components.VSpace
import app.stronger.ui.formatCompact
import app.stronger.ui.formatDurationShort
import app.stronger.ui.formatDate
import app.stronger.ui.fromKg
import app.stronger.ui.ordinal
import kotlinx.coroutines.launch

/** A shape that is [progress] of the way through [morph]; polygons are unit-normalized. */
class MorphShape(private val morph: Morph, private val progress: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = morph.toPath(progress, android.graphics.Path()).asComposePath()
        path.transform(Matrix().apply { scale(size.width, size.height) })
        return Outline.Generic(path)
    }
}

@Composable
fun FinishedScreen(workoutId: Long, nav: Nav, trimmedMs: Long = 0) {
    val c = LocalContext.current.container
    val workout by remember(workoutId) { c.repo.workout(workoutId) }.collectAsStateWithLifecycle(null)
    val sets by remember(workoutId) { c.repo.workoutSets(workoutId) }.collectAsStateWithLifecycle(emptyList())
    val exercises by c.repo.exerciseIndex.collectAsStateWithLifecycle(emptyMap())
    val allSteps by c.repo.progressions.collectAsStateWithLifecycle(emptyList())
    val settings by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val number by produceState(0) { value = c.repo.workoutCount() }
    val scope = rememberCoroutineScope()
    var savedTemplate by rememberSaveable { mutableStateOf(false) }
    // Set at the first tap, so a second one can't save another copy.
    var savingTemplate by remember { mutableStateOf(false) }
    val w = workout ?: return

    val records = sets.filter { it.prMask != 0 }.groupBy { it.exerciseId }
    val volume = volumeLiftedKg(sets) { countsVolume(exercises[it]) }
    // Exercises whose step's goal was met on every working set today, and that are still on that step.
    val moveUps = sets.groupBy { it.exerciseId }.mapNotNull { (exId, rows) ->
        val ex = exercises[exId] ?: return@mapNotNull null
        val stepId = rows.first().progressionId ?: return@mapNotNull null
        if (ex.currentProgressionId != stepId) return@mapNotNull null
        val steps = allSteps.filter { it.exerciseId == exId }
        val step = steps.firstOrNull { it.id == stepId }
        val next = nextStep(steps, stepId) ?: return@mapNotNull null
        if (readyForNextStep(rows, step, ex.tracking)) Triple(ex, step!!, next) else null
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).verticalScroll(rememberScrollState())
            .statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        VSpace(32.dp)
        CelebrationBadge(hasRecords = records.isNotEmpty())
        VSpace(24.dp)
        Text(
            if (records.isNotEmpty()) "New records!" else "Workout complete",
            style = MaterialTheme.typography.displaySmallEmphasized, textAlign = TextAlign.Center,
        )
        if (number > 0) {
            Text(
                "That was your ${ordinal(number)} workout",
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        VSpace(24.dp)
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp)) {
                Text(w.name, style = MaterialTheme.typography.titleLargeEmphasized)
                VSpace(12.dp)
                StatRow(
                    formatDurationShort(w.durationMillis) to "Duration",
                    formatCompact(settings.unit.fromKg(volume)) + " ${settings.unit.label}" to "Volume",
                    sets.size.toString() to "Sets",
                    records.size.toString() to "Records",
                )
                // Finished well after the last set: say the duration was cut back, and to when.
                if (trimmedMs >= 60_000) {
                    VSpace(12.dp)
                    Text(
                        "Duration counts to ${w.endedAt.formatDate("h:mm a")}, after your last set. You finished ${formatDurationShort(trimmedMs)} later.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (records.isNotEmpty()) {
            VSpace(12.dp)
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    records.forEach { (exId, rows) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.EmojiEvents, null, tint = MaterialTheme.colorScheme.tertiary)
                            HSpace(12.dp)
                            Column {
                                Text(
                                    withStep(exercises[exId]?.name ?: "Exercise", rows.first().progressionId?.let { id -> allSteps.firstOrNull { it.id == id } }),
                                    style = MaterialTheme.typography.titleSmallEmphasized,
                                )
                                Text(
                                    Pr.labels(rows.fold(0) { a, s -> a or s.prMask }).joinToString(" · "),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (moveUps.isNotEmpty()) {
            VSpace(12.dp)
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Ready for the next step", style = MaterialTheme.typography.titleMediumEmphasized)
                    moveUps.forEach { (ex, step, next) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(ex.name, style = MaterialTheme.typography.titleSmallEmphasized)
                                Text("${step.name} done. Next: ${next.name}", style = MaterialTheme.typography.bodyMedium)
                            }
                            HSpace(8.dp)
                            androidx.compose.material3.FilledTonalButton(
                                onClick = { scope.launch { c.repo.setCurrentProgression(ex.id, next.id) } },
                                shapes = ButtonDefaults.shapes(),
                            ) { Text("Move up") }
                        }
                    }
                }
            }
        }
        VSpace(28.dp)
        Button(
            onClick = { nav.back() },
            modifier = Modifier.fillMaxWidth(),
            contentPadding = ButtonDefaults.MediumContentPadding,
            shapes = ButtonDefaults.shapes(),
        ) { Text("Done", style = MaterialTheme.typography.titleMediumEmphasized) }
        if (w.templateId != null) {
            // null until the template has loaded, so an early tap can't treat a pool as a plain template.
            val poolState by androidx.compose.runtime.produceState<Boolean?>(null, w.templateId) { value = c.repo.template(w.templateId)?.isPool == true }
            val isPool = poolState == true
            VSpace(8.dp)
            OutlinedButton(
                onClick = {
                    if (!savingTemplate) scope.launch {
                        savingTemplate = true
                        c.repo.sessionFromWorkout(w.id)?.let {
                            if (isPool) c.repo.mergeIntoPool(w.templateId, it)
                            else c.repo.updateTemplateFromWorkout(w.templateId, it)
                        }
                        savedTemplate = true
                    }
                },
                enabled = !savedTemplate && poolState != null,
                modifier = Modifier.fillMaxWidth(),
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(
                    when {
                        savedTemplate -> if (isPool) "Pool updated" else "Template updated"
                        isPool -> "Update pool with today's sets"
                        else -> "Update template with today's sets"
                    }
                )
            }
        } else {
            VSpace(8.dp)
            OutlinedButton(
                onClick = {
                    if (!savingTemplate) scope.launch {
                        savingTemplate = true
                        c.repo.sessionFromWorkout(w.id)?.let { c.repo.saveTemplate(null, it) }
                        savedTemplate = true
                    }
                },
                enabled = !savedTemplate,
                modifier = Modifier.fillMaxWidth(),
                shapes = ButtonDefaults.shapes(),
            ) { Text(if (savedTemplate) "Saved as a template" else "Save as template") }
        }
        VSpace(24.dp)
    }
}

@Composable
private fun CelebrationBadge(hasRecords: Boolean) {
    val entrance = remember { Animatable(0f) }
    val pop = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    LaunchedEffect(Unit) { entrance.animateTo(1f, pop) }
    val infinite = rememberInfiniteTransition(label = "celebrate")
    val spin by infinite.animateFloat(0f, 360f, infiniteRepeatable(tween(14_000, easing = LinearEasing)), label = "spin")
    val morphProgress by infinite.animateFloat(
        0f, 1f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "morph",
    )
    val morph = remember { Morph(MaterialShapes.Cookie9Sided, MaterialShapes.Sunny) }
    Box(Modifier.size(200.dp).graphicsLayer { scaleX = entrance.value; scaleY = entrance.value }, contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { rotationZ = -spin }.clip(MaterialShapes.SoftBurst.toShape())
                .background(MaterialTheme.colorScheme.tertiaryContainer)
        )
        Box(
            Modifier.size(150.dp).graphicsLayer { rotationZ = spin * 1.5f }.clip(MorphShape(morph, morphProgress))
                .background(MaterialTheme.colorScheme.primary)
        )
        Icon(
            if (hasRecords) Icons.Filled.EmojiEvents else Icons.Filled.Check, null,
            Modifier.size(72.dp), tint = MaterialTheme.colorScheme.onPrimary,
        )
    }
}
