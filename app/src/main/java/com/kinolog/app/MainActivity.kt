package com.kinolog.app

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.kinolog.app.config.AppConfig
import com.kinolog.app.data.Database
import com.kinolog.app.images.CoverStore
import com.kinolog.app.sync.DropboxSync
import com.kinolog.app.sync.HlcClock
import com.kinolog.app.ui.CollectionScreen
import com.kinolog.app.ui.DetailScreen
import com.kinolog.app.ui.KinoLogTheme
import com.kinolog.app.ui.SearchScreen
import com.kinolog.app.ui.SettingsScreen
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

class MainActivity : AppCompatActivity() {
    private lateinit var config: AppConfig
    private lateinit var hlc: HlcClock
    private lateinit var db: Database
    private lateinit var covers: CoverStore
    private lateinit var sync: DropboxSync

    // Set by the UI: returns true if the back gesture was consumed (app stays open).
    private var backAction: (() -> Boolean)? = null

    fun setBackAction(action: (() -> Boolean)?) {
        backAction = action
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Any unhandled exception is written to filesDir/crash.txt so it can be
        // inspected later (adb: adb shell cat /data/data/com.kinolog.app/files/crash.txt).
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                File(filesDir, "crash.txt").writeText(trace(e))
            } catch (_: Exception) { }
            prevHandler?.uncaughtException(t, e)
        }

        try {
            super.onCreate(savedInstanceState)
        } catch (e: Throwable) {
            showFatal(e)
            return
        }

        // System back button/gesture. Screens that have an open dialog register their own
        // callback (processed first); this base one returns to the collection, and closes
        // the app only when we are already on the collection screen.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (backAction?.invoke() == true) return
                finish()
            }
        })

        try {
            config = AppConfig(this)
            hlc = HlcClock(this)
            db = Database(this, hlc)
            db.init()
            covers = CoverStore(this)
            sync = DropboxSync(this, db, config, hlc, covers)

            // Sync on startup, like sync_on_startup() in the desktop version.
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    sync.syncOnStartup()
                } catch (_: Exception) { }
            }

            setContent {
                KinoLogTheme {
                    App(db, config, sync, covers, this)
                }
            }
        } catch (e: Throwable) {
            showFatal(e)
        }
    }

    /** Fallback plain-UI so a startup error is visible on screen instead of a silent exit. */
    private fun showFatal(e: Throwable) {
        try {
            File(filesDir, "crash.txt").writeText(trace(e))
        } catch (_: Exception) { }
        val view = TextView(this)
        view.text = "KinoLog не смог запуститься:\n\n${trace(e)}"
        view.setPadding(32, 32, 32, 32)
        setContentView(view)
    }

    private fun trace(e: Throwable): String {
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }
}

enum class Screen { COLLECTION, SEARCH, DETAIL, SETTINGS }

@Composable
fun App(
    db: Database,
    config: AppConfig,
    sync: DropboxSync,
    covers: CoverStore,
    activity: MainActivity
) {
    var screen by remember { mutableStateOf(Screen.COLLECTION) }
    var detailId by remember { mutableStateOf(0L) }
    var message by remember { mutableStateOf("") }

    // System back gesture/button: return to the collection instead of exiting.
    LaunchedEffect(screen) {
        activity.setBackAction {
            if (screen != Screen.COLLECTION) {
                screen = Screen.COLLECTION
                true
            } else {
                false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("🎬 KinoLog") },
                actions = {
                    Button(onClick = {
                        CoroutineScope(Dispatchers.IO).launch {
                            try {
                                message = sync.forceSync().message
                            } catch (e: Exception) {
                                message = "Ошибка синхронизации: ${e.message}"
                            }
                        }
                    }) {
                        Text("⟳ Синхронизация")
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxWidth().padding(padding)) {
            if (message.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp)
                ) {
                    Text(message, modifier = Modifier.padding(8.dp))
                }
            }

            if (screen != Screen.DETAIL) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(screen == Screen.COLLECTION, { screen = Screen.COLLECTION }, { Text("Коллекция") })
                    FilterChip(screen == Screen.SEARCH, { screen = Screen.SEARCH }, { Text("Поиск") })
                    FilterChip(screen == Screen.SETTINGS, { screen = Screen.SETTINGS }, { Text("Конфиг") })
                }
            }

            when (screen) {
                Screen.COLLECTION -> CollectionScreen(
                    db = db,
                    covers = covers,
                    onOpen = { id ->
                        detailId = id
                        screen = Screen.DETAIL
                    }
                )
                Screen.SEARCH -> SearchScreen(
                    config = config,
                    db = db,
                    covers = covers,
                    activity = activity,
                    onAdded = { id ->
                        screen = Screen.DETAIL
                        detailId = id
                    }
                )
                Screen.DETAIL -> DetailScreen(
                    db = db,
                    sync = sync,
                    covers = covers,
                    tmdbId = detailId,
                    activity = activity,
                    onBack = { screen = Screen.COLLECTION },
                    syncMessage = { message = it }
                )
                Screen.SETTINGS -> SettingsScreen(
                    config = config,
                    db = db,
                    sync = sync,
                    activity = activity,
                    syncMessage = { message = it }
                )
            }
        }
    }
}
