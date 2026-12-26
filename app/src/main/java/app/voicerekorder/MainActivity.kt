package app.voicerekorder

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { VoicerekorderTheme { App() } }
    }
}

@Composable
private fun App(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val recorder by RecorderService.state.collectAsStateWithLifecycle()
    val recordings by vm.recordings.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()
    var exportPath by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(vm) {
        vm.messages.collect { snackbar.showSnackbar(context.getString(it)) }
    }

    val permissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        // Nur das Mikrofon ist nötig. Ohne Benachrichtigungen läuft die Aufnahme trotzdem.
        if (context.granted(Manifest.permission.RECORD_AUDIO)) {
            vm.startRecording()
        } else scope.launch {
            val result = snackbar.showSnackbar(
                context.getString(R.string.mic_denied), context.getString(R.string.open_settings)
            )
            if (result == SnackbarResult.ActionPerformed) {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                )
            }
        }
    }

    val exporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/mp4")
    ) { uri ->
        val path = exportPath
        if (uri != null && path != null) vm.export(File(path), uri)
        exportPath = null
    }

    RecorderScreen(
        recorder = recorder,
        recordings = recordings,
        player = player,
        snackbar = snackbar,
        onRecord = {
            if (context.granted(Manifest.permission.RECORD_AUDIO)) vm.startRecording()
            else permissions.launch(
                buildList {
                    add(Manifest.permission.RECORD_AUDIO)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
                }.toTypedArray()
            )
        },
        onPause = { RecorderService.send(context, RecorderService.ACTION_PAUSE) },
        onResume = { RecorderService.send(context, RecorderService.ACTION_RESUME) },
        onStop = { RecorderService.send(context, RecorderService.ACTION_STOP) },
        onTogglePlay = vm::togglePlayback,
        onSeek = vm::seekTo,
        onRename = vm::rename,
        onDelete = vm::delete,
        onShare = { context.share(it) },
        onExport = {
            exportPath = it.file.path
            try {
                exporter.launch(it.file.name)
            } catch (_: ActivityNotFoundException) {
                scope.launch { snackbar.showSnackbar(context.getString(R.string.error_export)) }
            }
        },
    )
}

private fun Context.granted(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

private fun Context.share(recording: Recording) {
    val uri = FileProvider.getUriForFile(this, "$packageName.files", recording.file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("audio/mp4")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(recording.name, uri)
    startActivity(Intent.createChooser(send, null))
}
