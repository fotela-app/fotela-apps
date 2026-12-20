package app.fotela.android.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import app.fotela.android.R
import app.fotela.android.data.PhonePhoto
import app.fotela.android.ui.photos.PhoneTimelineScreen

/** The four places of the app. Each keeps what was opened in it while the person is in another. */
enum class Place(@StringRes val title: Int, val icon: ImageVector) {
    Photos(R.string.photos, Icons.Photos),
    Search(R.string.search, Icons.Search),
    Albums(R.string.albums, Icons.Albums),
    More(R.string.more, Icons.Person);

    val route = name.lowercase()
}

/** The four places over their bar. [open] goes to one of the [Full] screens. */
@Composable
fun Home(open: (String) -> Unit, openPhoto: (List<PhonePhoto>, PhonePhoto) -> Unit) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    Scaffold(
        containerColor = colours.bg,
        bottomBar = {
            NavigationBar(containerColor = colours.nav) {
                for (place in Place.entries) {
                    NavigationBarItem(
                        selected = entry?.destination?.hierarchy?.any { it.route == place.route } == true,
                        onClick = {
                            nav.navigate(place.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(place.icon, contentDescription = null) },
                        label = { Text(stringResource(place.title)) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = colours.tintInk, selectedTextColor = colours.ink, indicatorColor = colours.tint,
                            unselectedIconColor = colours.muted, unselectedTextColor = colours.muted,
                        ),
                    )
                }
            }
        },
    ) { inner ->
        NavHost(nav, startDestination = Place.Photos.route, Modifier.padding(inner).consumeWindowInsets(inner)) {
            for (place in Place.entries) {
                navigation(startDestination = "${place.route}/start", route = place.route) {
                    composable("${place.route}/start") {
                        when (place) {
                            Place.Photos -> PhoneTimelineScreen(
                                onOpen = openPhoto, onSource = null,
                                onSetUp = { open(Full.LOGIN) }, onSync = { open(Full.SYNC) },
                            )
                            Place.More -> More(open)
                            else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(place.title)) }
                        }
                    }
                }
            }
        }
    }
}
