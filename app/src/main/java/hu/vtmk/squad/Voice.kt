package hu.vtmk.squad

import android.app.Application
import android.content.Intent
import com.twilio.audioswitch.AudioDevice
import io.livekit.android.AudioOptions
import io.livekit.android.LiveKit
import io.livekit.android.LiveKitOverrides
import io.livekit.android.RoomOptions
import io.livekit.android.audio.AudioSwitchHandler
import io.livekit.android.room.Room as LkRoom
import io.livekit.android.room.participant.VideoTrackPublishOptions
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.LocalAudioTrackOptions
import io.livekit.android.room.track.LocalScreencastVideoTrack
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.LocalVideoTrackOptions
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.TrackPublication
import io.livekit.android.room.track.VideoCaptureParameter
import io.livekit.android.room.track.VideoEncoding
import io.livekit.android.room.track.VideoTrack
import io.livekit.android.util.flow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import livekit.org.webrtc.RtpParameters

/** Egy látható videó: valakinek a kamerája vagy a képernyője. */
data class VideoTile(val key: String, val name: String, val screen: Boolean, val track: VideoTrack)

/** Natív képarány és felbontás 1920 képpontos hosszú oldalig. */
internal fun screenShareCapture(width: Int, height: Int): VideoCaptureParameter {
    require(width > 0 && height > 0)
    val scale = minOf(1.0, 1920.0 / maxOf(width, height))
    val captureWidth = ((width * scale).toInt() / 2 * 2).coerceAtLeast(2)
    val captureHeight = ((height * scale).toInt() / 2 * 2).coerceAtLeast(2)
    return VideoCaptureParameter(captureWidth, captureHeight, maxFps = 15)
}

/** A LiveKit hangkapcsolat. Egyszerre egy hangszoba lehet nyitva. */
object Voice {
    private var room: LkRoom? = null
    private var audio: AudioSwitchHandler? = null
    private val scope = CoroutineScope(Dispatchers.Default)

    val connected: Boolean get() = room != null
    val currentRoom: LkRoom? get() = room

    suspend fun connect(app: Application, url: String, token: String, muted: Boolean, speaker: Boolean,
                        noise: Boolean, echo: Boolean, agc: Boolean) {
        disconnect()
        val handler = AudioSwitchHandler(app)
        handler.preferredDeviceList = if (speaker) {
            listOf(AudioDevice.BluetoothHeadset::class.java, AudioDevice.WiredHeadset::class.java,
                AudioDevice.Speakerphone::class.java, AudioDevice.Earpiece::class.java)
        } else {
            listOf(AudioDevice.BluetoothHeadset::class.java, AudioDevice.WiredHeadset::class.java,
                AudioDevice.Earpiece::class.java, AudioDevice.Speakerphone::class.java)
        }
        val options = RoomOptions(
            audioTrackCaptureDefaults = LocalAudioTrackOptions(
                noiseSuppression = noise, echoCancellation = echo, autoGainControl = agc,
                highPassFilter = noise, typingNoiseDetection = noise,
            ),
        )
        val r = LiveKit.create(appContext = app, options = options, overrides = LiveKitOverrides(audioOptions = AudioOptions(audioHandler = handler)))
        r.connect(url, token)
        room = r
        audio = handler
        try { r.localParticipant.setMicrophoneEnabled(!muted) } catch (_: Exception) { }
    }

    fun setMic(on: Boolean) {
        val r = room ?: return
        scope.launch { try { r.localParticipant.setMicrophoneEnabled(on) } catch (_: Exception) { } }
    }

    suspend fun setCamera(on: Boolean): Boolean {
        val r = room ?: return false
        if (on) r.localParticipant.setCameraEnabled(true)
        else r.unpublishVideo(Track.Source.CAMERA)
        return room === r && r.localVideo(Track.Source.CAMERA) != null
    }

    suspend fun switchCamera(): Boolean {
        val r = room ?: return false
        val track = r.localVideo(Track.Source.CAMERA) as? LocalVideoTrack ?: return false
        val target = if (track.options.position == CameraPosition.BACK) CameraPosition.FRONT else CameraPosition.BACK

        // The SDK updates the capture options once the replacement camera is producing frames.
        track.switchCamera(position = target)
        val switched = withTimeoutOrNull(6_000) {
            track::options.flow.first { it.position == target }
        }
        return switched != null && room === r && r.localVideo(Track.Source.CAMERA) === track
    }

