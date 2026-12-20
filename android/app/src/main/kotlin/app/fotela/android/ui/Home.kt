package app.fotela.android.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import app.fotela.android.ui.albums.AlbumsScreen
import app.fotela.android.ui.photos.PhotosPlace
import app.fotela.android.ui.search.SearchScreen
import uniffi.fotela_app_core.Album
import uniffi.fotela_app_core.TimelineItem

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
fun Home(
    open: (String) -> Unit,
    openPhoto: (List<PhonePhoto>, PhonePhoto) -> Unit,
    openItem: (List<TimelineItem>, TimelineItem, Album?) -> Unit,
    /** Where a screen that lay over the places sends the person; [onThere] once they are. */
    goTo: Place? = null,
    onThere: () -> Unit = {},
) {
    val nav = rememberNavController()
    fun go(place: Place) = nav.navigate(place.route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
    val entry by nav.currentBackStackEntryAsState()
    // What stands in place of the tabs while photos are being selected.
    var instead by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    Scaffold(
        containerColor = colours.bg,
        bottomBar = {
            instead?.let {
                it()
                return@Scaffold
            }
            NavigationBar(containerColor = colours.nav) {
                for (place in Place.entries) {
                    NavigationBarItem(
                        selected = entry?.destination?.hierarchy?.any { it.route == place.route } == true,
                        onClick = { go(place) },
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
                            Place.Photos -> PhotosPlace(open, openPhoto, { all, one -> openItem(all, one, null) }, onBar = { instead = it })
                            Place.More -> More(open)
                            Place.Search -> SearchScreen(
                                rememberLibrary(), onSetUp = { open(Full.LOGIN) }, onOpen = { all, one -> openItem(all, one, null) },
                                onAlbum = { open(Full.album(it)) }, onCollection = { open(Full.collection(it)) },
                            )
                            Place.Albums -> AlbumsScreen(
                                rememberLibrary(), onSetUp = { open(Full.LOGIN) },
                                onAlbum = { open(Full.album(it)) }, onCollection = { open(Full.collection(it)) },
                                onPeople = { open(Full.PEOPLE) }, onPerson = { open(Full.person(it)) }, onReview = { open(Full.REVIEW) },
                            )
                        }
                    }
                }
            }
        }
        LaunchedEffect(goTo) {
            if (goTo != null) {
                go(goTo)
                onThere()
            }
        }
    }
}
