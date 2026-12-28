package hu.vtmk.squad

import android.app.Application
import android.content.Intent
import com.twilio.audioswitch.AudioDevice
import io.livekit.android.AudioOptions
import io.livekit.android.LiveKit
import io.livekit.android.LiveKitOverrides
import io.livekit.android.RoomOptions
import io.livekit.android.audio.AudioSwitchHandler
import io.livekit.android.room.track.CameraPosition
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.Room as LkRoom
import io.livekit.android.room.track.LocalAudioTrackOptions
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Egy látható videó: valakinek a kamerája vagy a képernyője. */
data class VideoTile(val key: String, val name: String, val screen: Boolean, val track: VideoTrack)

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

    /** Kamera be/ki. A hibát (pl. nincs engedély) a hívó kapja meg. */
    suspend fun setCamera(on: Boolean) {
        val r = room ?: return
        r.localParticipant.setCameraEnabled(on)
    }

    /** Váltás az előlapi és a hátsó kamera között, a megosztás leállítása nélkül. */
    fun switchCamera() {
        val track = room?.localParticipant?.getTrackPublication(Track.Source.CAMERA)?.track as? LocalVideoTrack ?: return
        val next = if (track.options.position == CameraPosition.BACK) CameraPosition.FRONT else CameraPosition.BACK
        track.switchCamera(position = next)
    }

    /** Teljes képernyő megosztása. A data a MediaProjection engedély eredménye (be kapcsoláshoz). */
    suspend fun setScreen(on: Boolean, data: Intent?) {
        val r = room ?: return
        r.localParticipant.setScreenShareEnabled(on, data)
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
        fun collect(name: String, pubs: List<Pair<io.livekit.android.room.track.TrackPublication, Track?>>) {
            for ((pub, track) in pubs) {
                val v = track as? VideoTrack ?: continue
                val screen = pub.source == Track.Source.SCREEN_SHARE
                out.add(VideoTile("${pub.sid}" + (if (screen) "s" else "c"), name, screen, v))
            }
        }
        collect(r.localParticipant.name?.takeIf { it.isNotEmpty() } ?: "Te", r.localParticipant.videoTrackPublications)
        for (p in r.remoteParticipants.values) {
            collect(p.name?.takeIf { it.isNotEmpty() } ?: (p.identity?.value ?: ""), p.videoTrackPublications)
        }
        return out
    }
}
