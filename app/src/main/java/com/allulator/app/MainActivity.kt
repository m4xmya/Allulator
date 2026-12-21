package com.allulator.app

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * P16, temporary: the device checkpoint's list. Each row opens one engine's own home screen, as its standalone app had
 * it, so each engine can be checked on a phone before Allulator's Home (P23) replaces this.
 */
class MainActivity : ComponentActivity() {
    private class Engine(val title: String, val about: String, val activity: String)

    private val engines = listOf(
        Engine("Windows", "Winlator Ludashi: its home screen, containers and shortcuts", "com.winlator.cmod.MainActivity"),
        Engine("Switch 2", "Elden Native and DK Bananza: Prepare, then Play", "dev.nxnative.android.MainActivity"),
        Engine("macOS", "Machlator: its game library", "com.K1rAQu.Machlator.LibraryActivity"),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.safeDrawingPadding().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text("Allulator", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "Device check ${BuildConfig.VERSION_NAME}: each engine's own screens",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        engines.forEach { EngineRow(it) }
                    }
                }
            }
        }
    }

    @Composable
    private fun EngineRow(e: Engine) {
        Card(onClick = { open(e) }, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(e.title, style = MaterialTheme.typography.titleLarge)
                Text(e.about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    private fun open(e: Engine) {
        try {
            startActivity(Intent().setComponent(ComponentName(this, e.activity)))
        } catch (t: RuntimeException) {
            Toast.makeText(this, "${e.title}: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }
}
