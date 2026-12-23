package com.allulator.shell.start

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.booleanResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.allulator.shell.R
import com.allulator.shell.ui.layer
import com.allulator.shell.ui.readable
import com.allulator.ui.Radius
import com.allulator.ui.Space

/** Raise it when the agreement's meaning changes: everybody is asked again. */
const val AGREEMENT_VERSION = 1

/**
 * The first thing Allulator shows, and the only thing until the person agrees: their own games, no piracy, official sources. Nothing of
 * the app or its engines runs before that.
 */
@Composable
fun AgreementScreen(agree: () -> Unit, refuse: () -> Unit, front: Boolean = true) = InItsDirection {
    var read by rememberSaveable { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize().background(scheme.background).safeDrawingPadding().layer(front), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            Column(
                Modifier.weight(1f).readable(scroll).verticalScroll(scroll).padding(horizontal = Space.xl).padding(top = Space.xl, bottom = Space.l),
                verticalArrangement = Arrangement.spacedBy(Space.l),
            ) {
                Text(stringResource(R.string.agreement_title), style = MaterialTheme.typography.headlineMedium, color = scheme.onBackground)
                Text(stringResource(R.string.agreement_intro), style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
                AgreementPoints()
            }
            Column(Modifier.padding(horizontal = Space.l, vertical = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Row(
                    Modifier.fillMaxWidth().clip(Radius.cover).toggleable(read, role = Role.Checkbox) { read = it }.padding(vertical = Space.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(read, null, Modifier.padding(horizontal = Space.m))
                    Text(stringResource(R.string.agreement_check), style = MaterialTheme.typography.bodyMedium, color = scheme.onBackground)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(refuse) { Text(stringResource(R.string.agreement_no)) }
                    Button(agree, enabled = read) { Text(stringResource(R.string.agreement_yes)) }
                }
            }
        }
    }
}

/** The agreement's text by itself: here and in Settings, About. */
@Composable
fun AgreementPoints() = InItsDirection { Column(verticalArrangement = Arrangement.spacedBy(Space.l)) {
    Point(R.string.agreement_own_title, R.string.agreement_own)
    Point(R.string.agreement_piracy_title, R.string.agreement_piracy)
    Point(R.string.agreement_sources_title, R.string.agreement_sources)
    Point(R.string.agreement_you_title, R.string.agreement_you)
    Text(stringResource(R.string.agreement_marks), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
} }

/** Right to left when the agreement's text is, on any phone. */
@Composable
private fun InItsDirection(content: @Composable () -> Unit) = CompositionLocalProvider(
    LocalLayoutDirection provides if (booleanResource(R.bool.agreement_rtl)) LayoutDirection.Rtl else LayoutDirection.Ltr, content = content,
)

@Composable
private fun Point(title: Int, text: Int) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
