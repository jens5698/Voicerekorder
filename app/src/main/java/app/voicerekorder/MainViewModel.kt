package app.voicerekorder

import android.app.Application
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PlayerState(
    val file: File? = null,
    val playing: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
)

class MainViewModel(private val app: Application) : AndroidViewModel(app) {
    private val store = RecordingStore(app)

    private val _recordings = MutableStateFlow<List<Recording>>(emptyList())
    val recordings = _recordings.asStateFlow()

    private val _player = MutableStateFlow(PlayerState())
    val player = _player.asStateFlow()

    private val _messages = Channel<Int>(Channel.BUFFERED)
    val messages = merge(_messages.receiveAsFlow(), RecorderService.messages)

    private var mediaPlayer: MediaPlayer? = null
    private var progress: Job? = null

    private val audioManager = app.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pausePlayback()
        }
        .build()

    init {
        // Lädt beim Start und nach jeder beendeten Aufnahme neu.
        viewModelScope.launch {
            RecorderService.state.map { it.phase == Phase.IDLE }.distinctUntilChanged().collect { idle ->
                if (idle) refresh()
            }
        }
    }

    private suspend fun refresh() {
        _recordings.value = withContext(Dispatchers.IO) { store.list() }
    }

    fun startRecording() {
        stopPlayback()
        RecorderService.start(app)
    }

    fun togglePlayback(recording: Recording) {
        val current = mediaPlayer
        when {
            _player.value.file != recording.file || current == null -> open(recording)
            _player.value.playing -> pausePlayback()
            else -> resumePlayback(current)
        }
    }

    private fun open(recording: Recording) {
        stopPlayback()
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(attributes)
            mp.setDataSource(recording.file.path)
            mp.prepare()
        } catch (_: Exception) {
            mp.release()
            _messages.trySend(R.string.error_play)
            return
        }
        mp.setOnCompletionListener { stopPlayback() }
        mediaPlayer = mp
        _player.value = PlayerState(recording.file, durationMs = mp.duration)
        resumePlayback(mp)
    }

    private fun resumePlayback(mp: MediaPlayer) {
        if (audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            _messages.trySend(R.string.error_play)
            return
        }
        mp.start()
        _player.update { it.copy(playing = true) }
        progress?.cancel()
        progress = viewModelScope.launch {
            while (true) {
                _player.update { it.copy(positionMs = mp.currentPosition) }
                delay(100)
            }
        }
    }

    private fun pausePlayback() {
        val mp = mediaPlayer ?: return
        if (!_player.value.playing) return
        progress?.cancel()
        mp.pause()
        audioManager.abandonAudioFocusRequest(focus)
        _player.update { it.copy(playing = false, positionMs = mp.currentPosition) }
    }

    fun seekTo(ms: Int) {
        mediaPlayer?.seekTo(ms.toLong(), MediaPlayer.SEEK_CLOSEST)
        _player.update { it.copy(positionMs = ms) }
    }

    private fun stopPlayback() {
        progress?.cancel()
        mediaPlayer?.release()
        mediaPlayer = null
        audioManager.abandonAudioFocusRequest(focus)
        _player.value = PlayerState()
    }

    fun rename(recording: Recording, name: String) {
        if (_player.value.file == recording.file) stopPlayback()
        viewModelScope.launch {
            if (!withContext(Dispatchers.IO) { store.rename(recording, name) }) _messages.send(R.string.error_rename)
            refresh()
        }
    }

    fun delete(recording: Recording) {
        if (_player.value.file == recording.file) stopPlayback()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.delete(recording) }
            refresh()
        }
    }

    fun export(file: File, target: Uri) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val out = app.contentResolver.openOutputStream(target) ?: throw IOException()
                    out.use { o -> file.inputStream().use { it.copyTo(o) } }
                    true
                } catch (_: IOException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
            _messages.send(if (ok) R.string.exported else R.string.error_export)
        }
    }

    override fun onCleared() = stopPlayback()
}
