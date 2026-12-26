package app.voicerekorder

import android.os.Build
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val RecordRed = Color(0xFFC62828)

@Composable
fun VoicerekorderTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecorderScreen(
    recorder: RecorderState,
    recordings: List<Recording>,
    player: PlayerState,
    snackbar: SnackbarHostState,
    onRecord: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onTogglePlay: (Recording) -> Unit,
    onSeek: (Int) -> Unit,
    onRename: (Recording, String) -> Unit,
    onDelete: (Recording) -> Unit,
    onShare: (Recording) -> Unit,
    onExport: (Recording) -> Unit,
) {
    var renaming by remember { mutableStateOf<Recording?>(null) }
    var deleting by remember { mutableStateOf<Recording?>(null) }
    val idle = recorder.phase == Phase.IDLE

    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name)) }) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = { RecorderPanel(recorder, onRecord, onPause, onResume, onStop) },
    ) { padding ->
        if (recordings.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.empty),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                items(recordings, key = { it.file.name }) { recording ->
                    RecordingRow(
                        recording = recording,
                        player = player.takeIf { it.file == recording.file },
                        // Während der Aufnahme würde die Wiedergabe mit aufgenommen.
                        playEnabled = idle,
                        onTogglePlay = { onTogglePlay(recording) },
                        onSeek = onSeek,
                        onRename = { renaming = recording },
                        onDelete = { deleting = recording },
                        onShare = { onShare(recording) },
                        onExport = { onExport(recording) },
                    )
                }
            }
        }
    }

    renaming?.let { recording ->
        var name by remember(recording) { mutableStateOf(recording.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.rename)) },
            text = {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true)
            },
            confirmButton = {
                TextButton(
                    onClick = { onRename(recording, name); renaming = null },
                    enabled = RecordingStore.sanitize(name).isNotEmpty(),
                ) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton({ renaming = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    deleting?.let { recording ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_question, recording.name)) },
            text = { Text(stringResource(R.string.delete_text)) },
            confirmButton = {
                TextButton({ onDelete(recording); deleting = null }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun RecorderPanel(
    state: RecorderState,
    onRecord: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state.phase != Phase.IDLE) {
                Text(formatDuration(state.elapsedMs), style = MaterialTheme.typography.displayMedium)
                Waveform(state.levels, Modifier.fillMaxWidth().height(56.dp).padding(vertical = 8.dp))
            }
            Text(
                stringResource(
                    when (state.phase) {
                        Phase.IDLE -> R.string.ready
                        Phase.RECORDING -> R.string.recording
                        Phase.PAUSED -> R.string.paused
                    }
                ),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.phase == Phase.IDLE) {
                    BigButton(R.drawable.ic_mic, R.string.record, onRecord)
                } else {
                    val paused = state.phase == Phase.PAUSED
                    FilledTonalIconButton(if (paused) onResume else onPause, Modifier.size(56.dp)) {
                        Icon(
                            painterResource(if (paused) R.drawable.ic_mic else R.drawable.ic_pause),
                            stringResource(if (paused) R.string.resume else R.string.pause),
                        )
                    }
                    BigButton(R.drawable.ic_stop, R.string.stop, onStop)
                }
            }
        }
    }
}

@Composable
private fun BigButton(icon: Int, label: Int, onClick: () -> Unit) {
    FilledIconButton(
        onClick,
        Modifier.size(76.dp),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = RecordRed, contentColor = Color.White),
    ) {
        Icon(painterResource(icon), stringResource(label), Modifier.size(36.dp))
    }
}

@Composable
private fun Waveform(levels: List<Float>, modifier: Modifier) {
    Canvas(modifier) {
        val step = size.width / 80
        levels.forEachIndexed { i, level ->
            val x = size.width - (levels.size - i - 0.5f) * step
            val half = (level * size.height / 2).coerceAtLeast(1.dp.toPx())
            drawLine(
                RecordRed,
                Offset(x, center.y - half),
                Offset(x, center.y + half),
                strokeWidth = step * 0.55f,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun RecordingRow(
    recording: Recording,
    player: PlayerState?,
    playEnabled: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Int) -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    onExport: () -> Unit,
) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val playing = player?.playing == true
            FilledTonalIconButton(onTogglePlay, enabled = playEnabled) {
                Icon(
                    painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                    stringResource(if (playing) R.string.pause else R.string.play),
                )
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    recording.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val date = DateUtils.formatDateTime(
                    context, recording.createdAt,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL,
                )
                Text(
                    "${formatDuration(recording.durationMs)} · $date · " +
                        Formatter.formatShortFileSize(context, recording.sizeBytes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton({ menu = true }) {
                    Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more))
                }
                DropdownMenu(menu, { menu = false }) {
                    listOf(
                        R.string.share to onShare,
                        R.string.export to onExport,
                        R.string.rename to onRename,
                        R.string.delete to onDelete,
                    ).forEach { (label, action) ->
                        DropdownMenuItem({ Text(stringResource(label)) }, { menu = false; action() })
                    }
                }
            }
        }
        if (player != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatDuration(player.positionMs.toLong()), style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = player.positionMs.toFloat(),
                    onValueChange = { onSeek(it.toInt()) },
                    valueRange = 0f..player.durationMs.coerceAtLeast(1).toFloat(),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                Text(formatDuration(player.durationMs.toLong()), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
