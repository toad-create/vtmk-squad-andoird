package hu.vtmk.squad

import android.Manifest
import android.content.pm.PackageManager
import android.app.Activity
import android.media.projection.MediaProjectionManager
import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.WindowManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.Switch
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.track.VideoTrack
import livekit.org.webrtc.RendererCommon
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Bg = Color(0xFF0B0F1C)
private val Card = Color(0xFF131A2D)
private val Line = Color(0xFF222C45)
private val Brand = Color(0xFF99B5FF)
private val Action = Color(0xFF254EAA)
private val Danger = Color(0xFFA42B3A)
private val Accent = Color(0xFFFF9A1F)
private val Foreground = Color(0xFFF2F5FF)
private val Mut = Color(0xFFB7C2DE)
private val Good = Color(0xFF12B76A)

@Composable
fun SquadTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Brand,
            secondary = Accent,
            background = Bg,
            onBackground = Foreground,
            surface = Card,
            onSurface = Foreground,
            onSurfaceVariant = Mut,
        ),
        content = content,
    )
}

@Composable
fun App(vm: AppVm) {
    Surface(modifier = Modifier.fillMaxSize(), color = Bg, contentColor = Foreground) {
        Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            when (vm.screen) {
                Screen.Login -> LoginScreen(vm)
                Screen.Main -> MainScreen(vm)
            }
            vm.error?.let { msg ->
                AlertDialog(
                    onDismissRequest = { vm.error = null },
                    confirmButton = { TextButton(onClick = { vm.error = null }) { Text(stringResource(R.string.ok)) } },
                    text = { Text(msg) },
                )
            }
        }
    }
}

