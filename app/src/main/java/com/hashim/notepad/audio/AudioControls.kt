package com.hashim.notepad.audio

import android.Manifest
import android.content.BroadcastReceiver
import android.media.MediaMetadataRetriever
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.hashim.notepad.data.AudioRecording
import com.hashim.notepad.ui.AppAlertDialog
import com.hashim.notepad.ui.AppButton
import com.hashim.notepad.ui.AppIconButton
import com.hashim.notepad.ui.AppLabeledNormalizedSlider
import com.hashim.notepad.ui.AppRadio
import com.hashim.notepad.ui.AppTextButton
import com.hashim.notepad.ui.NotePadTheme
import com.hashim.notepad.ui.ButtonKind
import com.hashim.notepad.ui.ButtonSize
import com.hashim.notepad.ui.FloatingPill
import com.hashim.notepad.ui.PopoverCard
import com.hashim.notepad.ui.rememberReducedMotion
import com.hashim.notepad.ui.icons.AppIcons
import com.hashim.notepad.data.InkTimestamp
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.Page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.UUID

@Composable
internal fun AudioRecorderButton(
    repo: NotePadRepository,
    notebookId: String,
    notebookTitle: String,
    onRecordingSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recordings by repo.audioRecordings(notebookId).collectAsState(initial = emptyList())
    val active = recordings.firstOrNull(AudioRecording::active)
    var showRationale by remember { mutableStateOf(false) }
    var showDenied by remember { mutableStateOf(false) }
    var recordingError by remember { mutableStateOf<String?>(null) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: android.content.Context, intent: Intent) {
                if (intent.action == AudioRecordingService.ACTION_RECORDING_ERROR) {
                    if (intent.getBooleanExtra(AudioRecordingService.EXTRA_ROLLBACK, false)) {
                        intent.getStringExtra(AudioRecordingService.EXTRA_RECORDING_ID)
                            ?.takeIf(String::isNotBlank)
                            ?.let { id -> scope.launch { repo.finishAudioRecording(id) } }
                    }
                    recordingError = intent.getStringExtra(AudioRecordingService.EXTRA_ERROR)
                        ?: "Audio recording reported an unknown error."
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(AudioRecordingService.ACTION_RECORDING_ERROR),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    val audioPreferences = remember(context) {
        context.getSharedPreferences(AudioRecordingQuality.PREFERENCES_NAME, android.content.Context.MODE_PRIVATE)
    }
    var quality by remember {
        mutableStateOf(AudioRecordingQuality.fromStored(audioPreferences.getString(AudioRecordingQuality.PREFERENCE_KEY, null)))
    }
    fun requiredPermissionsGranted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    fun startRecording() {
        scope.launch {
            val id = UUID.randomUUID().toString()
            var created = false
            runCatching {
                repo.createAudioRecording(id, notebookId, "${notebookTitle.ifBlank { "Lecture" }} recording")
                created = true
                val start = Intent(context, AudioRecordingService::class.java)
                    .setAction(AudioRecordingService.ACTION_START)
                    .putExtra(AudioRecordingService.EXTRA_RECORDING_ID, id)
                    .putExtra(AudioRecordingService.EXTRA_NOTEBOOK_ID, notebookId)
                    .putExtra(AudioRecordingService.EXTRA_TITLE, notebookTitle)
                    .putExtra(AudioRecordingService.EXTRA_QUALITY, quality.name)
                ContextCompat.startForegroundService(context, start)
                onRecordingSelected(id)
            }.onFailure {
                if (created) repo.finishAudioRecording(id)
                recordingError = "Recording could not start: ${it.message ?: "unknown error"}"
            }
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        if (results[Manifest.permission.RECORD_AUDIO] == true && requiredPermissionsGranted()) startRecording() else {
            showDenied = true
        }
    }

    val reducedMotion = rememberReducedMotion()
    val pulse = if (reducedMotion || active == null) 1f else {
        rememberInfiniteTransition(label = "recording-pulse").animateFloat(
            initialValue = 0.86f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
            label = "recording-pulse-alpha",
        ).value
    }
    AppIconButton(
        icon = if (active != null) AppIcons.Stop else AppIcons.Mic,
        contentDescription = if (active != null) "Stop audio recording" else "Record lecture audio",
        tint = if (active != null) NotePadTheme.tokens.danger else null,
        modifier = Modifier.graphicsLayer { alpha = if (active != null) pulse else 1f }.then(modifier),
        onClick = {
            if (active != null) {
                context.startService(Intent(context, AudioRecordingService::class.java).setAction(AudioRecordingService.ACTION_STOP))
            } else {
                showRationale = true
            }
        },
    )

    if (showRationale) {
        AppAlertDialog(
            onDismissRequest = { showRationale = false },
            title = { Text("Record lecture audio") },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Choose a quality for this recording. Short segments sync separately, so long lectures do not need one large upload.")
                    AudioRecordingQuality.entries.forEach { option ->
                        Row(
                            Modifier.fillMaxWidth().selectable(
                                selected = quality == option,
                                role = Role.RadioButton,
                                onClick = { quality = option },
                            ).padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AppRadio(selected = quality == option, onClick = null)
                            Column(Modifier.weight(1f)) {
                                Text(option.label, style = MaterialTheme.typography.labelLarge)
                                Text(
                                    if (option == AudioRecordingQuality.SPEECH) "48 kbps · mono · about 22 MB/hour"
                                    else "96 kbps · mono · about 43 MB/hour",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                    Text("Estimates vary by device. Microphone permission is required. Notifications are optional, but allow the recording controls to remain visible in the notification shade. Existing recordings are unchanged.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                AppButton("Continue", onClick = {
                    showRationale = false
                    audioPreferences.edit().putString(AudioRecordingQuality.PREFERENCE_KEY, quality.name).apply()
                    val permissions = arrayOf(Manifest.permission.RECORD_AUDIO)
                    if (requiredPermissionsGranted()) {
                        startRecording()
                    } else {
                        permissionLauncher.launch(permissions)
                    }
                }, kind = ButtonKind.Primary, size = ButtonSize.Small)
            },
            dismissButton = { AppTextButton("Cancel", onClick = { showRationale = false }) },
        )
    }
    if (showDenied) {
        AppAlertDialog(
            onDismissRequest = { showDenied = false },
            title = { Text("Microphone permission needed") },
            text = { Text("Allow microphone access to record lecture audio. Notification permission is optional and is not required for microphone capture. Your notes remain available if you choose not to enable it.") },
            confirmButton = {
                AppTextButton("Open settings", onClick = {
                    showDenied = false
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                })
            },
            dismissButton = { AppTextButton("Not now", onClick = { showDenied = false }) },
        )
    }
    recordingError?.let { message ->
        AppAlertDialog(
            onDismissRequest = { recordingError = null },
            title = { Text("Recording issue") },
            text = { Text(message) },
            confirmButton = { AppTextButton("OK", onClick = { recordingError = null }) },
        )
    }
}

@Composable
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun AudioPlaybackBar(
    repo: NotePadRepository,
    notebookId: String,
    pages: List<Page>,
    recordingId: String?,
    onRecordingIdChange: (String?) -> Unit,
    onPlaybackState: (String?, Long, List<InkTimestamp>) -> Unit,
    onNavigateToPage: (String) -> Unit = {},
    seekToMs: Long? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val recordings by repo.audioRecordings(notebookId).collectAsState(initial = emptyList())
    val recording = recordings.firstOrNull { it.id == recordingId }
    // Compose host tests can resume effects from a non-main dispatcher. Do not even construct the
    // player there: Media3's applicationLooper contract covers construction, every accessor, and
    // release, not just playback calls.
    var player by remember(context) { mutableStateOf<ExoPlayer?>(null) }
    val mainDispatcher = remember { Dispatchers.Main.immediate }
    val scope = rememberCoroutineScope()
    LaunchedEffect(context) {
        withContext(mainDispatcher) {
            player = ExoPlayer.Builder(context.applicationContext)
                .setLooper(Looper.getMainLooper())
                .build()
        }
    }
    DisposableEffect(context) {
        onDispose {
            val current = player
            if (current != null) {
                // onDispose is normally main-threaded, but posting makes teardown deterministic
                // for Robolectric and for hosts that dispose a composition from a test dispatcher.
                android.os.Handler(Looper.getMainLooper()).post { current.release() }
            }
            player = null
        }
    }
    val exoPlayer = player
    var timestamps by remember(recordingId) { mutableStateOf(emptyList<InkTimestamp>()) }
    var positionMs by remember(recordingId) { mutableLongStateOf(0L) }
    var durationMs by remember(recordingId) { mutableLongStateOf(0L) }
    var playing by remember(recordingId) { mutableStateOf(false) }
    var speed by remember(recordingId) { mutableFloatStateOf(1f) }
    var segmentDurationsMs by remember(recordingId) { mutableStateOf(emptyList<Long>()) }
    var playableSegmentIndices by remember(recordingId) { mutableStateOf(emptyList<Int>()) }
    var playbackError by remember(recordingId) { mutableStateOf<String?>(null) }

    fun globalPositionOnMain(p: ExoPlayer): Long =
        playableSegmentIndices.getOrNull(p.currentMediaItemIndex)?.let { originalIndex ->
            segmentDurationsMs.take(originalIndex).sum() + p.currentPosition.coerceAtLeast(0)
        } ?: p.currentPosition.coerceAtLeast(0)

    fun seekGlobal(position: Long) {
        val p = exoPlayer ?: return
        scope.launch(mainDispatcher) {
            val segment = AudioTimeline.segmentAt(segmentDurationsMs, position) ?: return@launch
            val playableIndex = playableSegmentIndices.indexOf(segment.segmentIndex)
            if (playableIndex < 0) {
                playbackError = "This point is in a missing or corrupt audio segment. The timeline position was preserved."
                return@launch
            }
            p.seekTo(playableIndex, segment.offsetMs)
        }
    }

    LaunchedEffect(recordingId, exoPlayer) {
        val p = exoPlayer ?: return@LaunchedEffect
        timestamps = recordingId?.let { repo.inkTimestamps(it) }.orEmpty()
        withContext(mainDispatcher) {
            onPlaybackState(recordingId, 0L, timestamps)
            positionMs = 0L
            durationMs = 0L
            playing = false
            p.stop()
            p.clearMediaItems()
        }
        val selected = recording ?: return@LaunchedEffect
        val resolvedFiles = selected.segments.map { segment ->
            AudioSegmentFiles.resolve(context.filesDir, selected.id, segment)?.takeIf(File::isFile)
        }
        val knownDurations = withContext(Dispatchers.IO) { resolvedFiles.map { it?.let(::readDuration) } }
        val plan = AudioTimeline.playbackPlan(selected.segments, knownDurations, selected.durationMs)
        val mediaFiles = resolvedFiles.mapIndexedNotNull { index, file -> file?.takeIf { plan[index].available } }
        segmentDurationsMs = plan.map(AudioPlaybackSegment::durationMs)
        playableSegmentIndices = plan.mapIndexedNotNull { index, item -> index.takeIf { item.available } }
        playbackError = plan.filterNot(AudioPlaybackSegment::available).joinToString(", ") { it.name }
            .takeIf(String::isNotBlank)
            ?.let { "Unavailable audio segment(s): $it. Timeline links remain at their recorded positions." }
        val mediaItems = mediaFiles.map { MediaItem.fromUri(Uri.fromFile(it)) }
        withContext(mainDispatcher) {
            durationMs = segmentDurationsMs.sum().takeIf { it > 0 } ?: selected.durationMs
            if (mediaItems.isNotEmpty()) {
                p.setMediaItems(mediaItems)
                p.prepare()
            }
        }
    }
    LaunchedEffect(seekToMs, exoPlayer) {
        val position = seekToMs ?: return@LaunchedEffect
        val p = exoPlayer ?: return@LaunchedEffect
        withContext(mainDispatcher) {
            AudioTimeline.segmentAt(segmentDurationsMs, position)?.let { segment ->
                p.seekTo(segment.segmentIndex, segment.offsetMs)
            }
        }
    }
    LaunchedEffect(recording?.segments, recording?.active, exoPlayer) {
        val p = exoPlayer ?: return@LaunchedEffect
        val selected = recording ?: return@LaunchedEffect
        if (selected.active || selected.id != recordingId) return@LaunchedEffect
        val resolvedFiles = selected.segments.map { segment ->
            AudioSegmentFiles.resolve(context.filesDir, selected.id, segment)?.takeIf(File::isFile)
        }
        val knownDurations = withContext(Dispatchers.IO) { resolvedFiles.map { it?.let(::readDuration) } }
        val plan = AudioTimeline.playbackPlan(selected.segments, knownDurations, selected.durationMs)
        val mediaFiles = resolvedFiles.mapIndexedNotNull { index, file -> file?.takeIf { plan[index].available } }
        val durations = plan.map(AudioPlaybackSegment::durationMs)
        val playable = plan.mapIndexedNotNull { index, item -> index.takeIf { item.available } }
        playableSegmentIndices = playable
        playbackError = plan.filterNot(AudioPlaybackSegment::available).joinToString(", ") { it.name }
            .takeIf(String::isNotBlank)
            ?.let { "Unavailable audio segment(s): $it. Timeline links remain at their recorded positions." }
        val mediaItems = mediaFiles.map { MediaItem.fromUri(Uri.fromFile(it)) }
        withContext(mainDispatcher) {
            val position = globalPositionOnMain(p)
            segmentDurationsMs = durations
            durationMs = durations.sum().takeIf { it > 0 } ?: selected.durationMs
            if (mediaItems.isNotEmpty()) {
                p.setMediaItems(mediaItems)
                p.prepare()
                AudioTimeline.segmentAt(durations, position)?.let { segment ->
                    playable.indexOf(segment.segmentIndex).takeIf { it >= 0 }?.let { p.seekTo(it, segment.offsetMs) }
                }
            }
        }
    }
    LaunchedEffect(exoPlayer, recordingId) {
        val p = exoPlayer ?: return@LaunchedEffect
        while (isActive) {
            withContext(mainDispatcher) {
                positionMs = globalPositionOnMain(p)
                durationMs = segmentDurationsMs.sum().takeIf { it > 0 } ?: recording?.durationMs ?: 0L
                playing = p.isPlaying
                onPlaybackState(recordingId, positionMs, timestamps)
            }
            delay(250)
        }
    }

    if (recordingId != null && recording != null) {
        PopoverCard(modifier.fillMaxWidth().widthIn(max = 560.dp).padding(horizontal = 16.dp).navigationBarsPadding()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(recording.title, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.labelLarge)
                    Text(
                        "${formatAudioTime(positionMs)} / ${formatAudioTime(durationMs)}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    AppTextButton("${speed}×", onClick = {
                        val next = AUDIO_SPEEDS[(AUDIO_SPEEDS.indexOf(speed).coerceAtLeast(0) + 1) % AUDIO_SPEEDS.size]
                        speed = next
                        exoPlayer?.let { p -> scope.launch(mainDispatcher) { p.setPlaybackSpeed(next) } }
                    })
                    AppIconButton(AppIcons.Close, "Close audio player", onClick = { onRecordingIdChange(null) }, size = 40.dp)
                }
                AppLabeledNormalizedSlider(
                    label = "Audio timeline",
                    value = positionMs.toFloat().coerceIn(0f, durationMs.coerceAtLeast(1).toFloat()),
                    onValueChange = { value -> positionMs = value.toLong(); seekGlobal(positionMs) },
                    valueRange = 0f..durationMs.coerceAtLeast(1).toFloat(),
                    valueText = "${formatAudioTime(positionMs)} / ${formatAudioTime(durationMs)}",
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppIconButton(AppIcons.Rewind, "Back 10 seconds", onClick = { seekGlobal((positionMs - 10_000).coerceAtLeast(0)) }, size = 40.dp)
                    AppIconButton(
                        icon = if (playing) AppIcons.Pause else AppIcons.Play,
                        contentDescription = if (playing) "Pause audio" else "Play audio",
                        enabled = recording.segments.isNotEmpty() && exoPlayer != null,
                        onClick = {
                            val p = exoPlayer ?: return@AppIconButton
                            scope.launch(mainDispatcher) {
                                if (p.isPlaying) p.pause() else {
                                    if (globalPositionOnMain(p) >= durationMs) {
                                        AudioTimeline.segmentAt(segmentDurationsMs, 0L)?.let { segment ->
                                            p.seekTo(segment.segmentIndex, segment.offsetMs)
                                        }
                                    }
                                    p.play()
                                }
                            }
                        },
                    )
                    AppIconButton(AppIcons.FastForward, "Forward 10 seconds", onClick = { seekGlobal((positionMs + 10_000).coerceAtMost(durationMs)) }, size = 40.dp)
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        timestamps.forEach { marker ->
                            val pageNumber = pages.indexOfFirst { it.id == marker.pageId } + 1
                            if (pageNumber > 0) {
                                AppTextButton(
                                    "${marker.itemKind} · p$pageNumber · ${formatAudioTime(marker.timeMs)}",
                                    onClick = { seekGlobal(marker.timeMs) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun readDuration(file: File): Long = runCatching {
    MediaMetadataRetriever().use { retriever ->
        retriever.setDataSource(file.absolutePath)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    }
}.getOrDefault(0L)

private val AUDIO_SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

private fun formatAudioTime(timeMs: Long): String {
    val totalSeconds = (timeMs.coerceAtLeast(0) / 1000).toInt()
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}
