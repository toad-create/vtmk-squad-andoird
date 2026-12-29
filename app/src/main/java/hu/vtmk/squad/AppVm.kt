package hu.vtmk.squad

import android.app.Application
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.UnknownHostException

enum class Screen { Login, Main }

class AppVm(private val app: Application) : AndroidViewModel(app) {
    val store = Store(app)
    val canSwitchCamera = app.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA) &&
        app.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT)

    var screen by mutableStateOf(Screen.Login)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var online by mutableStateOf(true)

    var serverName by mutableStateOf("")
    var me by mutableStateOf<Me?>(null)
    var rooms by mutableStateOf<List<Room>>(emptyList())
    var members by mutableStateOf<List<Member>>(emptyList())

    var chatRoom by mutableStateOf<Long?>(null)
    val messages = mutableStateMapOf<Long, List<Msg>>()
    val unread = mutableStateMapOf<Long, Int>()

    var voiceRoom by mutableStateOf<Long?>(null)
    var micMuted by mutableStateOf(false)
    var speaker by mutableStateOf(true)
    var speaking by mutableStateOf<Set<Long>>(emptySet())
    var passwordFor by mutableStateOf<Room?>(null)

    var tiles by mutableStateOf<List<VideoTile>>(emptyList())
    var cameraOn by mutableStateOf(false)
        private set
    var cameraChanging by mutableStateOf(false)
        private set
    var screenOn by mutableStateOf(false)
        private set
    var screenChanging by mutableStateOf(false)
        private set
    var showSettings by mutableStateOf(false)
    var autoJoin by mutableStateOf(store.autoJoin)
    var noise by mutableStateOf(store.noise)
    var echo by mutableStateOf(store.echo)
    var agc by mutableStateOf(store.agc)
    private var autoDone = false

    private var ws: WebSocket? = null
    private var generation = 0
    private var speakJob: Job? = null
    private var cameraSwitchJob: Job? = null

    init {
        Api.token = store.restoreSession(Api.base)
        if (Api.token.isNotEmpty()) restoreSession()
    }

    // ------------------------------------------------------------------ belépés

    private fun restoreSession() {
        busy = true
        viewModelScope.launch {
            try {
                verifySession()
                screen = Screen.Main
                connectWs()
            } catch (e: ApiException) {
                if (e.status == 401 || e.status == 403) logout()
                error = sessionError(e)
            } catch (_: UnknownHostException) {
                error = app.getString(R.string.dns_error)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.localizedMessage ?: e.toString()
            } finally {
                busy = false
            }
        }
    }

    private suspend fun verifySession() {
        Api.call("GET", "/api/state", deviceId = SquadDevice.identifier(app))
    }

    private fun sessionError(e: ApiException): String? = when (e.code) {
        "device_banned" -> app.getString(R.string.device_banned)
        "device_unavailable" -> app.getString(R.string.device_unavailable)
        "device_required", "unauthorized" -> app.getString(R.string.device_sign_in_again)
        else -> if (e.status == 402) app.getString(R.string.license_locked) else e.message
    }

    fun signIn(login: String, password: String) =
        authenticate("/api/login", JSONObject().put("login", login.trim()).put("password", password), login)

    fun signUp(name: String, email: String, password: String) =
        authenticate("/api/register", JSONObject().put("name", name.trim()).put("email", email.trim()).put("password", password), email)

    private fun authenticate(path: String, body: JSONObject, login: String) {
        if (busy) return
        busy = true; error = null
        viewModelScope.launch {
            try {
                Api.token = ""
                val res = Api.call("POST", path, body, auth = false, deviceId = SquadDevice.identifier(app))
                Api.token = res.getString("token")
                store.saveSession(Api.base, Api.token, login)
                screen = Screen.Main
                connectWs()
            } catch (e: ApiException) {
                error = sessionError(e)
            } catch (_: UnknownHostException) {
                error = app.getString(R.string.dns_error)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            } finally { busy = false }
        }
    }

    fun logout() {
        leaveVoice()
        generation++
        ws?.close(1000, null); ws = null
        store.token = ""; Api.token = ""
        rooms = emptyList(); members = emptyList(); me = null; chatRoom = null
        messages.clear(); unread.clear()
        screen = Screen.Login
    }

    // ------------------------------------------------------------------ élő kapcsolat

    private fun connectWs() {
        val gen = ++generation
        ws?.close(1000, null)
        val url = Api.base.replaceFirst("http", "ws") + "/ws?token=" + Api.token
        ws = Api.http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                viewModelScope.launch(Dispatchers.Main) { if (gen == generation) handle(text) }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { lost(gen, response?.code) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { lost(gen, null) }
        })
    }

    private fun lost(gen: Int, code: Int?) {
        viewModelScope.launch(Dispatchers.Main) {
            if (gen != generation) return@launch
            online = false
            if (code == 401 || code == 403) {
                try {
                    verifySession()
                } catch (e: ApiException) {
                    if (gen == generation && (e.status == 401 || e.status == 403)) {
                        logout()
                        error = sessionError(e)
                        return@launch
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: java.io.IOException) { }
            }
            delay(3000)
            if (gen == generation && screen == Screen.Main) connectWs()
        }
    }

    private fun applyState(s: JSONObject) {
        serverName = s.optJSONObject("server")?.optString("name").orEmpty()
        s.optJSONObject("me")?.let { me = it.toMe() }
        s.optJSONArray("rooms")?.let { rooms = it.objects().map { o -> o.toRoom() } }
        s.optJSONArray("members")?.let { members = it.objects().map { o -> o.toMember() } }
    }

    private fun handle(text: String) {
        val ev = try { JSONObject(text) } catch (e: Exception) { return }
        when (ev.optString("type")) {
            "hello" -> {
                online = true
                applyState(ev.getJSONObject("state"))
                chatRoom?.let { loadMessages(it) }
                sendState()
                val vr = voiceRoom
                if (vr != null && !Voice.connected) rooms.firstOrNull { it.id == vr }?.let { joinVoice(it, null, silent = true) }
                else tryAutoJoin()
            }
            "presence" -> {
                val m = ev.getJSONObject("member").toMember()
                members = if (members.any { it.id == m.id }) members.map { if (it.id == m.id) m else it } else members + m
            }
            "member_removed" -> { val id = ev.getLong("id"); members = members.filter { it.id != id } }
            "room" -> {
                val r = ev.getJSONObject("room").toRoom()
                rooms = if (rooms.any { it.id == r.id }) rooms.map { if (it.id == r.id) r else it } else rooms + r
            }
            "room_deleted" -> { val id = ev.getLong("id"); rooms = rooms.filter { it.id != id }; if (chatRoom == id) chatRoom = null }
            "server" -> serverName = ev.optJSONObject("server")?.optString("name").orEmpty().ifEmpty { serverName }
            "message" -> {
                val m = ev.getJSONObject("message").toMsg()
                val room = m.roomId ?: return
                val list = messages[room]
                if (list != null && list.none { it.id == m.id }) messages[room] = list + m
                if (chatRoom != room && m.userId != me?.id) unread[room] = (unread[room] ?: 0) + 1
            }
            "message_deleted" -> {
                val id = ev.getLong("id")
                val room = if (ev.isNull("room_id")) return else ev.getLong("room_id")
                messages[room]?.let { l -> messages[room] = l.filter { it.id != id } }
            }
            "kicked", "server_muted" -> if (ev.optString("type") == "kicked") leaveVoice()
            "moved" -> rooms.firstOrNull { it.id == ev.optLong("room_id") }?.let { joinVoice(it, null) }
            "device_banned", "device_required" -> {
                logout()
                error = app.getString(if (ev.optString("type") == "device_banned") R.string.device_banned else R.string.device_sign_in_again)
            }
            "banned" -> logout()
        }
    }

    private fun sendState() {
        ws?.send(JSONObject().put("type", "state").put("mic_muted", micMuted).put("sound_muted", false).toString())
    }

    // ------------------------------------------------------------------ chat

    fun openRoom(id: Long) {
        chatRoom = id
        unread.remove(id)
        loadMessages(id)
    }

    fun closeRoom() { chatRoom = null }

    private fun loadMessages(room: Long) {
        viewModelScope.launch {
            try {
                val res = Api.call("GET", "/api/rooms/$room/messages?limit=80")
                messages[room] = res.getJSONArray("messages").objects().map { it.toMsg() }
            } catch (e: ApiException) {
                error = e.message
            } catch (_: Exception) { }
        }
    }

    fun send(text: String) {
        val room = chatRoom ?: return
        val t = text.trim()
        if (t.isEmpty()) return
        viewModelScope.launch {
            try { Api.call("POST", "/api/rooms/$room/messages", JSONObject().put("text", t)) }
            catch (e: ApiException) { error = e.message } catch (_: Exception) { }
        }
    }

    // ------------------------------------------------------------------ hang

    /** Beléptet az utoljára használt (vagy az első szabad) hangcsatornába, ha a beállítás ezt kéri. */
    fun tryAutoJoin() {
        if (autoDone || !autoJoin || voiceRoom != null || rooms.isEmpty()) return
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val pos = me?.position ?: 0
        val canAll = me?.perms?.contains("manage_rooms") == true
        val ok = { r: Room -> !r.hasPassword && (canAll || r.minPosition <= pos) }
        val room = rooms.firstOrNull { it.id == store.lastVoice && ok(it) } ?: treeOrder(rooms).map { it.first }.firstOrNull(ok) ?: return
        autoDone = true
        joinVoice(room, null, silent = true)
    }

    fun joinVoice(room: Room, password: String?, silent: Boolean = false) {
        viewModelScope.launch {
            try {
                val body = JSONObject()
                if (!password.isNullOrEmpty()) body.put("password", password)
                val res = Api.call("POST", "/api/rooms/${room.id}/join", body)
                cameraSwitchJob?.cancel()
                Voice.connect(app, res.getString("url"), res.getString("token"), micMuted, speaker, noise, echo, agc)
                tiles = emptyList()
                cameraOn = false
                screenOn = false
                voiceRoom = room.id
                store.lastVoice = room.id
                passwordFor = null
                ContextCompat.startForegroundService(app, Intent(app, VoiceService::class.java).putExtra("room", room.name))
                startSpeakingPoll()
                sendState()
            } catch (e: ApiException) {
                if (silent) Unit else if (e.code == "room_locked") passwordFor = room else error = e.message
            } catch (e: Exception) {
                if (!silent) error = e.message ?: e.toString()
            }
        }
    }

    fun leaveVoice() {
        if (voiceRoom == null && !Voice.connected) return
        voiceRoom = null
        speaking = emptySet()
        tiles = emptyList(); cameraOn = false; screenOn = false
        speakJob?.cancel()
        cameraSwitchJob?.cancel()
        Voice.disconnect()
        app.stopService(Intent(app, VoiceService::class.java))
        viewModelScope.launch { try { Api.call("POST", "/api/voice/leave") } catch (_: Exception) { } }
    }

    fun toggleMic() {
        micMuted = !micMuted
        Voice.setMic(!micMuted)
        sendState()
    }

    fun toggleSpeaker() {
        speaker = !speaker
        Voice.setSpeaker(speaker)
    }

    fun toggleCamera() {
        val room = Voice.currentRoom ?: return
        if (cameraChanging) return
        val enable = !cameraOn
        cameraChanging = true
        viewModelScope.launch {
            try {
                val active = Voice.setCamera(enable)
                if (Voice.currentRoom !== room) return@launch
                cameraOn = active
                refreshVideoTiles()
                if (enable && !active) error = app.getString(R.string.media_start_failed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (Voice.currentRoom === room) error = e.message ?: e.toString()
            } finally {
                cameraChanging = false
            }
        }
    }

    fun switchCamera() {
        val room = Voice.currentRoom ?: return
        if (!cameraOn || cameraChanging || !canSwitchCamera) return
        cameraChanging = true
        cameraSwitchJob = viewModelScope.launch {
            try {
                val switched = Voice.switchCamera()
                if (Voice.currentRoom === room && !switched) {
                    error = app.getString(R.string.camera_switch_failed)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (Voice.currentRoom === room) error = e.message ?: e.toString()
            } finally {
                cameraChanging = false
            }
        }
    }

    /** A MediaProjection csak az előtér-szolgáltatás elindítása után kezdhető meg. */
    fun startScreen(data: Intent, displayWidth: Int, displayHeight: Int) {
        val room = Voice.currentRoom ?: return
        if (screenChanging || screenOn) return
        screenChanging = true
        viewModelScope.launch {
            try {
                updateProjectionService(active = true)
                delay(500)
                if (Voice.currentRoom !== room) return@launch
                val active = Voice.startScreen(data, screenShareCapture(displayWidth, displayHeight))
                if (Voice.currentRoom !== room) return@launch
                screenOn = active
                refreshVideoTiles()
                if (!active) error = app.getString(R.string.media_start_failed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (Voice.currentRoom === room) error = e.message ?: e.toString()
            } finally {
                screenChanging = false
                if (Voice.currentRoom === room && !screenOn) updateProjectionService(active = false)
            }
        }
    }

    fun resizeScreen(displayWidth: Int, displayHeight: Int) {
        if (!screenOn || screenChanging) return
        try {
            Voice.resizeScreen(screenShareCapture(displayWidth, displayHeight))
        } catch (_: IllegalStateException) {
            // A MediaProjection közben leállhatott; a következő állapotfrissítés eltávolítja.
        }
    }

    fun stopScreen() {
        if (screenChanging) return
        try {
            Voice.stopScreen()
            screenOn = false
            refreshVideoTiles()
            updateProjectionService(active = false)
        } catch (e: Exception) {
            error = e.message ?: e.toString()
        }
    }

    private fun updateProjectionService(active: Boolean) {
        val roomId = voiceRoom ?: return
        val name = rooms.firstOrNull { it.id == roomId }?.name.orEmpty()
        val intent = Intent(app, VoiceService::class.java).putExtra("room", name).putExtra("projection", active)
        ContextCompat.startForegroundService(app, intent)
    }

    private fun refreshVideoTiles() {
        val visible = Voice.videoTiles()
        if (visible != tiles) tiles = visible
    }

    fun saveSettings(auto: Boolean, ns: Boolean, ec: Boolean, ag: Boolean) {
        autoJoin = auto; noise = ns; echo = ec; agc = ag
        store.autoJoin = auto; store.noise = ns; store.echo = ec; store.agc = ag
        showSettings = false
    }

    private fun startSpeakingPoll() {
        speakJob?.cancel()
        speakJob = viewModelScope.launch {
            while (isActive) {
                speaking = Voice.speakingUsers(me?.id)
                if (screenOn && !screenChanging && !Voice.refreshScreenShare()) {
                    screenOn = false
                    updateProjectionService(active = false)
                }
                refreshVideoTiles()
                delay(400)
            }
        }
    }

    override fun onCleared() { ws?.close(1000, null); Voice.disconnect() }
}