@Composable
fun LoginScreen(vm: AppVm) {
    var login by remember { mutableStateOf(vm.store.login) }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var register by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("VTMK SQUAD", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = Accent)
        Spacer(Modifier.height(20.dp))
        if (register) {
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.username)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(login, { login = it }, label = { Text(stringResource(R.string.email)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        } else {
            OutlinedTextField(login, { login = it }, label = { Text(stringResource(R.string.login_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(password, { password = it }, label = { Text(stringResource(R.string.password)) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = { if (register) vm.signUp(name, login, password) else vm.signIn(login, password) },
            enabled = !vm.busy, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Action, contentColor = Foreground, disabledContentColor = Mut),
        ) { Text(stringResource(if (register) R.string.sign_up else R.string.sign_in)) }
        TextButton(onClick = { register = !register }) { Text(stringResource(if (register) R.string.have_account else R.string.no_account)) }
        if (vm.busy) Text(stringResource(R.string.connecting), color = Mut)
    }
}

@Suppress("DEPRECATION")
private fun displaySize(context: Context): Point {
    val windows = context.getSystemService(WindowManager::class.java)
    if (Build.VERSION.SDK_INT >= 30) {
        val bounds = windows.maximumWindowMetrics.bounds
        return Point(bounds.width(), bounds.height())
    }
    return Point().also { windows.defaultDisplay.getRealSize(it) }
}

@Composable
fun MainScreen(vm: AppVm) {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<Room?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val room = pending
        pending = null
        if (room != null && result[Manifest.permission.RECORD_AUDIO] != false) vm.joinVoice(room, null)
    }
    fun requestJoin(room: Room) {
        val needed = ArrayList<String>()
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        if (needed.isEmpty()) vm.joinVoice(room, null) else { pending = room; permission.launch(needed.toTypedArray()) }
    }

    val startPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.tryAutoJoin() }
    LaunchedEffect(Unit) {
        val needed = ArrayList<String>()
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        if (needed.isNotEmpty()) startPermissions.launch(needed.toTypedArray())
    }
    LaunchedEffect(vm.rooms.size, vm.me) { vm.tryAutoJoin() }

    // A képernyő ébren marad, amíg hangcsatornában vagy.
    val view = LocalView.current
    val inVoice = vm.voiceRoom != null
    DisposableEffect(inVoice) {
        view.keepScreenOn = inVoice
        onDispose { view.keepScreenOn = false }
    }

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) vm.toggleCamera() }
    val screenCapture = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val size = displaySize(ctx)
            vm.startScreen(data, size.x, size.y)
        }
    }
    DisposableEffect(vm.screenOn, ctx) {
        if (!vm.screenOn) {
            onDispose { }
        } else {
            val manager = ctx.getSystemService(DisplayManager::class.java)
            val listener = object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) = Unit
                override fun onDisplayRemoved(displayId: Int) = Unit
                override fun onDisplayChanged(displayId: Int) {
                    if (displayId == Display.DEFAULT_DISPLAY) {
                        val size = displaySize(ctx)
                        vm.resizeScreen(size.x, size.y)
                    }
                }
            }
            manager.registerDisplayListener(listener, null)
            onDispose { manager.unregisterDisplayListener(listener) }
        }
    }

    fun onCamera() {
        if (vm.cameraOn || ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) vm.toggleCamera()
        else cameraPermission.launch(Manifest.permission.CAMERA)
    }
    fun onScreen() {
        if (vm.screenOn) vm.stopScreen()
        else {
            val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            screenCapture.launch(mpm.createScreenCaptureIntent())
        }
    }

    BackHandler(enabled = vm.chatRoom != null) { vm.closeRoom() }
    Column(Modifier.fillMaxSize()) {
        TopBar(vm)
        Box(Modifier.weight(1f)) {
            val chat = vm.chatRoom
            if (chat == null) RoomList(vm, ::requestJoin) else ChatView(vm, chat, ::requestJoin)
        }
        if (vm.tiles.isNotEmpty()) VideoStrip(vm)
        if (vm.voiceRoom != null) VoiceBar(vm, ::onCamera, ::onScreen)
    }
    if (vm.showSettings) SettingsDialog(vm)
    vm.passwordFor?.let { room ->
        var pw by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { vm.passwordFor = null },
            title = { Text(room.name) },
            text = { OutlinedTextField(pw, { pw = it }, label = { Text(stringResource(R.string.room_password)) }, singleLine = true, visualTransformation = PasswordVisualTransformation()) },
            confirmButton = { TextButton(onClick = { vm.joinVoice(room, pw) }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton(onClick = { vm.passwordFor = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun TopBar(vm: AppVm) {
    Row(Modifier.fillMaxWidth().background(Color(0xFF080B16)).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(vm.serverName.ifEmpty { "VTMK SQUAD" }, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            if (!vm.online) Text(stringResource(R.string.reconnecting), color = Accent, fontSize = 12.sp)
            else vm.me?.let { Text(it.name, color = Mut, fontSize = 12.sp) }
        }
        TextButton(onClick = { vm.showSettings = true }) { Text("⚙") }
        TextButton(onClick = { vm.logout() }) { Text(stringResource(R.string.logout)) }
    }
}

@Composable
private fun RoomList(vm: AppVm, join: (Room) -> Unit) {
    val myPos = vm.me?.position ?: 0
    val canAll = vm.me?.perms?.contains("manage_rooms") == true
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Spacer(Modifier.height(4.dp)); Text(stringResource(R.string.rooms), color = Mut, fontSize = 13.sp) }
        items(treeOrder(vm.rooms), key = { it.first.id }) { (room, depth) ->
            val reserved = room.minPosition > myPos && !canAll
            val inRoom = vm.members.filter { it.voiceRoom == room.id }
            val unread = vm.unread[room.id] ?: 0
            Column(
                Modifier.fillMaxWidth().padding(start = (depth * 16).dp)
                    .background(Card, RoundedCornerShape(12.dp)).clickable { vm.openRoom(room.id) }.padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (room.hasPassword || reserved) "🔒 " else "# ", color = Mut)
                    Text(room.name, color = Foreground, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (unread > 0) Text("$unread", color = Foreground, modifier = Modifier.background(Danger, RoundedCornerShape(10.dp)).padding(horizontal = 7.dp, vertical = 1.dp), fontSize = 12.sp)
                    Spacer(Modifier.padding(4.dp))
                    if (!reserved) OutlinedButton(onClick = { join(room) }) {
                        Text(if (vm.voiceRoom == room.id) "🔊" else "🎧", fontSize = 16.sp)
                    }
                }
                if (reserved) Text(stringResource(R.string.restricted), color = Mut, fontSize = 12.sp)
                else if (room.topic.isNotEmpty()) Text(room.topic, color = Mut, fontSize = 12.sp)
                for (m in inRoom) {
                    val talking = m.id in vm.speaking
                    Text(
                        (if (talking) "🔊 " else "• ") + m.name + (if (m.micMuted || m.serverMuted) "  🔇" else ""),
                        color = if (talking) Good else Foreground, fontSize = 14.sp,
                        modifier = Modifier.padding(start = 12.dp, top = 2.dp),
                    )
                }
            }
        }
        item {
            Spacer(Modifier.height(8.dp))
            val on = vm.members.filter { it.online }
            Text("${stringResource(R.string.members_online)} — ${on.size}", color = Mut, fontSize = 13.sp)
        }
        items(vm.members.filter { it.online }, key = { "m" + it.id }) { m ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.padding(end = 8.dp).background(Good, RoundedCornerShape(5.dp)).padding(4.dp))
                Text(m.name)
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun ChatView(vm: AppVm, roomId: Long, join: (Room) -> Unit) {
    val room = vm.rooms.firstOrNull { it.id == roomId }
    val list = vm.messages[roomId].orEmpty()
    val state = rememberLazyListState()
    var text by remember { mutableStateOf("") }
    LaunchedEffect(list.size) { if (list.isNotEmpty()) state.scrollToItem(list.size - 1) }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.closeRoom() }) { Text("‹ " + stringResource(R.string.back)) }
            Text("# " + (room?.name ?: ""), color = Foreground, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (room != null) OutlinedButton(onClick = { join(room) }) { Text("🎧 " + stringResource(R.string.join_voice), fontSize = 12.sp) }
        }
        if (list.isEmpty()) Text(stringResource(R.string.no_messages), color = Mut, modifier = Modifier.padding(16.dp).weight(1f))
        else LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp), state = state) {
            items(list, key = { it.id }) { m -> MessageRow(m) }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(stringResource(R.string.message_hint), color = Mut) },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Foreground),
                modifier = Modifier.weight(1f),
                maxLines = 4,
            )
            Spacer(Modifier.padding(4.dp))
            Button(onClick = { vm.send(text); text = "" }, colors = ButtonDefaults.buttonColors(containerColor = Action, contentColor = Foreground)) { Text(stringResource(R.string.send)) }
        }
    }
}

