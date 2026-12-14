package app.video1.tv

import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi

@UnstableApi
class PlayerUiState {
    var osdVisible by mutableStateOf(true)
    var osdUntil by mutableLongStateOf(0)
    var pictureOpen by mutableStateOf(false)
    var tracksOpen by mutableStateOf(false)
    var trackFocus by mutableIntStateOf(0)
    var pictureFocus by mutableIntStateOf(0)
    fun showOsd() { osdVisible = true; osdUntil = System.currentTimeMillis() + 3000 }
}

@UnstableApi
@Composable
fun PlayerScreen(st: AppState, ui: PlayerUiState) {
    val player = st.controller.player
    var pos by remember { mutableLongStateOf(0) }
    var dur by remember { mutableLongStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    var cue by remember { mutableStateOf("") }
    var shutter by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        ui.showOsd()
        var saveTick = 0
        while (true) {
            pos = player.currentPosition; dur = player.duration
            playing = player.isPlaying
            cue = st.controller.cueText
            shutter = !st.controller.firstFrameRendered || st.controller.hasError
            DiagState.format = st.controller.formatText()
            if (ui.osdVisible && !ui.pictureOpen && !ui.tracksOpen &&
                System.currentTimeMillis() > ui.osdUntil) ui.osdVisible = false
            saveTick++
            if (saveTick % 10 == 0) st.savePosition()
            kotlinx.coroutines.delay(500)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx -> SurfaceView(ctx).also {
                it.setBackgroundColor(android.graphics.Color.BLACK)
                player.setVideoSurfaceView(it)
            } },
            modifier = Modifier.fillMaxSize()
        )
        // Black shutter until first frame / on error: the effects GL
        // surface shows uninitialised magenta before that.
        if (shutter) Box(Modifier.fillMaxSize().background(Color.Black))
        if (cue.isNotEmpty()) {
            val subColor = if (st.settings.subtitleStyle == "CLEAN WHITE") Color.White else st.osd
            val subSize = when (st.settings.subtitleSize) { "SMALL" -> 26f; "LARGE" -> 44f; else -> 34f }
            Box(Modifier.fillMaxSize().padding(bottom = 90.dp), contentAlignment = Alignment.BottomCenter) {
                Box(Modifier.background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 14.dp, vertical = 4.dp)) {
                    OsdText(cue, subColor, subSize)
                }
            }
        }
        if (ui.osdVisible || ui.pictureOpen || ui.tracksOpen) {
            Column(
                Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                    .background(Color.Black.copy(alpha = 0.78f)).padding(horizontal = 36.dp, vertical = 14.dp)
            ) {
                val frac = if (dur > 0) pos.toDouble() / dur else 0.0
                Row(Modifier.fillMaxWidth()) {
                    OsdText(if (playing) "PLAY" else "PAUSE", st.osd, 30f * st.fontScale)
                    Spacer(Modifier.width(18.dp))
                    OsdText(Titles.bracket(frac, 24), st.osd, 30f * st.fontScale)
                    Spacer(Modifier.width(18.dp))
                    // VFD-style counter in OSD colour, SP indicator.
                    OsdText(Titles.time(pos) + " / " + Titles.time(dur) + "  SP", st.osd, 32f * st.fontScale)
                }
                OsdText(
                    st.settings.pictureMode + " / " + st.settings.whitePoint +
                        "   UP: PICTURE   L/R: SEEK   OK: PLAY/PAUSE",
                    st.dim, 22f * st.fontScale
                )
                if (st.message.isNotEmpty()) OsdText(st.message, st.osd, 22f * st.fontScale)
            }
        }
        if (ui.pictureOpen) {
            val rows = pictureRows(st)
            Box(
                Modifier.fillMaxSize().padding(start = 620.dp).background(Color.Black.copy(alpha = 0.88f))
                    .padding(28.dp)
            ) {
                Column {
                    OsdText("PICTURE", st.osd, 44f * st.fontScale)
                    OsdText("CRT CHAIN IN BUILD 2", st.dim, 20f * st.fontScale)
                    Spacer(Modifier.height(14.dp))
                    rows.forEachIndexed { i, row ->
                        val sel = i == ui.pictureFocus
                        Row(
                            Modifier.fillMaxWidth().background(if (sel) st.osd else Color.Transparent)
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            OsdText(row.label, if (sel) Color.Black else st.osd, 28f * st.fontScale, Modifier.weight(1f))
                            OsdText("< " + row.value + " >", if (sel) Color.Black else st.dim, 24f * st.fontScale)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    OsdText("L/R ADJUST  BACK CLOSE", st.dim, 20f * st.fontScale)
                }
            }
        }
        if (ui.tracksOpen) {
            val choices = st.controller.trackChoices()
            Box(
                Modifier.fillMaxSize().padding(start = 520.dp).background(Color.Black.copy(alpha = 0.9f))
                    .padding(28.dp)
            ) {
                Column {
                    OsdText("TRACKS", st.osd, 44f * st.fontScale)
                    Spacer(Modifier.height(12.dp))
                    choices.take(14).forEachIndexed { i, c ->
                        val sel = i == ui.trackFocus
                        Box(
                            Modifier.fillMaxWidth().background(if (sel) st.osd else Color.Transparent)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) { OsdText(c.label, if (sel) Color.Black else st.osd, 26f * st.fontScale) }
                    }
                    if (choices.isEmpty()) OsdText("NO TRACKS", st.dim, 24f * st.fontScale)
                    Spacer(Modifier.height(10.dp))
                    OsdText("OK SELECT  BACK CLOSE", st.dim, 20f * st.fontScale)
                }
            }
        }
    }
}
