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
import java.io.File

@UnstableApi
class PlayerController(private val context: Context) {
    var onEnded: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null
    var cueText: String = ""
    var current: MediaEntry? = null

    val player: ExoPlayer = run {
        val factory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        ExoPlayer.Builder(context, factory).build().also { p ->
            // Build 1: effects pipeline installed before prepare, passthrough
            // Presentation capped at 1080p. Build 2 swaps in the CRT chain.
            p.setVideoEffects(listOf(Presentation.createForHeight(1080)))
            p.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) onEnded?.invoke()
                }
                override fun onPlayerError(error: PlaybackException) {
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

    fun play(entry: MediaEntry, startPosMs: Long) {
        current = entry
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
