package app.stronger.ui.workout

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.derivedStateOf
import app.stronger.data.AppJson
import android.os.Bundle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.SavedStateHandle
import app.stronger.data.DEFAULT_POOL_DRAW
import app.stronger.data.drawAnother
import app.stronger.data.poolLeft
import app.stronger.data.reshuffled
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Switch
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AlertDialog
import java.time.ZoneId
import java.time.Instant
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.TimePicker
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.stronger.container
import app.stronger.data.AppSettings
import app.stronger.data.ExerciseEntity
import app.stronger.data.Repository
import app.stronger.data.Session
import app.stronger.data.SessionStore
import app.stronger.data.SetEntity
import app.stronger.data.SetTimer
import app.stronger.data.SetType
import app.stronger.data.Bests
import app.stronger.data.Suspect
import app.stronger.data.SuspectField
import app.stronger.data.addExercises
import app.stronger.data.moveExerciseTo
import app.stronger.data.addSection
import app.stronger.data.canHaveSections
import app.stronger.data.exercisesIn
import app.stronger.data.lastSectionKey
import app.stronger.data.moveSection
import app.stronger.data.removeSection
import app.stronger.data.renameSection
import androidx.compose.material.icons.filled.ViewAgenda
import app.stronger.data.doneSetCount
import app.stronger.data.elapsedMillis
import app.stronger.data.estimatedEnd
import app.stronger.data.isPaused
import app.stronger.data.pausedSince
import app.stronger.data.replaceExercise
import app.stronger.data.loadUnit
import app.stronger.data.of
import app.stronger.data.tracksEffort
import app.stronger.data.updateSet
import app.stronger.data.addPause
import app.stronger.ui.Nav
import app.stronger.ui.components.VSpace
import app.stronger.ui.formatClock
import app.stronger.ui.formatDate
import app.stronger.ui.formatSeconds
import app.stronger.ui.formatWeightWithUnit
import app.stronger.ui.clean
import app.stronger.ui.exercises.ExercisePickerDialog
import app.stronger.ui.rememberClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.TextFieldValue

/** [naming] value for a section that doesn't exist yet. */
private const val NEW_SECTION = -1L

sealed interface EditorMode {
    data object Live : EditorMode
    data class Template(val id: Long) : EditorMode
    data class History(val id: Long) : EditorMode
}

/** Editing state for templates and past workouts; the live workout uses [app.stronger.data.ActiveWorkout]. */
class LocalEditor(private val repo: Repository, private val mode: EditorMode, saved: SavedStateHandle) : ViewModel(), SessionStore {
    private val _session = MutableStateFlow<Session?>(null)
    override val session: StateFlow<Session?> = _session.asStateFlow()
    private val _endedAt = MutableStateFlow(0L)
    /** When the workout ended; editable alongside [Session.startedAt] when fixing up history. */
    val endedAt: StateFlow<Long> = _endedAt.asStateFlow()

    fun setEndedAt(at: Long) { _endedAt.value = at }

    private val _stickies = MutableStateFlow<Map<Long, String>>(emptyMap())
    /** Sticky notes changed while editing a past workout, by exercise. They belong to the exercise, but wait for [save], so discarding undoes them too. */
    val stickies: StateFlow<Map<Long, String>> = _stickies.asStateFlow()

    fun setSticky(exerciseId: Long, note: String) = _stickies.update { it + (exerciseId to note) }

    init {
        // Encoded only when Android saves the screen, so an edit survives the app being closed in the background.
        saved.setSavedStateProvider(K_DRAFT) {
            Bundle().apply {
                _session.value?.let { putString(K_SESSION, AppJson.encodeToString(it)) }
                putLong(K_ENDED_AT, _endedAt.value)
                putString(K_STICKIES, AppJson.encodeToString(_stickies.value))
            }
        }
        val draft = saved.get<Bundle>(K_DRAFT)
        val edited = draft?.getString(K_SESSION)?.let { runCatching { AppJson.decodeFromString<Session>(it) }.getOrNull() }
        if (edited != null) {
            _endedAt.value = draft.getLong(K_ENDED_AT)
            _stickies.value = draft.getString(K_STICKIES)?.let { runCatching { AppJson.decodeFromString<Map<Long, String>>(it) }.getOrNull() }.orEmpty()
            _session.value = edited
        } else viewModelScope.launch {
            _session.value = when (mode) {
                is EditorMode.Template -> repo.template(mode.id)?.let { t ->
                    repo.sessionFromTemplate(t).copy(templateId = t.id)
                } ?: Session(name = "")
                is EditorMode.History -> {
                    _endedAt.value = repo.workoutEndedAt(mode.id) ?: 0L
                    repo.sessionFromWorkout(mode.id)
                }
                EditorMode.Live -> null
            }
        }
    }

