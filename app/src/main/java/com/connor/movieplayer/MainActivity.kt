package com.connor.movieplayer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.activity.compose.BackHandler
import androidx.core.content.ContextCompat
import com.connor.movieplayer.ui.BrowserScreen
import com.connor.movieplayer.ui.defaultBrowseTarget
import com.connor.movieplayer.ui.HomeScreen
import com.connor.movieplayer.ui.PlayerScreen
import com.connor.movieplayer.ui.Screen
import com.connor.movieplayer.ui.SettingsScreen
import com.connor.movieplayer.ui.theme.MovieTheme

class MainActivity : ComponentActivity() {

    private val requestNotification =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ensureNotificationPermission()
        setContent {
            MovieTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AppRoot()
                }
            }
        }
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) requestNotification.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun AppRoot() {
    // Initial back stack: open directly into the default folder (Movies/vidsync)
    // when one is configured, so the app lands on its files. Back returns to
    // Home, whose default page is Recents.
    val backStack = remember {
        val screens = mutableListOf<Screen>(Screen.Home)
        defaultBrowseTarget(App.get().library.roots())?.let(screens::add)
        mutableStateListOf(*screens.toTypedArray())
    }
    val current = backStack.last()

    BackHandler(enabled = backStack.size > 1) { backStack.removeAt(backStack.lastIndex) }

    when (val screen = current) {
        is Screen.Home -> HomeScreen(
            onOpenFolder = { rootUri, rootName, childPath ->
                backStack.add(Screen.Browse(rootUri, rootName, childPath))
            },
            onPlayRecent = { uri, title ->
                App.get().player.play(uri, title)
                backStack.add(Screen.Player(uri, title))
            },
            onShowPlayer = {
                currentItem()?.let { (uri, title) -> backStack.add(Screen.Player(uri, title)) }
            },
            onOpenSettings = { backStack.add(Screen.Settings) }
        )

        is Screen.Browse -> BrowserScreen(
            screen = screen,
            onOpenSubfolder = { name ->
                backStack.add(
                    screen.copy(childPath = screen.childPath + name)
                )
            },
            onPlayFile = { uri, title ->
                App.get().player.play(uri, title)
                backStack.add(Screen.Player(uri, title))
            },
            onBack = { backStack.removeAt(backStack.lastIndex) },
            onShowPlayer = {
                currentItem()?.let { (uri, title) -> backStack.add(Screen.Player(uri, title)) }
            }
        )

        is Screen.Player -> PlayerScreen(
            title = screen.title,
            onBack = { backStack.removeAt(backStack.lastIndex) }
        )

        is Screen.Settings -> SettingsScreen(
            onBack = { backStack.removeAt(backStack.lastIndex) }
        )
    }
}

private fun currentItem(): Pair<String, String>? {
    val item = App.get().player.controller.value?.currentMediaItem ?: return null
    val uri = item.mediaId
    if (uri.isEmpty()) return null
    val title = item.mediaMetadata.title?.toString() ?: "Unknown"
    return uri to title
}
