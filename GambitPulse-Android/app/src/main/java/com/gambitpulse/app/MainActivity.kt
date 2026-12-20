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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.lifecycle.lifecycleScope
import com.gambitpulse.core.engine.Stockfish19Engine
import kotlinx.coroutines.launch
import java.util.Locale

private data class ChessApp(val packageName: String, val label: String)

class MainActivity : ComponentActivity() {
    private val overlayAllowed = mutableStateOf(false)
    private val stockfishBusy = mutableStateOf(false)
    private val stockfishStatus = mutableStateOf("Stockfish 19 has not been tested yet.")
    private val bubbleRunning = mutableStateOf(false)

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
                    val testingEngine by stockfishBusy
                    val engineMessage by stockfishStatus
                    val floatingBubbleRunning by bubbleRunning

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("GambitPulse", style = MaterialTheme.typography.headlineLarge)
                        Text("Choose a chess app, then tap Start Analyze to open it with the floating assistant.")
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
                                val targetPackage = selectedPackage
                                if (targetPackage != null) {
                                    if (!Settings.canDrawOverlays(this@MainActivity)) {
                                        val permissionIntent = Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:" + packageName)
                                        )
                                        startActivity(permissionIntent)
                                    } else {
                                        val launchIntent = packageManager.getLaunchIntentForPackage(targetPackage)
                                        if (launchIntent != null) {
                                            val appLabel = installedChessApps.firstOrNull {
                                                it.packageName == targetPackage
                                            }?.label ?: "Chess app"
                                            startService(
                                                Intent(this@MainActivity, FloatingBubbleService::class.java).apply {
                                                    action = FloatingBubbleService.ACTION_START_ANALYSIS
                                                    putExtra(FloatingBubbleService.EXTRA_CHESS_APP_LABEL, appLabel)
                                                }
                                            )
                                            bubbleRunning.value = true
                                            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            startActivity(launchIntent)
                                        } else {
                                            stockfishStatus.value = "The selected chess app could not be opened."
                                        }
                                    }
                                }
                            },
                            enabled = installedChessApps.any { it.packageName == selectedPackage },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Start Analyze")
                        }

                        Spacer(Modifier.height(8.dp))
                        Text("Stockfish 19 engine", style = MaterialTheme.typography.titleLarge)
                        Text("Run a real engine check and analyze the starting chess position.")
                        Button(
                            onClick = {
                                stockfishBusy.value = true
                                stockfishStatus.value = "Starting Stockfish 19 and analyzing..."
                                lifecycleScope.launch {
                                    try {
                                        val report = Stockfish19Engine(applicationContext).analyze(depth = 12)
                                        val variation = report.variations.firstOrNull()
                                        val score = variation?.mateIn?.let { "Mate in " + it }
                                            ?: variation?.scoreCentipawns?.let {
                                                "Evaluation: " + String.format(Locale.US, "%.2f", it / 100.0)
                                            }
                                            ?: "Evaluation unavailable"
                                        stockfishStatus.value = if (report.completed) {
                                            report.engineName +
                                                "\nBest move: " + report.bestMoveUci +
                                                "\nDepth: " + report.depth +
                                                "\n" + score +
                                                "\nNodes: " + report.nodes
                                        } else {
                                            report.diagnostics.joinToString("\n")
                                        }
                                    } catch (error: Exception) {
                                        stockfishStatus.value =
                                            "Stockfish test failed: " + (error.message ?: error.javaClass.simpleName)
                                    } finally {
                                        stockfishBusy.value = false
                                    }
                                }
                            },
                            enabled = !testingEngine,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (testingEngine) "Analyzing..." else "Test Stockfish 19")
                        }
                        Text(engineMessage, style = MaterialTheme.typography.bodyMedium)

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
                                    Uri.parse("package:" + packageName)
                                )
                                startActivity(intent)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (overlayGranted) "Review overlay permission" else "Allow display over other apps")
                        }
                        Button(
                            onClick = {
                                if (Settings.canDrawOverlays(this@MainActivity)) {
                                    startService(Intent(this@MainActivity, FloatingBubbleService::class.java))
                                    bubbleRunning.value = true
                                } else {
                                    val permissionIntent = Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:" + packageName)
                                    )
                                    startActivity(permissionIntent)
                                }
                            },
                            enabled = overlayGranted && !floatingBubbleRunning,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (floatingBubbleRunning) "Floating bubble is running" else "Start floating bubble")
                        }
                        Button(
                            onClick = {
                                stopService(Intent(this@MainActivity, FloatingBubbleService::class.java))
                                bubbleRunning.value = false
                            },
                            enabled = floatingBubbleRunning,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Stop floating bubble")
                        }
                        Text(
                            "The mode picker is available inside the floating bubble only. Live chess analysis is planned for Phase 5.",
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