    override fun update(f: (Session) -> Session) = _session.update { it?.let(f) }

    suspend fun save() {
        val s = _session.value ?: return
        when (mode) {
            is EditorMode.Template -> repo.saveTemplate(mode.id.takeIf { it > 0 }, s, s.isPool to s.poolDraw)
            is EditorMode.History -> {
                // Every set with something in it counts when fixing up history.
                val done = s.copy(exercises = s.exercises.map { ex ->
                    ex.copy(sets = ex.sets.map { it.copy(done = it.load != null || it.reps != null || it.seconds != null || it.distanceKm != null) })
                })
                repo.updateWorkout(mode.id, done, _endedAt.value.coerceAtLeast(s.startedAt))
                for ((id, note) in _stickies.value) repo.getExercise(id)?.takeIf { it.notes != note }?.let { repo.updateExercise(it.copy(notes = note)) }
            }
            EditorMode.Live -> Unit
        }
    }

    private companion object {
        const val K_DRAFT = "draft"
        const val K_SESSION = "session"
        const val K_ENDED_AT = "endedAt"
        const val K_STICKIES = "stickies"
    }
}

@Composable
fun SessionEditorRoute(mode: EditorMode, nav: Nav) {
    val c = LocalContext.current.container
    val store: SessionStore = if (mode == EditorMode.Live) c.active else viewModel(key = mode.toString()) { LocalEditor(c.repo, mode, createSavedStateHandle()) }
    val session by store.session.collectAsStateWithLifecycle()
    val saved by c.repo.exerciseIndex.collectAsStateWithLifecycle(emptyMap())
    val stickies by remember(store) { (store as? LocalEditor)?.stickies ?: MutableStateFlow(emptyMap()) }.collectAsStateWithLifecycle()
    val exercises = remember(saved, stickies) { if (stickies.isEmpty()) saved else saved.mapValues { (id, e) -> stickies[id]?.let { e.copy(notes = it) } ?: e } }
    val settings by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val previous by (if (mode == EditorMode.Live) c.active.previous else remember { MutableStateFlow(emptyMap<Long, List<SetEntity>>()) })
        .collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    if (mode == EditorMode.Live) {
        val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(Unit) {
            if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (settings.keepScreenOn && session?.isPaused != true) {
            val view = LocalView.current
            DisposableEffect(Unit) {
                view.keepScreenOn = true
                onDispose { view.keepScreenOn = false }
            }
        }
    }
    // Finished or discarded from a newer copy of this screen: nothing to show here, so leave once it's back on top.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(mode == EditorMode.Live && session == null) {
        if (mode == EditorMode.Live && session == null) lifecycle.withResumed { nav.back() }
    }
    var saving by remember { mutableStateOf(false) }
    val s = session ?: return
    SessionEditorScreen(
        mode = mode,
        session = s,
        store = store,
        exercises = exercises,
        previous = previous,
        settings = settings,
        saving = saving,
        onClose = { nav.back() },
        onSave = {
            if (!saving) scope.launch {
                when (mode) {
                    EditorMode.Live -> c.active.finish()?.let { nav.finished(it.id, it.trimmedMs) }
                    else -> {
                        // One save per visit: a second tap on a new template would create it twice.
                        saving = true
                        (store as LocalEditor).save()
                        nav.back()
                    }
                }
            }
        },
        onDiscard = {
            c.active.discard()
            nav.back()
        },
        onOpenExercise = nav::exercise,
    )
}

