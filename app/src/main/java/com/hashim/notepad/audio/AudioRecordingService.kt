package com.hashim.notepad.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.hashim.notepad.MainActivity
import com.hashim.notepad.R
import com.hashim.notepad.data.NotePadRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

class AudioRecordingService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handler = Handler(Looper.getMainLooper())
    /** Android dispatches service commands on the main looper; this also protects callback races. */
    private val commandLock = Any()
    private var repository: NotePadRepository? = null
    private var recordingId: String? = null
    private var notebookId: String? = null
    private var title: String = "Lecture recording"
    private var quality = AudioRecordingQuality.SPEECH
    private var recorder: MediaRecorder? = null
    private var continuousCapture: ContinuousAudioCapture? = null
    private var segmentFile: File? = null
    private var segmentStartedAt = 0L
    private var segmentElapsedBeforePause = 0L
    private var recordingStartedAt = 0L
    private var segmentIndex = 0
    private var paused = false
    private var pauseStartedElapsed = 0L
    private var focusRequest: AudioFocusRequest? = null
    private var audioManager: AudioManager? = null
    @Volatile private var stopping = false
    private var fallbackAttempted = false
    /** Segment metadata is serialized so rollover callbacks cannot reorder the manifest. */
    private var segmentWrites: Deferred<Unit> = CompletableDeferred<Unit>().apply { complete(Unit) }

    private val rollover = Runnable {
        synchronized(commandLock) {
            val id = recordingId ?: return@Runnable
            val segment = finalizeSegment()
            if (segment != null) {
                serviceScope.launch {
                    enqueueSegment(id, segment.name, segment.durationMs)
                    segmentWrites.await()
                    withContext(Dispatchers.Main) {
                        synchronized(commandLock) {
                            if (!paused && recordingId != null) startSegment()
                        }
                    }
                }
            } else if (!paused && recordingId != null) {
                startSegment()
            }
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (AudioFocusPolicy.shouldPause(change)) handler.post { synchronized(commandLock) { pauseForFocusLoss() } }
    }

    override fun onCreate() {
        super.onCreate()
        repository = NotePadRepository.get(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        synchronized(commandLock) {
            when (intent?.action) {
                ACTION_START -> beginRecording(
                    intent.getStringExtra(EXTRA_RECORDING_ID).orEmpty(),
                    intent.getStringExtra(EXTRA_NOTEBOOK_ID).orEmpty(),
                    intent.getStringExtra(EXTRA_TITLE).orEmpty(),
                    AudioRecordingQuality.fromStored(intent.getStringExtra(EXTRA_QUALITY)),
                )
                ACTION_STOP -> stopRecording()
                ACTION_PAUSE -> pauseForFocusLoss()
                ACTION_RESUME -> resumeRecording()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        val hasActiveCapture = synchronized(commandLock) {
            recordingId != null || recorder != null || continuousCapture != null
        }
        if (hasActiveCapture) stopRecording() else abandonAudioFocus()
        super.onDestroy()
    }

    private fun beginRecording(id: String, notebook: String, recordingTitle: String, selectedQuality: AudioRecordingQuality) {
        if (id.isBlank() || notebook.isBlank()) {
            stopSelf()
            return
        }
        if (recordingId == id && (recorder != null || continuousCapture != null)) return
        when (appSessionOwner.tryClaim(id, notebook)) {
            AudioSessionOwner.StartResult.ALREADY_OWNED -> {
                if (recordingId == id && notebookId == notebook) return
                reportRecordingError(
                    id,
                    "This recording session is already owned by another service transition.",
                    rollback = true,
                )
                return
            }
            AudioSessionOwner.StartResult.REJECTED -> {
                reportRecordingError(
                    id,
                    "Another notebook is already recording. Stop that recording before starting a new one.",
                    rollback = true,
                )
                return
            }
            AudioSessionOwner.StartResult.CLAIMED -> Unit
        }
        stopping = false
        fallbackAttempted = false
        recordingId = id
        serviceRecordingId = id
        notebookId = notebook
        title = recordingTitle.ifBlank { "Lecture recording" }
        // Freeze the profile until Stop: every segment in this session uses the same encoder settings.
        quality = selectedQuality
        recordingStartedAt = SystemClock.elapsedRealtime()
        val directory = File(File(filesDir, "audio"), id).apply { mkdirs() }
        segmentIndex = (directory.listFiles().orEmpty().mapNotNull {
            Regex("segment-(\\d+)\\.m4a(?:\\.tmp)?").matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull()
        }.maxOrNull() ?: -1) + 1
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            reportRecordingError(id, "Microphone permission is no longer granted; recording stopped.")
            stopRecording()
            return
        }
        try {
            startForegroundCompat(buildNotification())
            requestAudioFocus()
        } catch (error: Throwable) {
            Log.e(TAG, "Recording service startup failed for $id", error)
            reportRecordingError(id, "Recording service could not start: ${error.message ?: "unknown error"}")
            stopRecording()
            return
        }
        val audioDirectory = File(File(filesDir, "audio"), id).apply { mkdirs() }
        lateinit var capture: ContinuousAudioCapture
        capture = ContinuousAudioCapture(
            directory = audioDirectory,
            initialSegmentIndex = segmentIndex,
            quality = quality,
            onSegmentFinished = { name, duration -> enqueueSegment(id, name, duration) },
            onFailure = { error ->
                handler.post {
                    handleContinuousFailure(capture, id, error)
                }
            },
        )
        continuousCapture = capture
        if (!capture.start()) {
            continuousCapture = null
            reportRecordingError(id, "Continuous microphone capture is unavailable; switched to compatibility recording.")
        }
        // MediaRecorder remains a conservative compatibility fallback when codec setup fails.
        // It can have a small restart gap; continuous capture is used whenever the platform accepts it.
        if (continuousCapture == null) startSegment()
    }

    /** Runtime AAC/AudioRecord failures must not discard segments that the capture loop finished. */
    private fun handleContinuousFailure(capture: ContinuousAudioCapture, id: String, error: Throwable) {
        if (stopping || continuousCapture !== capture || recordingId != id || fallbackAttempted) return
        fallbackAttempted = true
        continuousCapture = null // The capture loop has already released its AudioRecord/codec.
        Log.e(TAG, "Continuous audio capture failed for $id; falling back once", error)
        reportRecordingError(
            id,
            "Continuous microphone capture failed; switched to compatibility recording. Existing audio was preserved.",
        )
        startSegment()
        if (recorder == null && recordingId == id) {
            reportRecordingError(id, "Compatibility recording could not start; recording stopped.")
            stopRecording()
        }
    }

    private fun startSegment() {
        val id = recordingId ?: return
        val directory = File(File(filesDir, "audio"), id).apply { mkdirs() }
        segmentIndex = nextAudioSegmentIndex(directory, segmentIndex)
        val basename = String.format(Locale.ROOT, "segment-%04d.m4a", segmentIndex++)
        val temp = File(directory, "$basename.tmp")
        temp.delete()
        val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else MediaRecorder()
        try {
            mediaRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mediaRecorder.setAudioChannels(quality.channels)
            mediaRecorder.setAudioSamplingRate(quality.sampleRate)
            mediaRecorder.setAudioEncodingBitRate(quality.bitRate)
            mediaRecorder.setOutputFile(temp.absolutePath)
            mediaRecorder.prepare()
            mediaRecorder.start()
            if (paused && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) mediaRecorder.pause()
            recorder = mediaRecorder
            segmentFile = temp
            segmentStartedAt = SystemClock.elapsedRealtime()
            handler.removeCallbacks(rollover)
            handler.postDelayed(rollover, SEGMENT_LENGTH_MS)
        } catch (error: Exception) {
            Log.e(TAG, "MediaRecorder setup failed for ${id}", error)
            runCatching { mediaRecorder.release() }
            temp.delete()
            reportRecordingError(id, "Audio recording could not start: ${error.message ?: "unknown error"}")
            stopRecording()
        }
    }

    private data class FinishedSegment(val name: String, val durationMs: Long)

    private fun finalizeSegment(): FinishedSegment? {
        handler.removeCallbacks(rollover)
        val current = recorder ?: return null
        recorder = null
        val temp = segmentFile
        segmentFile = null
        val fallbackDuration = (SystemClock.elapsedRealtime() - segmentStartedAt).coerceAtLeast(0)
        val stopped = runCatching { current.stop() }.isSuccess
        runCatching { current.reset() }
        runCatching { current.release() }
        if (!stopped || temp == null || temp.length() == 0L) {
            temp?.delete()
            return null
        }
        val completed = File(temp.parentFile, temp.name.removeSuffix(".tmp"))
        if (completed.exists()) completed.delete()
        if (!temp.renameTo(completed)) {
            temp.delete()
            return null
        }
        val duration = runCatching {
            MediaMetadataRetriever().use { metadata ->
                metadata.setDataSource(completed.absolutePath)
                metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            }
        }.getOrNull() ?: fallbackDuration
        return FinishedSegment(completed.name, duration)
    }

    private fun stopRecording() {
        val id: String?
        val capture: ContinuousAudioCapture?
        synchronized(commandLock) {
            if (stopping) return
            stopping = true
            handler.removeCallbacks(rollover)
            id = recordingId
            capture = continuousCapture
            continuousCapture = null
            recordingId = null
            notebookId = null
            paused = false
        }
        abandonAudioFocus()
        if (id == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        // AudioRecord.stop/join and MediaRecorder.stop/metadata parsing can block. Keep the
        // foreground service and ownership gate until this serialized IO finalizer completes.
        serviceScope.launch {
            try {
                capture?.stop()
                val segment = if (capture == null) finalizeSegment() else null
                segment?.let { enqueueSegment(id, it.name, it.durationMs) }
                segmentWrites.await()
                repository?.finishAudioRecording(id)
            } finally {
                releaseSession(id)
            }
            withContext(Dispatchers.Main) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun enqueueSegment(id: String, name: String, durationMs: Long) {
        val previous = segmentWrites
        segmentWrites = serviceScope.async(Dispatchers.IO) {
            previous.await()
            repository?.appendAudioSegment(id, name, durationMs)
        }
    }

    private fun releaseSession(id: String) {
        appSessionOwner.release(id)
        if (serviceRecordingId == id) serviceRecordingId = null
    }

    private fun pauseForFocusLoss() {
        if (continuousCapture != null) {
            if (paused) return
            continuousCapture?.pause()
            paused = true
            val id = recordingId ?: return
            val time = (SystemClock.elapsedRealtime() - recordingStartedAt).coerceAtLeast(0)
            pauseStartedElapsed = time
            serviceScope.launch { repository?.addAudioMarker(id, time, "pause-start") }
            updateNotification()
            return
        }
        val current = recorder ?: return
        if (paused) return
        runCatching { current.pause() }.onSuccess {
            paused = true
            segmentElapsedBeforePause = (SystemClock.elapsedRealtime() - segmentStartedAt).coerceAtLeast(0)
            handler.removeCallbacks(rollover)
            val id = recordingId ?: return
            val time = (SystemClock.elapsedRealtime() - recordingStartedAt).coerceAtLeast(0)
            pauseStartedElapsed = time
            serviceScope.launch { repository?.addAudioMarker(id, time, "pause-start") }
            updateNotification()
        }
    }

    private fun resumeRecording() {
        if (continuousCapture != null) {
            if (!paused) return
            continuousCapture?.resume()
            val resumedAt = (SystemClock.elapsedRealtime() - recordingStartedAt).coerceAtLeast(0)
            val id = recordingId
            if (id != null) serviceScope.launch { repository?.addAudioMarker(id, resumedAt, "pause-end") }
            paused = false
            updateNotification()
            return
        }
        val current = recorder ?: return
        if (!paused) return
        runCatching { current.resume() }.onSuccess {
            val resumedAt = (SystemClock.elapsedRealtime() - recordingStartedAt).coerceAtLeast(0)
            val id = recordingId
            if (id != null) serviceScope.launch { repository?.addAudioMarker(id, resumedAt, "pause-end") }
            paused = false
            segmentStartedAt = SystemClock.elapsedRealtime() - segmentElapsedBeforePause
            handler.postDelayed(rollover, (SEGMENT_LENGTH_MS - segmentElapsedBeforePause).coerceAtLeast(500L))
            updateNotification()
        }
    }

    private fun requestAudioFocus() {
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setOnAudioFocusChangeListener(focusListener, handler)
                .build()
            focusRequest = request
            val result = audioManager?.requestAudioFocus(request) ?: AudioManager.AUDIOFOCUS_REQUEST_FAILED
            if (!AudioFocusPolicy.isGranted(result)) {
                throw IllegalStateException(
                    if (result == AudioManager.AUDIOFOCUS_REQUEST_DELAYED) {
                        "Audio focus is delayed; recording did not start."
                    } else {
                        "Audio focus was denied; recording did not start."
                    },
                )
            }
        } else {
            @Suppress("DEPRECATION")
            val result = audioManager?.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            ) ?: AudioManager.AUDIOFOCUS_REQUEST_FAILED
            if (!AudioFocusPolicy.isGranted(result)) {
                throw IllegalStateException("Audio focus was denied; recording did not start.")
            }
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager?.abandonAudioFocus(focusListener)
        }
        focusRequest = null
        audioManager = null
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopService = PendingIntent.getService(
            this,
            2,
            Intent(this, AudioRecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(if (paused) "Recording paused" else "Recording lecture audio")
            .setContentText(title)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                if (paused) "Resume" else "Pause",
                PendingIntent.getService(
                    this,
                    3,
                    Intent(this, AudioRecordingService::class.java)
                        .setAction(if (paused) ACTION_RESUME else ACTION_PAUSE),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopService)
            .build()
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Audio recording", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    private fun reportRecordingError(id: String, message: String, rollback: Boolean = false) {
        Log.e(TAG, "Recording $id: $message")
        sendBroadcast(
            Intent(ACTION_RECORDING_ERROR)
                .setPackage(packageName)
                .putExtra(EXTRA_RECORDING_ID, id)
                .putExtra(EXTRA_ROLLBACK, rollback)
                .putExtra(EXTRA_ERROR, message),
        )
    }

    companion object {
        const val ACTION_START = "com.hashim.notepad.audio.START"
        const val ACTION_STOP = "com.hashim.notepad.audio.STOP"
        const val ACTION_PAUSE = "com.hashim.notepad.audio.PAUSE"
        const val ACTION_RESUME = "com.hashim.notepad.audio.RESUME"
        const val ACTION_RECORDING_ERROR = "com.hashim.notepad.audio.RECORDING_ERROR"
        const val EXTRA_RECORDING_ID = "recording_id"
        const val EXTRA_NOTEBOOK_ID = "notebook_id"
        const val EXTRA_TITLE = "recording_title"
        const val EXTRA_QUALITY = "recording_quality"
        const val EXTRA_ERROR = "recording_error"
        const val EXTRA_ROLLBACK = "rollback_recording"
        private const val CHANNEL_ID = "lecture_recordings"
        private const val NOTIFICATION_ID = 3102
        private const val SEGMENT_LENGTH_MS = AudioRecordingQuality.SEGMENT_LENGTH_MS
        private const val TAG = "AudioRecordingService"
        private val appSessionOwner = AudioSessionOwner()
        @Volatile private var serviceRecordingId: String? = null

        fun cleanupInterruptedFiles(context: android.content.Context) {
            val audioRoot = File(context.filesDir, "audio")
            AudioFileRecovery.deleteInterruptedTempFiles(audioRoot, serviceRecordingId)
            if (serviceRecordingId != null) return
            val recoveryId = "recovery-${UUID.randomUUID()}"
            if (appSessionOwner.tryClaim(recoveryId, "recovery") != AudioSessionOwner.StartResult.CLAIMED) return
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    val repo = NotePadRepository.get(context.applicationContext)
                    repo.activeAudioRecordings().forEach { recording ->
                        // Recovery owns the same gate as a live service session. A live start can
                        // neither replace recovery nor be finalized by a queued old cleanup.
                        if (appSessionOwner.current()?.recordingId != recoveryId) return@launch
                        val directory = File(audioRoot, recording.id)
                        val stored = recording.segments.toSet()
                        directory.listFiles().orEmpty()
                            .filter { it.isFile && it.extension == "m4a" && it.name !in stored }
                            .sortedBy(File::getName)
                            .forEach { file ->
                                if (appSessionOwner.current()?.recordingId != recoveryId) return@forEach
                                repo.appendAudioSegment(recording.id, file.name, audioDuration(file))
                            }
                        if (appSessionOwner.current()?.recordingId == recoveryId) {
                            repo.finishAudioRecording(recording.id)
                        }
                    }
                } finally {
                    appSessionOwner.release(recoveryId)
                }
            }
        }

        private fun audioDuration(file: File): Long = runCatching {
            MediaMetadataRetriever().use { metadata ->
                metadata.setDataSource(file.absolutePath)
                metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            }
        }.getOrNull() ?: SEGMENT_LENGTH_MS
    }
}
