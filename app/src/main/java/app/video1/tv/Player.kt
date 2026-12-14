package app.video1.tv

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

@UnstableApi
class PlayerController(private val context: Context) {
    var onEnded: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null
    var cueText: String = ""
    var current: MediaEntry? = null
    // Black shutter until first frame renders and again on error, so
    // the uninitialised effects surface never shows magenta.
    var shutter by mutableStateOf(true)
    private var appliedMode: String = ""

    val player: ExoPlayer = run {
        val factory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context, enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink = SyncAudioSink(
                super.buildAudioSink(context, enableFloatOutput,
                    enableAudioTrackPlaybackParams)!!)
        }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        ExoPlayer.Builder(context, factory).build().also { p ->
            // Effects pipeline installed before prepare. Default mode
            // is the CRT chain; applyPicture swaps mode effects live.
            p.setVideoEffects(listOf(CrtEffect()))
            appliedMode = "CRT"
            p.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) onEnded?.invoke()
                }
                override fun onRenderedFirstFrame() { shutter = false }
                override fun onPlayerError(error: PlaybackException) {
                    shutter = true
                    val cause = error.cause
                    val entry = current
                    DiagState.lastError = Library.errorText(
                        error.errorCodeName,
                        cause?.javaClass?.simpleName,
                        cause?.message ?: error.message,
                        entry?.rawName ?: "?",
                        entry?.uri?.substringBefore(':'))
                    LogRing.add("Player error full: " + error.stackTraceToString())
                    LogRing.add("Player error: ${DiagState.lastError}")
                    onError?.invoke(DiagState.lastError)
                }
                override fun onCues(cueGroup: CueGroup) {
                    cueText = cueGroup.cues.mapNotNull { it.text?.toString() }.joinToString("\n")
                }
            })
            p.addAnalyticsListener(object : AnalyticsListener {
                override fun onDroppedVideoFrames(
                    eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long
                ) { DiagState.dropped += droppedFrames }
                override fun onVideoDecoderInitialized(
                    eventTime: AnalyticsListener.EventTime, decoderName: String,
                    initializedTimestampMs: Long, initializationDurationMs: Long
                ) { DiagState.decoder = decoderName; LogRing.add("Video decoder: $decoderName") }
                override fun onAudioDecoderInitialized(
                    eventTime: AnalyticsListener.EventTime, decoderName: String,
                    initializedTimestampMs: Long, initializationDurationMs: Long
                ) { LogRing.add("Audio decoder: $decoderName") }
            })
        }
    }

    // Mode effects: CLEAN/AUTHENTIC run the CRT chain (HDR sources
    // tone-mapped into it, SDR render), OFF is a 1080p-capped
    // passthrough, PASSTHROUGH bypasses effects entirely so HDR
    // metadata reaches the TV. Slider values flow through CrtState
    // every frame, so only a mode change reconfigures the player.
    fun applyPicture(s: Settings) {
        AudioSyncState.offsetMs = s.audioSyncMs.coerceIn(-200, 200)
        DiagState.audioSyncMs = AudioSyncState.offsetMs
        CrtState.params = CrtMapping.params(s)
        CrtState.mode = s.pictureMode
        DiagState.shaderMode = when (s.pictureMode) {
            "PASSTHROUGH" -> "PASSTHROUGH - HDR to TV"
            "OFF" -> "OFF - SDR render"
            else -> s.pictureMode + " - SDR render"
        }
        val effectKey = when (s.pictureMode) {
            "PASSTHROUGH" -> "PASSTHROUGH"
            "OFF" -> "OFF"
            else -> "CRT"
        }
        if (effectKey == appliedMode) return
        appliedMode = effectKey
        shutter = true
        when (s.pictureMode) {
            "PASSTHROUGH" -> player.setVideoEffects(emptyList())
            "OFF" -> player.setVideoEffects(listOf(Presentation.createForHeight(1080)))
            else -> player.setVideoEffects(listOf(CrtEffect()))
        }
        LogRing.add("Picture mode: ${s.pictureMode}")
    }

    fun play(entry: MediaEntry, startPosMs: Long) {
        current = entry
        shutter = true
        DiagState.dropped = 0
        val builder = MediaItem.Builder().setUri(Uri.parse(entry.uri))
        // Sidecar .srt beside a local file.
        if (entry.path.isNotEmpty()) {
            val srt = File(entry.path.substringBeforeLast('.') + ".srt")
            if (srt.exists()) {
                builder.setSubtitleConfigurations(
                    listOf(
                        MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(srt))
                            .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                            .setLanguage("und").setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
                    )
                )
                LogRing.add("Sidecar subtitles: ${srt.name}")
            }
        }
        player.setMediaItem(builder.build(), startPosMs.coerceAtLeast(0))
        player.prepare()
        player.play()
        LogRing.add("Playing ${entry.rawName} from ${startPosMs}ms")
    }

    data class TrackChoice(val label: String, val groupIndex: Int, val trackIndex: Int, val type: Int)

    fun trackChoices(): List<TrackChoice> {
        val out = mutableListOf<TrackChoice>()
        val tracks = player.currentTracks
        tracks.groups.forEachIndexed { gi, group ->
            if (group.type != C.TRACK_TYPE_AUDIO && group.type != C.TRACK_TYPE_TEXT) return@forEachIndexed
            for (ti in 0 until group.length) {
                val f = group.getTrackFormat(ti)
                val kind = if (group.type == C.TRACK_TYPE_AUDIO) "AUDIO" else "SUBS"
                val name = listOfNotNull(f.label, f.language, f.codecs).joinToString(" ")
                val sel = if (group.isTrackSelected(ti)) " *" else ""
                out.add(TrackChoice("$kind: $name$sel", gi, ti, group.type))
            }
        }
        out.add(TrackChoice("SUBS: OFF", -1, -1, C.TRACK_TYPE_TEXT))
        return out
    }

    fun selectTrack(choice: TrackChoice) {
        val params = player.trackSelectionParameters.buildUpon()
        if (choice.groupIndex < 0) {
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            params.setTrackTypeDisabled(choice.type, false)
            val group = player.currentTracks.groups[choice.groupIndex]
            params.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, choice.trackIndex))
        }
        player.trackSelectionParameters = params.build()
    }

    fun formatText(): String {
        val f = player.videoFormat ?: return ""
        return "${f.width}x${f.height} ${f.codecs ?: ""} ${f.frameRate}fps"
    }

    fun release() { try { player.release() } catch (e: Exception) { } }
}