@Composable
fun SessionEditorScreen(
    mode: EditorMode,
    session: Session,
    store: SessionStore,
    exercises: Map<Long, ExerciseEntity>,
    previous: Map<Long, List<SetEntity>>,
    settings: AppSettings,
    saving: Boolean = false,
    onClose: () -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onOpenExercise: (Long) -> Unit,
) {
    val live = mode == EditorMode.Live
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    // The exercise being dragged, while the names-only list covers the workout. The list below stays
    // as it is until the release, because the card being held is what receives the finger's moves.
    var reordering by remember { mutableStateOf<ReorderState?>(null) }
    val latest by rememberUpdatedState(session)
    var picking by rememberSaveable { mutableStateOf(false) }
    // The section that picked exercises join; null: the default (the last section).
    var pickSection by rememberSaveable { mutableStateOf<Long?>(null) }
    // The section being named: NEW_SECTION for a new one.
    var naming by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingSection by rememberSaveable { mutableStateOf<Long?>(null) }
    val sectionsEditable = mode is EditorMode.Template && session.canHaveSections
    var replacing by rememberSaveable { mutableStateOf<Long?>(null) }
    var timerSheet by rememberSaveable { mutableStateOf(false) }
    var confirmFinish by rememberSaveable { mutableStateOf(false) }
    // Sets that look like typos, checked when finishing.
    var suspects by remember { mutableStateOf(emptyList<Suspect>()) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    // The set whose "reps left?" picker is open, if any.
    var effortKey by rememberSaveable { mutableStateOf<Long?>(null) }
    val bests by (if (live) c.active.bests else remember { MutableStateFlow(emptyMap<Long, Bests>()) }).collectAsStateWithLifecycle()
    val pace by (if (live) c.active.pace else remember { MutableStateFlow<Long?>(null) }).collectAsStateWithLifecycle()
    val finishing by (if (live) c.active.finishing else remember { MutableStateFlow(false) }).collectAsStateWithLifecycle()
    val saveFailed by (if (live) c.active.saveFailed else remember { MutableStateFlow(false) }).collectAsStateWithLifecycle()
    // Read only by the parts that show it, so the rest of the screen isn't redrawn every second.
    val clock = if (live) rememberClock() else null
    // The set timer opened up to fill the screen.
    var timerFocus by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(session.setTimer == null, session.isPaused) { if (session.setTimer == null || session.isPaused) timerFocus = false }
    val finishDrag: (ReorderState) -> Unit = { r ->
        if (r.slot == r.startSlot) reordering = null
        else {
            val spot = dropSpot(r.rows, r.slot)
            val move = { s: Session -> s.moveExerciseTo(r.dragged.key, spot.sectionKey, spot.index) }
            val order = { s: Session -> s.exercises.map { it.key to it.sectionKey } }
            val moved = order(move(latest))
            store.update(move)
            // The names stay up until the full list has the new order and shows the exercise where it was dropped.
            scope.launch {
                withTimeoutOrNull(500) { snapshotFlow { order(latest) }.first { it == moved } }
                val row = sectionRows(latest, showEmpty = sectionsEditable).indexOfFirst { it.key == r.dragged.key }
                val above = (r.fingerY - r.pitch / 2).coerceIn(0f, listState.layoutInfo.viewportSize.height / 3f)
                if (row >= 0) listState.scrollToItem(row + (if (saveFailed) 2 else 1), -above.toInt())
                if (reordering === r) reordering = null
            }
        }
    }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val snackbar = remember { SnackbarHostState() }

    if (!live) BackHandler { confirmLeave = true }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    if (live) IconButton(onClick = onClose) { Icon(Icons.Filled.KeyboardArrowDown, "Minimize workout") }
                    else IconButton(onClick = { confirmLeave = true }) { Icon(Icons.Filled.Close, "Discard changes") }
                },
                title = {
                    when (mode) {
                        EditorMode.Live -> Text(
                            formatClock(session.elapsedMillis(clock!!.value) / 1000),
                            color = if (session.isPaused) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.titleLargeEmphasized.copy(fontFeatureSettings = "tnum"),
                        )
                        is EditorMode.Template -> Text(if (mode.id > 0) "Edit template" else "New template")
                        is EditorMode.History -> Text("Edit workout")
                    }
                },
                actions = {
                    if (live) {
                        IconButton(onClick = { if (session.isPaused) c.active.resume() else c.active.pause() }) {
                            if (session.isPaused) Icon(Icons.Filled.PlayArrow, "Resume workout") else Icon(Icons.Filled.Pause, "Pause workout")
                        }
                        IconButton(onClick = { timerSheet = true }) {
                            Icon(if (session.restEndsAt != null) Icons.Filled.Timer else Icons.Outlined.Timer, "Rest timer")
                        }
                    }
                    Button(
                        onClick = {
                            if (!live) onSave()
                            else {
                                suspects = c.active.suspects()
                                if (suspects.isEmpty()) confirmFinish = true
                            }
                        },
                        enabled = !finishing && !saving,
                        modifier = Modifier.padding(end = 8.dp),
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(if (live) "Finish" else "Save") }
                },
            )
        },
        // Behind the timer's full screen, screen readers shouldn't find any of this.
        modifier = Modifier.imePadding().then(if (timerFocus) Modifier.clearAndSetSemantics {} else Modifier),
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 160.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (saveFailed) item(key = "saveFailed") {
                    Text(
                        "Couldn't save this workout to storage; finish it soon.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
                item(key = "header") { SessionHeader(mode, session, store, if (clock != null) session.estimatedEnd(pace, clock.value) else null) }
                val rows = sectionRows(session, showEmpty = sectionsEditable)
                items(rows, key = { it.key }) { row ->
                    when (row) {
                        is SectionRow.Header -> SectionHeader(
                            row.section, session, live = live, editable = sectionsEditable,
                            modifier = Modifier.animateItem(),
                            onAction = { action ->
                                when (action) {
                                    SectionAction.ADD_EXERCISES -> { pickSection = row.section.key; picking = true }
                                    SectionAction.RENAME -> naming = row.section.key
                                    SectionAction.MOVE_UP -> store.update { it.moveSection(row.section.key, -1) }
                                    SectionAction.MOVE_DOWN -> store.update { it.moveSection(row.section.key, 1) }
                                    SectionAction.DELETE ->
                                        if (session.exercisesIn(row.section.key).isEmpty()) store.update { it.removeSection(row.section.key, withExercises = false) }
                                        else deletingSection = row.section.key
                                }
                            },
                        )
                        is SectionRow.Empty -> EmptySectionHint(
                            onAdd = { pickSection = row.section.key; picking = true },
                            modifier = Modifier.animateItem(),
                        )
                        is SectionRow.Exercise -> {
                            val ex = row.ex
                            val info = exercises[ex.exerciseId]
                            ExerciseBlock(
                                ex = ex,
                                index = session.exercises.indexOf(ex),
                                session = session,
                                info = info,
                                previous = previous.of(ex),
                                bests = bests.of(ex),
                                effortKey = effortKey,
                                onEffortKey = { effortKey = it },
                                settings = settings,
                                mode = mode,
                                store = store,
                                exerciseNames = exercises,
                                onReplace = { replacing = ex.key },
                                onOpenExercise = { onOpenExercise(ex.exerciseId) },
                                onToggleSet = { e, st ->
                                    val set = ex.sets.firstOrNull { it.key == st }
                                    // Live workouts complete sets through ActiveWorkout for hints, records and rest.
                                    if (live) c.active.toggleSet(e, st)
                                    else store.update { it.updateSet(e, st) { x -> x.copy(done = !x.done) } }
                                    // Ask how hard a working set was right after ticking it.
                                    effortKey = when {
                                        set == null || set.done -> effortKey.takeIf { it != st }
                                        live && settings.trackEffort && set.type != SetType.WARMUP && tracksEffort(info) -> st
                                        else -> effortKey
                                    }
                                },
                                modifier = Modifier.animateItem(),
                                reorder = Reorder(
                                    onStart = { grabY ->
                                        val top = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == ex.key }?.offset
                                        if (reordering == null && top != null) {
                                            // Closes the keyboard, for room.
                                            focus.clearFocus()
                                            reordering = ReorderState(ex, sectionRows(latest, showEmpty = sectionsEditable), top + grabY, with(density) { 20.dp.toPx() })
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }
                                    },
                                    onDrag = { dy ->
                                        reordering?.takeIf { it.dragged.key == ex.key }?.let {
                                            if (it.drag(dy)) haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                                        }
                                    },
                                    onEnd = { reordering?.takeIf { it.dragged.key == ex.key }?.let(finishDrag) },
                                ),
                                onTimeSet = { e, st ->
                                    if (session.setTimer?.setKey == st) c.active.cancelSetTimer() else c.active.startSetTimer(e, st)
                                },
                                onAddPause = if (live) c.active::addPause else { e, st, goal -> store.update { it.updateSet(e, st) { x -> x.addPause(goal) } } },
                                onStickyNote = if (mode is EditorMode.Template || info == null) null else if (mode is EditorMode.History) { v ->
                                    (store as? LocalEditor)?.setSticky(info.id, v.trim())
                                } else { v ->
                                    // Starts at once and can't be cancelled, so a note saved as the screen closes still lands.
                                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                        withContext(NonCancellable) { c.repo.getExercise(info.id)?.let { c.repo.updateExercise(it.copy(notes = v.trim())) } }
                                    }
                                },
                                onDeleted = { message, undo ->
                                    scope.launch {
                                        snackbar.currentSnackbarData?.dismiss()
                                        if (snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo()
                                    }
                                },
                            )
                        }
                    }
                }
                item(key = "footer") {
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        FilledTonalButton(
                            onClick = { pickSection = null; picking = true },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            contentPadding = ButtonDefaults.MediumContentPadding,
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Icon(Icons.Filled.Add, null)
                            Text("  Add exercises", style = MaterialTheme.typography.titleMedium)
                        }
                        if (sectionsEditable) {
                            VSpace(8.dp)
                            OutlinedButton(
                                onClick = { naming = NEW_SECTION },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                shapes = ButtonDefaults.shapes(),
                            ) {
                                Icon(Icons.Filled.ViewAgenda, null)
                                Text("  Add section", style = MaterialTheme.typography.titleSmall)
                            }
                        }
                        if (live) {
                            VSpace(8.dp)
                            TextButton(onClick = { confirmDiscard = true }) {
                                Text("Cancel workout", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
            // The snackbar sits above whichever toolbar is up.
            Column(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
            SnackbarHost(snackbar)
            if (clock != null) {
                // Holds the pause while sliding away, so its clock doesn't jump.
                var shownPause by remember { mutableStateOf(session.pausedSince) }
                session.pausedSince?.let { shownPause = it }
                AnimatedVisibility(
                    session.isPaused,
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut(),
                ) {
                    shownPause?.let { PausedToolbar(it, clock.value) }
                }
                val restEndsAt = session.restEndsAt
                val resting by remember(restEndsAt) { derivedStateOf { restEndsAt != null && restEndsAt > clock.value } }
                AnimatedVisibility(
                    session.setTimer == null && resting,
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut(),
                ) {
                    RestToolbar(session, clock.value)
                }
                // Holds the last timer while sliding away, so the toolbar doesn't empty out mid-exit.
                var shownTimer by remember { mutableStateOf(session.setTimer) }
                session.setTimer?.let { shownTimer = it }
                AnimatedVisibility(
                    session.setTimer != null && !session.isPaused,
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut(),
                ) {
                    shownTimer?.let { t ->
                        val ex = session.exercises.firstOrNull { it.key == t.exKey }
                        val setNumber = ex?.sets?.filter { it.type != SetType.WARMUP }?.indexOfFirst { it.key == t.setKey }?.plus(1) ?: 0
                        SetTimerToolbar(
                            t, clock.value,
                            onExpand = { focus.clearFocus(); timerFocus = true },
                            title = (ex?.let { exercises[it.exerciseId]?.name } ?: "Set") + if (setNumber > 0) " · set $setNumber" else "",
                        )
                    }
                }
            }
            }
            // Holds the last drag while fading away.
            var shownDrag by remember { mutableStateOf<ReorderState?>(null) }
            reordering?.let { shownDrag = it }
            AnimatedVisibility(reordering != null, enter = fadeIn(tween(120)), exit = fadeOut(tween(180))) {
                shownDrag?.let { ReorderList(it, nameOf = { ex -> exercises[ex.exerciseId]?.name ?: "Exercise" }) }
            }
        }
    }

    // Keeps the last timer while closing, so the view doesn't empty out as it goes.
    var focused by remember { mutableStateOf<SetTimer?>(null) }
    session.setTimer?.let { focused = it }
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    AnimatedVisibility(
        timerFocus && session.setTimer != null,
        // Grows out of the timer's card at the bottom, and shrinks back into it.
        enter = scaleIn(spatial, initialScale = 0.6f, transformOrigin = TransformOrigin(0.5f, 0.95f)) + fadeIn(effects),
        exit = scaleOut(effects, targetScale = 0.6f, transformOrigin = TransformOrigin(0.5f, 0.95f)) + fadeOut(effects),
    ) {
        focused?.let { t ->
            val ex = session.exercises.firstOrNull { it.key == t.exKey }
            SetTimerFocus(
                t, ex,
                name = ex?.let { exercises[it.exerciseId]?.name } ?: "Set",
                stepName = ex?.progressionId?.let { c.active.step(it)?.name },
                countdownSeconds = settings.setCountdownSeconds,
                onCollapse = { timerFocus = false },
            )
        }
    }
    }

    if (picking) {
        ExercisePickerDialog(multi = true, title = "Add exercises", onDismiss = { picking = false }) { ids ->
            picking = false
            val target = pickSection
            if (live) c.active.addExercises(ids, target)
            else store.update { s -> s.addExercises(ids, { 3 }, sectionKey = target ?: s.lastSectionKey) }
        }
    }
    naming?.let { key ->
        val existing = session.sections.firstOrNull { it.key == key }
        SectionNameSheet(
            initial = existing,
            onDismiss = { naming = null },
            onSave = { name ->
                naming = null
                store.update { if (existing == null) it.addSection(name) else it.renameSection(key, name) }
            },
        )
    }
    deletingSection?.let { key ->
        session.sections.firstOrNull { it.key == key }?.let { section ->
            DeleteSectionDialog(
                section, session.exercisesIn(key).size,
                onDismiss = { deletingSection = null },
                onDelete = { withExercises -> deletingSection = null; store.update { it.removeSection(key, withExercises) } },
            )
        }
    }
    replacing?.let { key ->
        ExercisePickerDialog(multi = false, title = "Replace exercise", onDismiss = { replacing = null }) { ids ->
            replacing = null
            ids.firstOrNull()?.let { id -> store.update { it.replaceExercise(key, id) } }
        }
    }
    if (timerSheet) {
        RestPickerSheet(
            title = "Start a rest timer", current = null, allowDefault = false, defaultSeconds = settings.defaultRestSeconds,
            onPick = { secs -> timerSheet = false; secs?.let { c.active.startRest(it) } },
            onDismiss = { timerSheet = false },
        )
    }
    if (confirmFinish) {
        FinishDialog(session, onDismiss = { confirmFinish = false }, onFinish = { confirmFinish = false; onSave() })
    }
    if (suspects.isNotEmpty()) {
        SuspectsDialog(
            suspects, exercises, settings,
            onFix = { suspects = emptyList() },
            onKeep = { suspects = emptyList(); confirmFinish = true },
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Cancel workout?") },
            text = { Text("Everything you logged in this workout will be thrown away.") },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; onDiscard() }) {
                    Text("Cancel workout", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep it") } },
        )
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Discard changes?") },
            confirmButton = { TextButton(onClick = { confirmLeave = false; onClose() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { confirmLeave = false; scope.launch { onSave() } }) { Text("Save") } },
        )
    }
}

/** Asks before saving a live workout, saying how many unticked sets will be left out. */
@Composable
private fun FinishDialog(session: Session, onDismiss: () -> Unit, onFinish: () -> Unit) {
    val undone = session.exercises.sumOf { ex -> ex.sets.count { !it.done } }
    val done = session.doneSetCount
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (done == 0) "Nothing logged yet" else "Finish workout?") },
        text = {
            Text(
                when {
                    done == 0 -> "Tick off at least one set to save this workout, or cancel it instead."
                    undone > 0 -> "$undone unfinished ${if (undone == 1) "set" else "sets"} will be left out."
                    else -> "Nice work. Everything's ticked off."
                }
            )
        },
        confirmButton = {
            if (done > 0) TextButton(onClick = onFinish) { Text("Finish") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Keep going") } },
    )
}

