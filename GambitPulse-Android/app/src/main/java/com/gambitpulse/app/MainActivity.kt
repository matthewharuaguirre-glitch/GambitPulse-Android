package com.gambitpulse.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private data class ChessApp(val packageName: String, val label: String)

class MainActivity : ComponentActivity() {
    private val overlayAllowed = mutableStateOf(false)

    private val supportedChessPackages = listOf(
        "com.chess" to "Chess.com",
        "org.lichess.mobile" to "Lichess"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overlayAllowed.value = Settings.canDrawOverlays(this)

        val installedChessApps = supportedChessPackages.mapNotNull { (packageName, _) ->
            try {
                val info = packageManager.getApplicationInfo(packageName, 0)
                ChessApp(packageName, packageManager.getApplicationLabel(info).toString())
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }

        val preferences = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var selectedPackage by remember {
                        mutableStateOf(preferences.getString("selected_chess_app", null))
                    }
                    val overlayGranted by overlayAllowed

                    Column(
                        modifier = Modifier.fillMaxSize().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("GambitPulse", style = MaterialTheme.typography.headlineLarge)
                        Text("Choose the chess app you want GambitPulse to work with.")
                        Text("Chess apps", style = MaterialTheme.typography.titleLarge)

                        if (installedChessApps.isEmpty()) {
                            Text("No supported chess app was found. Install Chess.com or Lichess, then reopen GambitPulse.")
                        } else {
                            installedChessApps.forEach { app ->
                                Card(
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        selectedPackage = app.packageName
                                        preferences.edit().putString("selected_chess_app", app.packageName).apply()
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(app.label, style = MaterialTheme.typography.titleMedium)
                                        RadioButton(
                                            selected = selectedPackage == app.packageName,
                                            onClick = {
                                                selectedPackage = app.packageName
                                                preferences.edit().putString("selected_chess_app", app.packageName).apply()
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = {
                                selectedPackage?.let { packageName ->
                                    packageManager.getLaunchIntentForPackage(packageName)?.let { launchIntent -> startActivity(launchIntent) }
                                }
                            },
                            enabled = installedChessApps.any { it.packageName == selectedPackage },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Open selected chess app")
                        }

                        Spacer(Modifier.height(8.dp))
                        Text("Floating bubble permission", style = MaterialTheme.typography.titleLarge)
                        Text(
                            if (overlayGranted) "Permission enabled"
                            else "Allow GambitPulse to appear over other apps. This is needed for the floating bubble."
                        )
                        Button(
                            onClick = {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:$packageName")
                                )
                                startActivity(intent)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (overlayGranted) "Review overlay permission" else "Allow display over other apps")
                        }
                        Text(
                            "The mode picker is available in the floating bubble, not on this screen.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        overlayAllowed.value = Settings.canDrawOverlays(this)
    }
}
