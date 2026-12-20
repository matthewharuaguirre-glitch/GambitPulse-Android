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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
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
            val colors = darkColorScheme(
                primary = androidx.compose.ui.graphics.Color(0xFF45D483),
                onPrimary = androidx.compose.ui.graphics.Color(0xFF062414),
                secondary = androidx.compose.ui.graphics.Color(0xFF9A8CFF),
                background = androidx.compose.ui.graphics.Color(0xFF0D1117),
                surface = androidx.compose.ui.graphics.Color(0xFF171E29),
                onSurface = androidx.compose.ui.graphics.Color(0xFFF2F5F8)
            )
            MaterialTheme(colorScheme = colors) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    var selectedPackage by remember {
                        mutableStateOf(preferences.getString("selected_chess_app", null))
                    }
                    var filipino by remember {
                        mutableStateOf(preferences.getString("language", "en") == "fil")
                    }
                    var showOverlayPrompt by remember {
                        mutableStateOf(!Settings.canDrawOverlays(this@MainActivity) &&
                            !preferences.getBoolean("overlay_prompted_once", false))
                    }
                    val overlayGranted by overlayAllowed
                    val testingEngine by stockfishBusy
                    val engineMessage by stockfishStatus
                    val title = if (filipino) "GambitPulse" else "GambitPulse"
                    val chooseText = if (filipino) "Pumili ng chess app" else "Choose your chess app"
                    val startText = if (filipino) "Simulan ang Pagsusuri" else "Start Analyze"
                    val permissionTitle = if (filipino) "Pahintulot sa floating bubble" else "Floating bubble permission"
                    val permissionText = if (overlayGranted) {
                        if (filipino) "Pinapayagan ang paglabas sa ibang app" else "Display over other apps is enabled"
                    } else {
                        if (filipino) "Payagan ang GambitPulse na lumutang sa ibang app." else "Allow GambitPulse to appear over other apps."
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text(title, style = MaterialTheme.typography.headlineLarge)
                                Text(
                                    if (filipino) "Iyong chess companion" else "Your chess companion",
                                    color = MaterialTheme.colorScheme.secondary,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            TextButton(onClick = {
                                filipino = !filipino
                                preferences.edit().putString("language", if (filipino) "fil" else "en").apply()
                            }) {
                                Text(if (filipino) "FIL" else "EN")
                            }
                        }

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(chooseText, style = MaterialTheme.typography.titleLarge)
                                Text(
                                    if (filipino) "Pumili ng app. Bubuksan ito kapag pinindot mo ang Simulan ang Pagsusuri."
                                    else "Choose an app. GambitPulse will open it when you tap Start Analyze.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                if (installedChessApps.isEmpty()) {
                                    Text(if (filipino) "Walang suportadong chess app. I-install ang Chess.com o Lichess." else "No supported chess app found. Install Chess.com or Lichess.")
                                } else {
                                    installedChessApps.forEach { app ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    selectedPackage = app.packageName
                                                    preferences.edit().putString("selected_chess_app", app.packageName).apply()
                                                }
                                                .padding(vertical = 5.dp),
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
                                Button(
                                    onClick = {
                                        val targetPackage = selectedPackage
                                        if (targetPackage != null) {
                                            if (!Settings.canDrawOverlays(this@MainActivity)) {
                                                startActivity(Intent(
                                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                    Uri.parse("package:" + packageName)
                                                ))
                                            } else {
                                                val launchIntent = packageManager.getLaunchIntentForPackage(targetPackage)
                                                if (launchIntent != null) {
                                                    val appLabel = installedChessApps.firstOrNull { it.packageName == targetPackage }?.label ?: "Chess app"
                                                    startService(Intent(this@MainActivity, FloatingBubbleService::class.java).apply {
                                                        action = FloatingBubbleService.ACTION_START_ANALYSIS
                                                        putExtra(FloatingBubbleService.EXTRA_CHESS_APP_LABEL, appLabel)
                                                    })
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
                                ) { Text(startText) }
                            }
                        }

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(permissionTitle, style = MaterialTheme.typography.titleMedium)
                                Text(permissionText, style = MaterialTheme.typography.bodyMedium)
                                if (!overlayGranted) {
                                    Button(
                                        onClick = { showOverlayPrompt = true },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(if (filipino) "Buksan ang mga pahintulot" else "Open permission settings")
                                    }
                                } else {
                                    Text(
                                        if (filipino) "Handa na ang floating bubble." else "Floating bubble is ready.",
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Stockfish 19", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    if (filipino) "Pagsubok ng chess engine sa panimulang posisyon." else "Engine diagnostic test on the starting chess position.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Button(
                                    onClick = {
                                        stockfishBusy.value = true
                                        stockfishStatus.value = "Starting Stockfish 19 and analyzing..."
                                        lifecycleScope.launch {
                                            try {
                                                val report = Stockfish19Engine(applicationContext).analyze(depth = 12)
                                                val variation = report.variations.firstOrNull()
                                                val score = variation?.mateIn?.let { "Mate in " + it }
                                                    ?: variation?.scoreCentipawns?.let { "Evaluation: " + String.format(Locale.US, "%.2f", it / 100.0) }
                                                    ?: "Evaluation unavailable"
                                                stockfishStatus.value = if (report.completed) {
                                                    report.engineName + "\nBest move: " + report.bestMoveUci +
                                                        "\nDepth: " + report.depth + "\n" + score + "\nNodes: " + report.nodes
                                                } else report.diagnostics.joinToString("\n")
                                            } catch (error: Exception) {
                                                stockfishStatus.value = "Stockfish test failed: " + (error.message ?: error.javaClass.simpleName)
                                            } finally {
                                                stockfishBusy.value = false
                                            }
                                        }
                                    },
                                    enabled = !testingEngine,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(if (testingEngine) "Analyzing..." else "Test Stockfish 19") }
                                Text(engineMessage, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }

                    if (showOverlayPrompt) {
                        AlertDialog(
                            onDismissRequest = {
                                showOverlayPrompt = false
                                preferences.edit().putBoolean("overlay_prompted_once", true).apply()
                            },
                            title = {
                                Text(if (filipino) "Pahintulot para sa floating bubble" else "Allow floating bubble?")
                            },
                            text = {
                                Text(
                                    if (filipino)
                                        "Kailangan ng GambitPulse ang pahintulot na lumitaw sa ibabaw ng chess app para maipakita ang floating bubble. Bubuksan lang ang Settings kapag pinili mo ang Payagan."
                                    else
                                        "GambitPulse needs permission to appear over your chess app so it can show the floating bubble. Android Settings will open only if you choose Allow."
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    showOverlayPrompt = false
                                    preferences.edit().putBoolean("overlay_prompted_once", true).apply()
                                    startActivity(Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:" + packageName)
                                    ))
                                }) {
                                    Text(if (filipino) "Payagan" else "Allow")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = {
                                    showOverlayPrompt = false
                                    preferences.edit().putBoolean("overlay_prompted_once", true).apply()
                                }) {
                                    Text(if (filipino) "Hindi ngayon" else "Not now")
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val granted = Settings.canDrawOverlays(this)
        overlayAllowed.value = granted
        val preferences = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
        if (granted && preferences.getBoolean("overlay_prompted_once", false) &&
            !preferences.getBoolean("first_bubble_shown", false)
        ) {
            startService(Intent(this, FloatingBubbleService::class.java))
            preferences.edit().putBoolean("first_bubble_shown", true).apply()
        }
    }
}