/** Warns about sets far beyond the exercise's best, which are usually typos. */
@Composable
private fun SuspectsDialog(
    suspects: List<Suspect>,
    exercises: Map<Long, ExerciseEntity>,
    settings: AppSettings,
    onFix: () -> Unit,
    onKeep: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onFix,
        title = { Text(if (suspects.size == 1) "Is this set right?" else "Are these sets right?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (suspects.size == 1) "This is far beyond your best, which usually means a typo. Saved as it is, it'd become a record you can't beat."
                    else "These are far beyond your best, which usually means a typo. Saved as they are, they'd become records you can't beat."
                )
                suspects.forEach { x ->
                    val name = exercises[x.exercise.exerciseId]?.name ?: "Exercise"
                    val (value, best) = when (x.field) {
                        SuspectField.WEIGHT -> x.exercise.loadUnit(settings.unit).let { u -> formatWeightWithUnit(x.set.load ?: 0.0, u) to formatWeightWithUnit(x.best, u) }
                        SuspectField.REPS -> "${x.set.reps} reps" to "${x.best.toInt()} reps"
                        SuspectField.TIME -> formatSeconds(x.set.seconds ?: 0) to formatSeconds(x.best.toInt())
                        SuspectField.DISTANCE -> "${(x.set.distanceKm ?: 0.0).clean()} km" to "${x.best.clean()} km"
                    }
                    Text(
                        "$name: $value" + if (x.best > 0) " (best $best)" else "",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onFix) { Text("Fix them") } },
        dismissButton = { TextButton(onClick = onKeep) { Text("They're right") } },
    )
}

