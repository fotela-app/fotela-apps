package app.fotela.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.IOException
import kotlinx.coroutines.launch

/**
 * What a screen asks the server for, one thing at a time. It outlives turning the phone, so that a
 * refusal is still said and a screen still closes. Each request has a name, by which the screen
 * knows what came of it.
 */
class Asking : ViewModel() {
    /** The request on its way. While there is one nothing else is asked for. */
    var working by mutableStateOf<String?>(null)
        private set

    /** Why the request named [failed] was refused; gone when the next one is made. */
    var problem by mutableStateOf<IOException?>(null)
        private set
    var failed by mutableStateOf<String?>(null)
        private set

    /** The request that went through, until [Asked] took it. */
    internal var done by mutableStateOf<String?>(null)

    fun problemOf(name: String): IOException? = problem.takeIf { failed == name }

    fun ask(name: String, what: suspend () -> Unit) {
        if (working != null) return
        working = name
        forget()
        viewModelScope.launch {
            try {
                what()
                done = name
            } catch (e: IOException) {
                problem = e
                failed = name
            } finally {
                working = null
            }
        }
    }

    fun forget() {
        problem = null
        failed = null
    }
}

/** [name] is the screen's own, with what it shows in it. */
@Composable
fun rememberAsking(name: String): Asking = viewModel(key = "asking/$name") { Asking() }

/** Does [then] once, after the request [name] went through. */
@Composable
fun Asking.Asked(name: String, then: () -> Unit) {
    val now by rememberUpdatedState(then)
    LaunchedEffect(done) {
        if (done == name) {
            done = null
            now()
        }
    }
}
