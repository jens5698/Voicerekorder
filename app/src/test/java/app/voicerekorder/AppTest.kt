package app.voicerekorder

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "de-w400dp-h800dp-xhdpi")
class AppTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val store = RecordingStore(ApplicationProvider.getApplicationContext())
    private val time = LocalDateTime.of(2026, 1, 2, 3, 4, 5)

    private fun record(): File? {
        store.tempFile.writeText("audio")
        return store.commit(time)
    }

    @Test
    fun commitKeepsBothRecordingsWithSameTimestamp() {
        assertEquals("Aufnahme 2026-01-02 03.04.05.m4a", record()?.name)
        assertEquals("Aufnahme 2026-01-02 03.04.05 (2).m4a", record()?.name)
        assertEquals(2, store.list().size)
        assertNull(store.commit(time))
    }

    @Test
    fun renameNeverOverwritesAndStaysInFolder() {
        record()
        assertTrue(store.rename(store.list().single(), "../Idee: A/B"))
        assertEquals("Idee  A B", store.list().single().name.removePrefix(". "))
        record()
        val (a, b) = store.list()
        assertFalse(store.rename(a, b.name))
        assertFalse(store.rename(a, " / "))
        assertEquals(2, store.list().size)
    }

    @Test
    fun durationFormat() {
        assertEquals("00:59", formatDuration(59_999))
        assertEquals("1:01:01", formatDuration(3_661_000))
    }

    @Test
    fun screenWhileIdleAndPlaying() {
        val items = listOf("Interview Notizen", "Einkaufsliste", "Idee für das Lied").mapIndexed { i, n ->
            Recording(File("/x/$n.m4a"), 65_000L * (i + 1), 1_767_323_045_000, 1_040_000L * (i + 1))
        }
        var deleted: Recording? = null
        show(RecorderState(), items, PlayerState(items[1].file, true, 42_000, 130_000)) { deleted = it }
        screenshot("idle")
        compose.onAllNodesWithContentDescription("Weitere Aktionen").onFirst().performClick()
        compose.onNodeWithText("Löschen").performClick()
        assertNull(deleted)
        compose.onNodeWithText("Löschen").performClick()
        assertEquals(items[0], deleted)
    }

    @Test
    fun screenWhileRecording() {
        val levels = List(80) { abs(sin(it / 5f)) * abs(sin(it / 1.7f)) }
        show(RecorderState(Phase.RECORDING, 83_000, levels), emptyList(), PlayerState())
        compose.onNodeWithContentDescription("Stoppen und speichern").assertExists()
        screenshot("recording")
    }

    private fun show(state: RecorderState, items: List<Recording>, player: PlayerState, onDelete: (Recording) -> Unit = {}) =
        compose.setContent {
            VoicerekorderTheme {
                RecorderScreen(
                    state, items, player, SnackbarHostState(),
                    {}, {}, {}, {}, {}, {}, { _, _ -> }, onDelete, {}, {},
                )
            }
        }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