private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

@Composable
private fun MessageRow(m: Msg) {
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Row {
            Text(m.userName, fontWeight = FontWeight.Bold, color = Accent, fontSize = 14.sp)
            Text("  " + timeFmt.format(Date(m.createdAt * 1000)), color = Mut, fontSize = 12.sp)
        }
        if (m.text.isNotEmpty()) Text(m.text, color = Foreground)
        if (m.fileId != null) {
            if (m.fileMime?.startsWith("image/") == true) {
                AsyncImage(model = Api.fileUrl(m.fileId), contentDescription = m.fileName, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().height(220.dp).padding(top = 4.dp))
            } else Text("📎 " + (m.fileName ?: ""), color = Brand)
        }
    }
}

@Composable
private fun VoiceBar(vm: AppVm, onCamera: () -> Unit, onScreen: () -> Unit) {
    val name = vm.rooms.firstOrNull { it.id == vm.voiceRoom }?.name ?: ""
    val pad = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
    Column(Modifier.fillMaxWidth().background(Color(0xFF16213B)).padding(8.dp)) {
        Text(stringResource(R.string.in_voice, name), fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(bottom = 6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { vm.toggleMic() }, contentPadding = pad, modifier = Modifier.weight(1f)) { Text(if (vm.micMuted) "🔇" else "🎤") }
            OutlinedButton(onClick = onCamera, enabled = !vm.cameraChanging, contentPadding = pad, modifier = Modifier.weight(1f),
                colors = if (vm.cameraOn) ButtonDefaults.outlinedButtonColors(containerColor = Action, contentColor = Foreground) else ButtonDefaults.outlinedButtonColors()) { Text("📷") }
            OutlinedButton(onClick = onScreen, enabled = !vm.screenChanging, contentPadding = pad, modifier = Modifier.weight(1f),
                colors = if (vm.screenOn) ButtonDefaults.outlinedButtonColors(containerColor = Action, contentColor = Foreground) else ButtonDefaults.outlinedButtonColors()) { Text("🖥") }
            OutlinedButton(onClick = { vm.toggleSpeaker() }, contentPadding = pad, modifier = Modifier.weight(1f)) { Text(if (vm.speaker) "🔊" else "📞") }
            Button(onClick = { vm.leaveVoice() }, contentPadding = pad, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Foreground)) { Text("✕") }
        }
        if (vm.cameraOn && vm.canSwitchCamera) {
            OutlinedButton(
                onClick = vm::switchCamera,
                enabled = !vm.cameraChanging,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            ) {
                Text(stringResource(R.string.camera_switch))
            }
        }
    }
}

