package app.fotela.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController

/** The screens that cover the whole window, the four places' bar included. */
object Full {
    const val HOME = "home"
    const val LOGIN = "login"
    const val LOGIN_AGAIN = "login-again"
}

/**
 * Everything the window shows: [Home] with its four places, and over it the [Full] screens. What
 * opens inside a place, under the bar, belongs to [Home].
 */
@Composable
fun Screens() {
    val nav = rememberNavController()
    NavHost(nav, startDestination = Full.HOME, Modifier.fillMaxSize().background(colours.bg)) {
        composable(Full.HOME) { Home(open = { nav.navigate(it) { launchSingleTop = true } }) }
        composable(Full.LOGIN) { LoginScreen(onClose = { nav.popBackStack() }, onDone = { nav.popBackStack() }) }
        composable(Full.LOGIN_AGAIN) { LoginAgainScreen(onClose = { nav.popBackStack() }, onDone = { nav.popBackStack() }) }
    }
}
