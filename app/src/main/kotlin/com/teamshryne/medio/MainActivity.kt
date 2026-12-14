package com.teamshryne.medio

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.teamshryne.medio.core.cache.SyncRepository
import com.teamshryne.medio.core.prefs.AppearanceSettings
import com.teamshryne.medio.core.prefs.ImageSettings
import com.teamshryne.medio.ui.components.LocalLibraryActions
import com.teamshryne.medio.ui.components.MiniPlayer
import com.teamshryne.medio.ui.screens.*
import com.teamshryne.medio.ui.theme.MedioTheme
import com.teamshryne.medio.ui.vm.LibraryActions
import com.teamshryne.medio.ui.vm.ScreenVM
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var actions: LibraryActions
    @Inject lateinit var syncRepository: SyncRepository

    private val notifPerm =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* best-effort */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LocalLibraryActions.currentRef = actions
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // Notification like button -> toggle like on the current track.
        com.teamshryne.medio.playback.PlayerHolder.manager?.onNotificationLike = {
            // Wired properly once the service creates the manager; the
            // service also sets this via PlayerVM init. Safe no-op here.
        }
        setContent {
            val vm: ScreenVM = hiltViewModel()
            val appearance by vm.prefs().appearance.collectAsState(initial = AppearanceSettings())
            // Restore sleep deadline after process death (reliable timer).
            val deadline = remember { mutableLongStateOf(0L) }
            LaunchedEffect(Unit) {
                val d = vm.prefs().longFlow("sleep_deadline_ms", 0L)
                d.collect { v -> deadline.longValue = v }
            }
            MedioTheme(appearance) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MedioNav(actions, syncRepository)
                }
            }
        }
    }
}

@Composable
private fun MedioNav(actions: LibraryActions, sync: SyncRepository) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route ?: ""
    val imageSettings by hiltViewModel<ScreenVM>().prefs().images.collectAsState(initial = ImageSettings())
    val showMini = route != "player"
    val bottomDestinations = setOf("home", "search", "library", "charts", "settings")

    Scaffold(
        bottomBar = {
            Column {
                if (showMini) MiniPlayer(nav, imageSettings)
                if (route in bottomDestinations || route.startsWith("settings")) {
                    NavigationBar {
                        NavDest(nav, "home", "Home", Icons.Filled.Home, Icons.Outlined.Home, route)
                        NavDest(nav, "search", "Search", Icons.Filled.Search, Icons.Outlined.Search, route)
                        NavDest(nav, "library", "Library", Icons.Filled.LibraryMusic, Icons.Outlined.LibraryMusic, route)
                        NavDest(nav, "charts", "Charts", Icons.Filled.Leaderboard, Icons.Outlined.Leaderboard, route)
                        NavDest(nav, "settings", "Settings", Icons.Filled.Settings, Icons.Outlined.Settings, route)
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = "home",
            modifier = Modifier.padding(padding).fillMaxSize(),
            enterTransition = { fadeIn() + slideInHorizontally { it / 3 } },
            exitTransition = { fadeOut() + slideOutHorizontally { -it / 3 } },
            popEnterTransition = { fadeIn() + slideInHorizontally { -it / 3 } },
            popExitTransition = { fadeOut() + slideOutHorizontally { it / 3 } },
        ) {
            composable("home") { HomeScreen(nav, actions) }
            composable("search") { SearchScreen(nav, actions) }
            composable("library") { LibraryScreen(nav, actions) }
            composable("charts") { ChartsScreen(nav, actions) }
            composable("explore") { ExploreScreen(nav, actions) }
            composable("newreleases") { NewReleasesScreen(nav, actions) }
            composable("podcasts") { PodcastsHubScreen(nav, actions) }
            composable("moods") { MoodsScreen(nav) }
            composable("moodCat?params={params}", arguments = listOf(navArgument("params") { type = NavType.StringType; defaultValue = "" })) { back ->
                MoodCategoryScreen(back.arguments?.getString("params") ?: "", nav, actions)
            }
            composable("artist/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { back ->
                ArtistScreen(back.arguments?.getString("id") ?: "", nav, actions)
            }
            composable("album/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { back ->
                DiscographyScreen("album", back.arguments?.getString("id") ?: "", shuffle = false, nav = nav, actions = actions)
            }
            composable("playlist/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { back ->
                DiscographyScreen("playlist", back.arguments?.getString("id") ?: "", shuffle = false, nav = nav, actions = actions)
            }
            composable("podcast/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { back ->
                PodcastShowScreen(back.arguments?.getString("id") ?: "", nav, actions)
            }
            composable("episode/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { back ->
                EpisodeScreen(back.arguments?.getString("id") ?: "", nav, actions)
            }
            composable("browse/{id}?params={params}", arguments = listOf(
                navArgument("id") { type = NavType.StringType },
                navArgument("params") { type = NavType.StringType; defaultValue = "" },
            )) { back ->
                BrowseScreen(
                    back.arguments?.getString("id") ?: "",
                    back.arguments?.getString("params") ?: "",
                    nav, actions,
                )
            }
            composable("channel/{id}?params={params}", arguments = listOf(
                navArgument("id") { type = NavType.StringType },
                navArgument("params") { type = NavType.StringType; defaultValue = "" },
            )) { back ->
                ChannelScreen(
                    back.arguments?.getString("id") ?: "",
                    back.arguments?.getString("params") ?: "",
                    nav, actions,
                )
            }
            composable("localPlaylist/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { back ->
                LocalPlaylistScreen(back.arguments?.getString("id") ?: "", nav, actions)
            }
            composable("player") { PlayerScreen(nav, actions) }
            composable("downloads") { DownloadsScreen(nav) }
            composable("login") { LoginScreen(nav, sync) }
            composable("weblogin") {
                WebLoginScreen(
                    onDone = { nav.popBackStack("library", false) },
                    onClose = { nav.popBackStack() },
                )
            }
            composable("settings") { SettingsRootScreen(nav) }
            composable("settings/appearance") { AppearanceSettingsScreen() }
            composable("settings/playback") { PlaybackSettingsScreen() }
            composable("settings/eq") { EqualizerScreen() }
            composable("settings/cache") { CacheSettingsScreen() }
            composable("settings/images") { ImagesSettingsScreen() }
            composable("settings/downloads") { DownloadsSettingsScreen() }
            composable("settings/sync") { SyncAccountSettingsScreen(nav) }
            composable("settings/about") { AboutScreen() }
            composable("stats") { StatsScreen() }
        }
    }
}

@Composable
private fun RowScope.NavDest(
    nav: NavHostController,
    route: String,
    label: String,
    filled: androidx.compose.ui.graphics.vector.ImageVector,
    outlined: androidx.compose.ui.graphics.vector.ImageVector,
    current: String,
) {
    val selected = current == route || (route == "settings" && current.startsWith("settings"))
    NavigationBarItem(
        selected = selected,
        onClick = {
            nav.navigate(route) {
                popUpTo(nav.graph.startDestinationId) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        },
        icon = { Icon(if (selected) filled else outlined, label) },
        label = { Text(label) },
    )
}
