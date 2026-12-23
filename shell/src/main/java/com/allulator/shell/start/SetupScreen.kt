package com.allulator.shell.start

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.allulator.shell.ui.layer
import com.allulator.ui.Space

sealed interface SetupState {
    /** The app has just started: nothing to say yet. */
    data object Checking : SetupState
    /** Allulator cannot read the phone's storage yet. */
    data object NeedsAccess : SetupState
    /** @param percent 0..100, or -1 */
    data class Working(val step: String, val percent: Int) : SetupState
    data class Failed(val reason: String) : SetupState
    data object Done : SetupState
}

/** One setup for the whole app: storage access, then the files that games need to run. */
@Composable
fun SetupScreen(state: SetupState, allow: () -> Unit, retry: () -> Unit, skip: () -> Unit, front: Boolean = true) {
    if (state is SetupState.Working) KeepScreenOn()
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(scheme.background).safeDrawingPadding().padding(Space.xl).layer(front), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 420.dp), Arrangement.spacedBy(Space.l), Alignment.CenterHorizontally) {
            when (state) {
                SetupState.NeedsAccess -> {
                    Title("Where are your games?")
                    Body("Allulator plays games from your phone's storage. To find and run them it needs the \"All files access\" permission. Switch it on for Allulator, then come back.")
                    Button(allow) { Text("Allow access") }
                }
                is SetupState.Working -> {
                    Title("Getting ready")
                    Body("This happens once and takes a few minutes. Keep the app open.")
                    if (state.percent < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator({ state.percent / 100f }, Modifier.fillMaxWidth())
                    Body(state.step)
                }
                is SetupState.Failed -> {
                    Title("Setup did not finish")
                    Body(state.reason)
                    Button(retry) { Text("Try again") }
                    TextButton(skip) { Text("Go on without it") }
                }
                SetupState.Checking, SetupState.Done -> Unit
            }
        }
    }
}

@Composable
private fun Title(text: String) =
    Text(text, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)

@Composable
private fun Body(text: String) =
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)

@Composable
fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}