@Composable
private fun SessionHeader(mode: EditorMode, session: Session, store: SessionStore, estimatedEnd: Long?) {
    // Typed locally so the store's echo can't revert fast typing; the store gets every change.
    var name by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(session.name)) }
    var notes by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(session.notes)) }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).animateContentSize()) {
        BasicTextField(
            value = name,
            onValueChange = { v -> name = v; if (v.text != session.name) store.update { it.copy(name = v.text) } },
            textStyle = MaterialTheme.typography.headlineMediumEmphasized.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                if (name.text.isEmpty()) Text(if (mode is EditorMode.Template) "Template name" else "Workout name", style = MaterialTheme.typography.headlineMediumEmphasized, color = MaterialTheme.colorScheme.onSurfaceVariant)
                inner()
            },
        )
        if (mode is EditorMode.Template) PoolSettings(session, store)
        if (mode == EditorMode.Live && session.pool != null) PoolControls(session)
        if (mode is EditorMode.History && store is LocalEditor) WorkoutTimes(session, store)
        else if (mode !is EditorMode.Template) {
            Text(
                session.startedAt.formatDate("EEEE, MMM d · h:mm a") + (estimatedEnd?.let { " · done ~" + it.formatDate("h:mm a") } ?: ""),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        VSpace(8.dp)
        BasicTextField(
            value = notes,
            onValueChange = { v -> notes = v; if (v.text != session.notes) store.update { it.copy(notes = v.text) } },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                if (notes.text.isEmpty()) Text("Add notes", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.outline)
                inner()
            },
        )
    }
}

