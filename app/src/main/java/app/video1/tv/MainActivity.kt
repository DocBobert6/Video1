package app.video1.tv

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.media3.common.util.UnstableApi

class Video1App : Application() {
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            LogRing.writeCrash(this, e)
            prev?.uncaughtException(t, e)
        }
        LogRing.add("Video 1 ${BuildConfig.VERSION_NAME} started")
    }
}

@UnstableApi
class MainActivity : ComponentActivity() {
    private lateinit var st: AppState
    private val playerUi = PlayerUiState()
    private var okDownAt = 0L
    private var lastSeekAt = 0L
    private var seekStreak = 0

    private val addFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) { LogRing.add("Persist tree permission: ${e.message}") }
            st.store.addTree(uri.toString())
            st.message = "FOLDER ADDED - SCANNING"
            LogRing.add("Added folder tree: $uri")
            st.loadLibrary()
            st.folder = uri.toString(); st.query = ""; st.go(Screen.LIBRARY)
        } else {
            st.message = "NO FOLDER PICKED"
        }
    }
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted: Boolean ->
        st.videoPermission = granted
        st.message = if (granted) "VIDEO ACCESS GRANTED - SCANNING"
            else "VIDEO ACCESS DENIED - USE ADD FOLDER, OR ALLOW IN SETTINGS"
        LogRing.add("Video permission granted=$granted")
        if (granted) st.loadLibrary()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        st = AppState(this)
        // Robert's Google TV build has no DocumentsUI: the SAF
        // picker intent has no handler and Android shows its own
        // "no app can do this" toast. ADD FOLDER is therefore an
        // in-app OSD browser; the system picker is offered only
        // when a handler actually resolves.
        st.systemPickerAvailable = try {
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .resolveActivity(packageManager) != null
        } catch (e: Exception) { false }
        LogRing.add("System folder picker available=${st.systemPickerAvailable}")
        st.onAddFolder = {
            st.browseReturn = st.screen
            st.browsePath = null
            st.go(Screen.BROWSE)
        }
        st.onSystemPicker = {
            try { addFolderLauncher.launch(null) }
            catch (e: Exception) {
                st.message = "NO SYSTEM FOLDER PICKER ON THIS DEVICE - BROWSE HERE INSTEAD"
                LogRing.add("OpenDocumentTree failed: ${e.message}")
            }
        }
        st.onAllFilesAccess = {
            if (Library.allFilesAccess()) {
                st.message = "ALL FILES ACCESS ALREADY ON - RESCANNING"
                st.loadLibrary()
            } else {
                val intents = listOf(
                    Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName")),
                    Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                )
                var launched = false
                for (intent in intents) {
                    try {
                        if (intent.resolveActivity(packageManager) != null) {
                            startActivity(intent); launched = true; break
                        }
                    } catch (e: Exception) { LogRing.add("All files intent: ${e.message}") }
                }
                st.message = if (launched) "ALLOW ALL FILES ACCESS, THEN COME BACK"
                    else "NO ALL-FILES SETTINGS PAGE ON THIS DEVICE"
            }
        }
        st.onRequestPermission = { permissionLauncher.launch(Library.videoPermission()) }
        st.loadLibrary()
        if (!st.videoPermission) {
            // Declared in alpha.1 but never requested: MediaStore then
            // returned nothing. Ask once at first launch; ADD FOLDER
            // and GRANT VIDEO ACCESS rows remain if denied.
            st.message = "ALLOW VIDEO ACCESS, OR USE ADD FOLDER"
            permissionLauncher.launch(Library.videoPermission())
        }
        handleViewIntent(intent)
        setContent {
            var idle by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                while (true) {
                    idle = st.screen != Screen.PLAYER &&
                        System.currentTimeMillis() - st.lastKeyAt > 180_000
                    kotlinx.coroutines.delay(5000)
                }
            }
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                when {
                    !st.warmupDone -> WarmupOverlay(st)
                    idle -> IdleScreen(st)
                    else -> when (st.screen) {
                        Screen.HOME -> MenuScreen(st, "VIDEO 1")
                        Screen.LIBRARY -> MenuScreen(st, if (st.folder != null) "FOLDER" else "LIBRARY")
                        Screen.FOLDERS -> MenuScreen(st, "USB DRIVE")
                        Screen.BROWSE -> MenuScreen(st, "ADD FOLDER")
                        Screen.SETTINGS -> MenuScreen(st, "SETTINGS")
                        Screen.CAT -> MenuScreen(st, st.cat)
                        Screen.PICTURE -> MenuScreen(st, "PICTURE")
                        Screen.ASK -> MenuScreen(st, st.pendingEntry?.title ?: "RESUME?")
                        Screen.SEARCH -> KeyboardScreen(st, "SEARCH")
                        Screen.URL -> KeyboardScreen(st, "OPEN URL")
                        Screen.DIAG -> TextPage(st, "DIAGNOSTICS", Diag.text(this@MainActivity))
                        Screen.LOG -> TextPage(st, "LOG", LogRing.text() + "\n--- CRASH ---\n" + LogRing.crashText(this@MainActivity))
                        Screen.PATTERNS -> PatternsScreen(st)
                        Screen.PLAYER -> PlayerScreen(st, playerUi)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleViewIntent(intent)
    }

    private fun handleViewIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (intent.action == Intent.ACTION_VIEW) {
            val name = data.lastPathSegment ?: "VIDEO"
            val e = MediaEntry(data.toString(), name, Titles.clean(name), 0, 0, "")
            LogRing.add("VIEW intent: $data")
            st.openEntry(e, false, Screen.HOME)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::st.isInitialized) {
            val now = Library.hasVideoPermission(this)
            if (now != st.videoPermission) {
                st.videoPermission = now
                if (now) st.loadLibrary()
            }
            if (Library.allFilesAccess()) st.loadLibrary()
        }
    }

    override fun onPause() {
        super.onPause()
        if (::st.isInitialized) st.savePosition()
    }

    override fun onDestroy() {
        if (::st.isInitialized) { st.lan.stop(); st.controller.release() }
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::st.isInitialized) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) {
            st.lastKeyAt = System.currentTimeMillis()
            if (!st.warmupDone) { st.warmupDone = true; return true }
            if (handleKey(event)) return true
        }
        if (event.action == KeyEvent.ACTION_UP && event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            val held = System.currentTimeMillis() - okDownAt
            if (held > 650) { onLongOk(); return true }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun submitKeyboard() {
        when (st.screen) {
            Screen.SEARCH -> { st.folder = null; st.go(Screen.LIBRARY) }
            Screen.URL -> {
                val url = st.query.trim()
                if (url.startsWith("http")) {
                    val e = MediaEntry(url, url.substringAfterLast('/'), Titles.clean(url.substringAfterLast('/')), 0, 0, "")
                    st.openEntry(e, false, Screen.SETTINGS)
                } else st.message = "URL MUST START WITH HTTP"
            }
            else -> { }
        }
    }

    private fun onLongOk() {
        when (st.screen) {
            Screen.PLAYER -> { playerUi.pictureOpen = true; playerUi.showOsd() }
            Screen.SEARCH, Screen.URL -> submitKeyboard()
            else -> { }
        }
    }

    private fun back() {
        when (st.screen) {
            Screen.HOME -> finish()
            Screen.BROWSE -> {
                val path = st.browsePath
                val parent = path?.let { java.io.File(it).parent }
                val roots = Library.storageRoots(this).map { it.absolutePath }
                if (path != null && parent != null && path !in roots) {
                    st.browsePath = parent; st.focus = 0
                } else if (path != null) {
                    st.browsePath = null; st.focus = 0
                } else st.go(st.browseReturn)
            }
            Screen.LIBRARY, Screen.FOLDERS, Screen.PICTURE, Screen.SETTINGS -> st.go(Screen.HOME)
            Screen.CAT, Screen.DIAG, Screen.LOG, Screen.PATTERNS, Screen.SEARCH, Screen.URL -> {
                st.lan.stop(); st.go(Screen.SETTINGS)
            }
            Screen.ASK -> st.go(st.returnScreen)
            Screen.PLAYER -> {
                when {
                    playerUi.pictureOpen -> playerUi.pictureOpen = false
                    playerUi.tracksOpen -> playerUi.tracksOpen = false
                    playerUi.osdVisible -> playerUi.osdVisible = false
                    else -> {
                        st.savePosition()
                        st.controller.player.pause()
                        st.screen = st.returnScreen; st.focus = 0
                    }
                }
            }
        }
    }

    private fun handleKey(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_BACK) { back(); return true }
        if (st.screen == Screen.PLAYER) return playerKey(event)
        if (st.screen == Screen.PATTERNS) {
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) { st.pattern++; return true }
            return false
        }
        if (st.screen == Screen.DIAG || st.screen == Screen.LOG) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> { st.focus += 5; return true }
                KeyEvent.KEYCODE_DPAD_UP -> { st.focus = maxOf(0, st.focus - 5); return true }
            }
            return false
        }
        if (st.screen == Screen.SEARCH || st.screen == Screen.URL) return keyboardKey(event)
        val rows = rowsFor(st)
        when (code) {
            KeyEvent.KEYCODE_DPAD_DOWN -> { st.focus = minOf(rows.size - 1, st.focus + 1); st.blip(); return true }
            KeyEvent.KEYCODE_DPAD_UP -> { st.focus = maxOf(0, st.focus - 1); st.blip(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val dir = if (code == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
                if (st.screen == Screen.LIBRARY) letterJump(dir) else adjustRow(st, dir)
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                okDownAt = System.currentTimeMillis()
                rows.getOrNull(st.focus)?.action?.invoke()
                return true
            }
            KeyEvent.KEYCODE_MENU -> { st.go(Screen.SETTINGS); return true }
        }
        return false
    }

    private fun letterJump(dir: Int) {
        val rows = rowsFor(st)
        if (rows.isEmpty()) return
        val cur = rows.getOrNull(st.focus)?.label?.firstOrNull() ?: 'A'
        val target = (cur + dir)
        val idx = rows.indexOfFirst { (it.label.firstOrNull() ?: ' ') >= target }
        if (idx >= 0) st.focus = idx
        st.blip()
    }

    private fun keyboardKey(event: KeyEvent): Boolean {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 .:/-_"
        val cols = 10
        val last = chars.length + 1 // ENTER, DELETE keys after the grid
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> st.focus = minOf(last, st.focus + cols)
            KeyEvent.KEYCODE_DPAD_UP -> st.focus = maxOf(0, st.focus - cols)
            KeyEvent.KEYCODE_DPAD_RIGHT -> st.focus = minOf(last, st.focus + 1)
            KeyEvent.KEYCODE_DPAD_LEFT -> st.focus = maxOf(0, st.focus - 1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                okDownAt = System.currentTimeMillis()
                if (event.repeatCount == 0) when (st.focus) {
                    chars.length -> submitKeyboard()
                    chars.length + 1 -> st.query = st.query.dropLast(1)
                    else -> st.query += chars[st.focus]
                }
            }
            KeyEvent.KEYCODE_DEL -> st.query = st.query.dropLast(1)
            else -> return false
        }
        st.blip()
        return true
    }

    private fun playerKey(event: KeyEvent): Boolean {
        val p = st.controller.player
        val code = event.keyCode
        if (playerUi.pictureOpen) {
            val rows = pictureRows(st)
            when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> playerUi.pictureFocus = minOf(rows.size - 1, playerUi.pictureFocus + 1)
                KeyEvent.KEYCODE_DPAD_UP -> playerUi.pictureFocus = maxOf(0, playerUi.pictureFocus - 1)
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val saved = st.focus
                    // adjustRow reads rowsFor(screen); temporarily point focus at picture row via PICTURE screen logic
                    val dir = if (code == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
                    adjustPicture(dir)
                    st.focus = saved
                }
                else -> return false
            }
            playerUi.showOsd(); return true
        }
        if (playerUi.tracksOpen) {
            val choices = st.controller.trackChoices()
            when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> playerUi.trackFocus = minOf(choices.size - 1, playerUi.trackFocus + 1)
                KeyEvent.KEYCODE_DPAD_UP -> playerUi.trackFocus = maxOf(0, playerUi.trackFocus - 1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    choices.getOrNull(playerUi.trackFocus)?.let { st.controller.selectTrack(it) }
                    playerUi.tracksOpen = false
                }
                else -> return false
            }
            playerUi.showOsd(); return true
        }
        when (code) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                okDownAt = System.currentTimeMillis()
                if (!playerUi.osdVisible) playerUi.showOsd()
                else if (event.repeatCount == 0) {
                    if (p.isPlaying) { p.pause(); st.savePosition() } else p.play()
                    playerUi.showOsd()
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val now = System.currentTimeMillis()
                seekStreak = if (now - lastSeekAt < 700) seekStreak + 1 else 0
                lastSeekAt = now
                val step = 10_000L * (1 + minOf(seekStreak / 3, 5))
                val dir = if (code == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
                p.seekTo((p.currentPosition + dir * step).coerceAtLeast(0))
                playerUi.showOsd()
            }
            KeyEvent.KEYCODE_DPAD_UP -> { playerUi.pictureOpen = true; playerUi.showOsd() }
            KeyEvent.KEYCODE_DPAD_DOWN -> { playerUi.tracksOpen = true; playerUi.trackFocus = 0; playerUi.showOsd() }
            KeyEvent.KEYCODE_MEDIA_PLAY -> p.play()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { p.pause(); st.savePosition() }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> p.seekTo(p.currentPosition + 30_000)
            KeyEvent.KEYCODE_MEDIA_REWIND -> p.seekTo(maxOf(0, p.currentPosition - 30_000))
            KeyEvent.KEYCODE_CAPTIONS -> { playerUi.tracksOpen = true; playerUi.showOsd() }
            else -> return false
        }
        return true
    }

    private fun adjustPicture(dir: Int) {
        val s = st.settings
        when (playerUi.pictureFocus) {
            0 -> s.pictureMode = cycle(s.pictureMode, listOf("CLEAN", "AUTHENTIC", "OFF", "PASSTHROUGH"), dir)
            1 -> s.whitePoint = cycle(s.whitePoint, listOf("COOL", "WARM"), dir)
            2 -> s.overscan = (s.overscan + dir).coerceIn(0, 5)
            3 -> s.osdColor = cycle(s.osdColor, listOf("GREEN", "AMBER", "WHITE"), dir)
            4 -> s.subtitleStyle = cycle(s.subtitleStyle, listOf("OSD", "CLEAN WHITE"), dir)
        }
        st.store.saveSettings(); st.blip()
    }
}