/** A szobában látható kamerák és képernyők, egymás mellett görgethetően. */
@Composable
private fun VideoStrip(vm: AppVm) {
    LazyRow(Modifier.fillMaxWidth().height(170.dp).background(Color(0xFF080B16)).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(vm.tiles, key = { it.key }) { t ->
            Box(Modifier.width(if (t.screen) 280.dp else 160.dp).fillMaxSize().background(Color.Black, RoundedCornerShape(8.dp))) {
                key(t.track) { VideoView(t.track, Modifier.fillMaxSize(), fitScreen = t.screen) }
                Text((if (t.screen) "🖥 " else "📷 ") + t.name, fontSize = 11.sp, color = Color.White,
                    modifier = Modifier.align(Alignment.BottomStart).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
    }
}

@Composable
private fun VideoView(track: VideoTrack, modifier: Modifier, fitScreen: Boolean) {
    AndroidView(
        modifier = modifier,
        factory = { c ->
            TextureViewRenderer(c).also { r ->
                Voice.currentRoom?.initVideoRenderer(r)
                if (fitScreen) r.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                track.addRenderer(r)
            }
        },
        onRelease = { r -> try { track.removeRenderer(r) } catch (_: Exception) { }; try { r.release() } catch (_: Exception) { } },
    )
}

@Composable
private fun SettingsDialog(vm: AppVm) {
    var auto by remember { mutableStateOf(vm.autoJoin) }
    var ns by remember { mutableStateOf(vm.noise) }
    var ec by remember { mutableStateOf(vm.echo) }
    var ag by remember { mutableStateOf(vm.agc) }
    @Composable fun row(label: String, v: Boolean, set: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f))
            Switch(checked = v, onCheckedChange = set)
        }
    }
    AlertDialog(
        onDismissRequest = { vm.showSettings = false },
        title = { Text("Beállítások") },
        text = {
            Column {
                row("Automatikus belépés az első csatornába", auto) { auto = it }
                row("Zajszűrés (pl. kézzörgés)", ns) { ns = it }
                row("Visszhangszűrés", ec) { ec = it }
                row("Automatikus hangerő", ag) { ag = it }
                Text("A hangbeállítások a következő csatlakozásnál lépnek életbe.", color = Mut, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = { vm.saveSettings(auto, ns, ec, ag) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = { vm.showSettings = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