/** The date and editable start and end times of a workout being fixed up in history. */
@Composable
private fun WorkoutTimes(session: Session, editor: LocalEditor) {
    val endedAt by editor.endedAt.collectAsStateWithLifecycle()
    // Which time's picker is open: true for the start, false for the end.
    var picking by rememberSaveable { mutableStateOf<Boolean?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(session.startedAt.formatDate("EEEE, MMM d ·"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { picking = true }) { Text(session.startedAt.formatDate("h:mm a")) }
        Text("–", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { picking = false }) { Text(endedAt.formatDate("h:mm a")) }
    }
    val start = picking ?: return
    val zone = ZoneId.systemDefault()
    val current = Instant.ofEpochMilli(if (start) session.startedAt else endedAt).atZone(zone)
    val state = rememberTimePickerState(current.hour, current.minute)
    // Times land on the workout's day.
    val day = Instant.ofEpochMilli(session.startedAt).atZone(zone)
    AlertDialog(
        onDismissRequest = { picking = null },
        title = { Text(if (start) "Started" else "Ended") },
        text = { TimePicker(state) },
        confirmButton = {
            TextButton(onClick = {
                val picked = day.withHour(state.hour).withMinute(state.minute).withSecond(0).withNano(0).toInstant().toEpochMilli()
                if (start) {
                    // Moving the start keeps the duration.
                    val duration = endedAt - session.startedAt
                    editor.update { it.copy(startedAt = picked) }
                    editor.setEndedAt(picked + duration)
                } else {
                    // An end before the start means it ran past midnight.
                    editor.setEndedAt(if (picked < session.startedAt) picked + 24 * 3_600_000L else picked)
                }
                picking = null
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = { picking = null }) { Text("Cancel") } },
    )
}

/** The stopwatch for a duration set: counts up after a short get-ready countdown, toward the set's goal. */
@Composable
private fun SetTimerToolbar(timer: SetTimer, now: Long, title: String, onExpand: () -> Unit) {
    val active = LocalContext.current.container.active
    val elapsed = timer.elapsedMillis(now)
    val ready = elapsed < 0
    val seconds = (elapsed / 1000).coerceAtLeast(0)
    val target = timer.targetSeconds
    // Just past the goal the clock holds at it, with the overrun beside it, since Done would log the goal.
    val logged = timer.loggedSeconds(now).toLong().coerceAtLeast(0)
    val inGrace = !ready && target != null && seconds > target && logged == target.toLong()
    androidx.compose.material3.Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shadowElevation = 6.dp,
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        ready -> "Get ready · $title"
                        timer.paused -> "Paused · $title"
                        else -> title
                    },
                    style = MaterialTheme.typography.labelLargeEmphasized, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                IconButton(onClick = onExpand) { Icon(Icons.Filled.OpenInFull, "Full screen timer", Modifier.size(18.dp)) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { active.cancelSetTimer() }) { Icon(Icons.Filled.Close, "Cancel timer") }
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.Bottom) {
                    Text(
                        if (ready) "${(-elapsed + 999) / 1000}" else formatClock(logged),
                        style = MaterialTheme.typography.displaySmallEmphasized.copy(fontFeatureSettings = "tnum"),
                    )
                    if (inGrace) Text(
                        "+${seconds - target!!}",
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp).alpha(0.7f),
                    )
                }
                if (ready) {
                    FilledTonalButton(onClick = { active.goNow() }, shapes = ButtonDefaults.shapes()) { Text("Go") }
                } else {
                    IconButton(onClick = { if (timer.paused) active.resumeSetTimer() else active.pauseSetTimer() }) {
                        Icon(if (timer.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (timer.paused) "Resume" else "Pause")
                    }
                    Button(onClick = { active.finishSetTimer() }, shapes = ButtonDefaults.shapes()) { Text("Done") }
                }
            }
            if (target != null) {
                val milestone = timer.milestoneSeconds
                val mark = MaterialTheme.colorScheme.onTertiaryContainer
                LinearWavyProgressIndicator(
                    progress = { (seconds.toFloat() / target).coerceIn(0f, 1f) },
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp).size(width = 260.dp, height = 10.dp)
                        // A tick where last time ended.
                        .drawWithContent {
                            drawContent()
                            if (milestone != null) {
                                val x = size.width * milestone / target
                                drawLine(mark, Offset(x, -3.dp.toPx()), Offset(x, size.height + 3.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
                            }
                        },
                )
                Text(
                    when {
                        inGrace -> "Goal hit · Done now logs ${formatClock(target.toLong())}"
                        seconds >= target -> "Goal hit · +${formatClock(seconds - target)}"
                        milestone == null -> "Goal ${formatClock(target.toLong())}"
                        seconds >= milestone -> "Past last time's ${formatClock(milestone.toLong())} · goal ${formatClock(target.toLong())}"
                        else -> "Last time ${formatClock(milestone.toLong())} · goal ${formatClock(target.toLong())}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

/** Shown while the workout is paused: how long it's been, and the way back in. */
@Composable
private fun PausedToolbar(since: Long, now: Long) {
    val active = LocalContext.current.container.active
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shadowElevation = 6.dp,
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        Row(Modifier.padding(start = 24.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.padding(end = 24.dp)) {
                Text("Workout paused", style = MaterialTheme.typography.titleMediumEmphasized)
                Text(
                    "for ${formatClock(((now - since) / 1000).coerceAtLeast(0))}",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                )
            }
            Button(onClick = { active.resume() }, shapes = ButtonDefaults.shapes()) {
                Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                Text(" Resume")
            }
        }
    }
}

@Composable
private fun RestToolbar(session: Session, now: Long) {
    val active = LocalContext.current.container.active
    val left = (((session.restEndsAt ?: now) - now) / 1000).coerceAtLeast(0)
    val total = session.restTotalSeconds.coerceAtLeast(1)
    androidx.compose.material3.Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 6.dp,
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { active.adjustRest(-15) }) { Text("−15") }
                Text(
                    formatClock(left),
                    style = MaterialTheme.typography.displaySmallEmphasized.copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                TextButton(onClick = { active.adjustRest(15) }) { Text("+15") }
                FilledTonalButton(onClick = { active.skipRest() }, shapes = ButtonDefaults.shapes()) { Text("Skip") }
            }
            LinearWavyProgressIndicator(
                progress = { 1f - left.toFloat() / total },
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp).size(width = 260.dp, height = 10.dp),
            )
        }
    }
}