    suspend fun startScreen(data: Intent, capture: VideoCaptureParameter): Boolean {
        val r = room ?: return false
        val participant = r.localParticipant
        val track = participant.createScreencastTrack(
            mediaProjectionPermissionResultData = data,
            options = LocalVideoTrackOptions(isScreencast = true, captureParams = capture),
        )
        var published = false
        try {
            track.startForegroundService(null, null)
            if (room !== r) return false
            track.startCapture()
            val bitrate = if (maxOf(capture.width, capture.height) <= 1280) 3_000_000 else 4_500_000
            participant.publishVideoTrack(
                track,
                VideoTrackPublishOptions(
                    source = Track.Source.SCREEN_SHARE,
                    videoEncoding = VideoEncoding(bitrate, capture.maxFps),
                    simulcast = false,
                    degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION,
                ),
            )
            published = r.localVideo(Track.Source.SCREEN_SHARE) === track
            return room === r && published
        } finally {
            if (!published) {
                try { track.stop() } finally { track.dispose() }
            }
        }
    }

    fun resizeScreen(capture: VideoCaptureParameter) {
        val track = room?.localVideo(Track.Source.SCREEN_SHARE) as? LocalScreencastVideoTrack ?: return
        if (!track.enabled || track.options.captureParams == capture) return
        track.capturer.changeCaptureFormat(capture.width, capture.height, capture.maxFps)
        track.options = track.options.copy(captureParams = capture)
    }

    fun stopScreen() {
        room?.unpublishVideo(Track.Source.SCREEN_SHARE)
    }

    /** A rendszer értesítéséről leállított képernyőfelvétel közzétételét is megszünteti. */
    fun refreshScreenShare(): Boolean {
        val r = room ?: return false
        val track = r.localVideo(Track.Source.SCREEN_SHARE) ?: return false
        if (track.enabled) return true
        r.unpublishVideo(Track.Source.SCREEN_SHARE, stopCapture = false)
        return false
    }

    private fun LkRoom.localVideo(source: Track.Source): VideoTrack? =
        localParticipant.getTrackPublication(source)?.track as? VideoTrack

    private fun LkRoom.unpublishVideo(source: Track.Source, stopCapture: Boolean = true) {
        val track = localVideo(source) ?: return
        // A távoli kliensek a közzététel megszűnésekor eltávolítják a videócsempét.
        localParticipant.unpublishTrack(track, stopOnUnpublish = stopCapture)
        track.dispose()
    }

    fun setSpeaker(on: Boolean) {
        val h = audio ?: return
        val want = h.availableAudioDevices.firstOrNull { if (on) it is AudioDevice.Speakerphone else it is AudioDevice.Earpiece }
        if (want != null) h.selectDevice(want)
    }

    fun disconnect() {
        val r = room
        room = null
        audio = null
        if (r != null) { try { r.disconnect() } catch (_: Exception) { }; try { r.release() } catch (_: Exception) { } }
    }

    /** Azok a felhasználók (azonosító), akik éppen beszélnek. */
    fun speakingUsers(selfId: Long?): Set<Long> {
        val r = room ?: return emptySet()
        val out = HashSet<Long>()
        for (p in r.remoteParticipants.values) {
            if (p.isSpeaking) p.identity?.value?.removePrefix("u")?.toLongOrNull()?.let { out.add(it) }
        }
        if (selfId != null && r.localParticipant.isSpeaking) out.add(selfId)
        return out
    }

    /** Minden látható kamera- és képernyőkép a szobában (a sajátod is). */
    fun videoTiles(): List<VideoTile> {
        val r = room ?: return emptyList()
        val out = ArrayList<VideoTile>()
        fun collect(name: String, publications: Collection<TrackPublication>) {
            for (publication in publications) {
                if (publication.muted) continue
                val track = publication.track as? VideoTrack ?: continue
                val screen = publication.source == Track.Source.SCREEN_SHARE
                out.add(VideoTile(publication.sid, name, screen, track))
            }
        }
        collect(r.localParticipant.name?.takeIf { it.isNotEmpty() } ?: "Te", r.localParticipant.trackPublications.values)
        for (p in r.remoteParticipants.values) {
            collect(p.name?.takeIf { it.isNotEmpty() } ?: p.identity?.value.orEmpty(), p.trackPublications.values)
        }
        return out
    }
}