// Lip-sync compensation. The CRT effects pipeline plus compositor
// and TV processing delay the picture by roughly 1-3 frames, so
// lips trail the audio. Media3 has no public audio-delay API;
// shifting the sink clock (buffer timestamps and reported position
// by the same offset) moves video frame release relative to the
// unchanged audio output: positive offset releases video earlier,
// i.e. audio is effectively delayed. Default +50 ms (about 3
// frames at 60 Hz through GL + upscale + panel); Robert fine-tunes
// with the AUDIO SYNC row, -200..+200 ms, persisted.
object AudioSyncState {
    @Volatile var offsetMs: Int = 50
    fun shiftUs(positionUs: Long, offsetMs: Int): Long =
        if (positionUs == C.TIME_UNSET) positionUs
        else positionUs + offsetMs * 1000L
}

@UnstableApi
class SyncAudioSink(delegate: AudioSink) : ForwardingAudioSink(delegate) {
    override fun handleBuffer(
        buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int
    ): Boolean = super.handleBuffer(
        buffer,
        AudioSyncState.shiftUs(presentationTimeUs, AudioSyncState.offsetMs),
        encodedAccessUnitCount)
    override fun getCurrentPositionUs(sourceEnded: Boolean): Long =
        AudioSyncState.shiftUs(super.getCurrentPositionUs(sourceEnded),
            AudioSyncState.offsetMs)
}