/** Template editor: makes the template a pool and sets how many exercises it draws. */
@Composable
private fun PoolSettings(session: Session, store: SessionStore) {
    val count = session.exercises.distinctBy { it.exerciseId }.size
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.padding(top = 8.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Shuffle, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.tertiary)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Pool", style = MaterialTheme.typography.titleSmallEmphasized)
                    Text(
                        "Each workout draws a random few of these exercises, in random order.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = session.isPool, onCheckedChange = { on -> store.update { it.copy(isPool = on) } })
            }
            if (session.isPool) {
                val draw = session.poolDraw ?: DEFAULT_POOL_DRAW
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Text("Draws by default", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(start = 32.dp))
                    IconButton(onClick = { store.update { it.copy(poolDraw = (draw - 1).coerceAtLeast(1)) } }, enabled = draw > 1) { Icon(Icons.Filled.Remove, "Fewer") }
                    Text(if (count > 0) "$draw of $count" else "$draw", style = MaterialTheme.typography.titleSmallEmphasized)
                    IconButton(onClick = { store.update { it.copy(poolDraw = draw + 1) } }) { Icon(Icons.Filled.Add, "More") }
                }
            }
        }
    }
}

/** Live pool workout: redraw before starting, or pull one more from the pool. */
@Composable
private fun PoolControls(session: Session) {
    val c = LocalContext.current.container
    val left = session.poolLeft.size
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (session.doneSetCount == 0) {
            FilledTonalButton(onClick = { c.active.start(session.reshuffled()) }, shapes = ButtonDefaults.shapes()) {
                Icon(Icons.Filled.Shuffle, null, Modifier.size(18.dp))
                Text(" Reshuffle")
            }
        }
        OutlinedButton(onClick = { c.active.update { it.drawAnother() } }, enabled = left > 0, shapes = ButtonDefaults.shapes()) {
            Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
            Text(" Draw another")
        }
        Text("$left left in pool", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
