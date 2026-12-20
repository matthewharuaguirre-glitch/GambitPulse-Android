package com.gambitpulse.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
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
            var selectedTheme by remember { mutableStateOf(preferences.getString("theme", "Neon Green") ?: "Neon Green") }
            var customAccentHex by remember { mutableStateOf(preferences.getString("custom_accent_hex", "#45D483") ?: "#45D483") }
            var bubbleShape by remember { mutableStateOf(preferences.getString("bubble_shape", "Circle") ?: "Circle") }
            var bubbleSize by remember { mutableStateOf(preferences.getFloat("bubble_size", 58f)) }
            val accentColor = remember(selectedTheme, customAccentHex) {
                val hex = when (selectedTheme) {
                    "Neon Purple" -> "#B18CFF"
                    "Cyber Blue" -> "#48C9FF"
                    "Crimson Red" -> "#FF5368"
                    "Gold" -> "#F5C451"
                    "Clean Light" -> "#2876D2"
                    "Custom" -> customAccentHex
                    else -> "#45D483"
                }
                try { Color(android.graphics.Color.parseColor(hex)) }
                catch (_: IllegalArgumentException) { Color(0xFF45D483) }
            }
            val colors = darkColorScheme(
                primary = accentColor,
                onPrimary = Color(0xFF07130D),
                secondary = Color(0xFF9A8CFF),
                background = if (selectedTheme == "Clean Light") Color(0xFFF1F5F9) else Color(0xFF080E16),
                surface = if (selectedTheme == "Clean Light") Color(0xFFFFFFFF) else Color(0xFF121D2A),
                onSurface = if (selectedTheme == "Clean Light") Color(0xFF17212B) else Color(0xFFF2F5F8)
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
                    var positionFen by remember { mutableStateOf(Stockfish19Engine.START_FEN) }
                    var positionAnalysisBusy by remember { mutableStateOf(false) }
                    var positionAnalysisStatus by remember { mutableStateOf("Enter a FEN position to analyze it with Stockfish 19.") }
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
                            .background(Brush.verticalGradient(listOf(Color(0xFF090716), Color(0xFF160D2B), Color(0xFF080E18))))
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("♟  GAMBITPULSE", style = MaterialTheme.typography.headlineLarge, color = Color(0xFFE9DFFF))
                                Text(
                                    if (filipino) "Iyong chess companion" else "Your chess companion",
                                    color = Color(0xFFBCA8F5),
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, Color(0x99B18CFF), RoundedCornerShape(26.dp)),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF21163D)),
                            shape = RoundedCornerShape(26.dp)
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .background(Brush.horizontalGradient(listOf(Color(0xFF28184A), Color(0xFF151D37), Color(0xFF101A2B))))
                                    .padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("♞  YOUR CHESS. YOUR EDGE.", color = Color(0xFFD9C8FF), style = MaterialTheme.typography.labelLarge)
                                Text("Analyze smarter.", color = Color.White, style = MaterialTheme.typography.headlineMedium)
                                Text("A floating chess companion powered by Stockfish 19.", color = Color(0xFFC5B9E8), style = MaterialTheme.typography.bodyMedium)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("STOCKFISH 19", color = Color(0xFFE9DFFF), style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.background(Color(0x553F2B68), RoundedCornerShape(30.dp)).padding(horizontal = 10.dp, vertical = 6.dp))
                                    Text("FLOATING ASSISTANT", color = Color(0xFFE9DFFF), style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.background(Color(0x553F2B68), RoundedCornerShape(30.dp)).padding(horizontal = 10.dp, vertical = 6.dp))
                                }
                            }
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, Color(0x665F4A91), RoundedCornerShape(24.dp)),
                            colors = CardDefaults.cardColors(containerColor = Color(0xE61A1530)),
                            shape = RoundedCornerShape(24.dp)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(if (filipino) "Hitsura at tema" else "Appearance & themes", style = MaterialTheme.typography.titleLarge)
                                Text(if (filipino) "Pumili ng kulay para sa app at floating bubble." else "Choose a visual theme for the app and floating bubble.", style = MaterialTheme.typography.bodyMedium)
                                val themeNames = listOf("Neon Green", "Neon Purple", "Cyber Blue", "Crimson Red", "Gold", "Clean Light", "Custom")
                                themeNames.chunked(2).forEach { pair ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        pair.forEach { name ->
                                            TextButton(
                                                onClick = {
                                                    selectedTheme = name
                                                    preferences.edit().putString("theme", name).apply()
                                                },
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(if (selectedTheme == name) "✓ $name" else name, color = if (selectedTheme == name) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                                            }
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                                if (selectedTheme == "Custom") {
                                    OutlinedTextField(
                                        value = customAccentHex,
                                        onValueChange = {
                                            customAccentHex = it
                                            preferences.edit().putString("custom_accent_hex", it).apply()
                                        },
                                        label = { Text("Accent HEX (example #45D483)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                Text(if (filipino) "Hugis ng bubble" else "Bubble shape", style = MaterialTheme.typography.titleMedium)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("Circle", "Rounded").forEach { shape ->
                                        TextButton(onClick = {
                                            bubbleShape = shape
                                            preferences.edit().putString("bubble_shape", shape).apply()
                                        }) { Text(if (bubbleShape == shape) "✓ $shape" else shape) }
                                    }
                                }
                                Text((if (filipino) "Laki ng bubble: " else "Bubble size: ") + bubbleSize.toInt() + " dp")
                                Slider(
                                    value = bubbleSize,
                                    onValueChange = {
                                        bubbleSize = it
                                        preferences.edit().putFloat("bubble_size", it).apply()
                                    },
                                    valueRange = 48f..76f
                                )
                                Text(if (filipino) "Ang tema at mga setting ay mase-save kahit i-restart ang app." else "Your theme and bubble settings are saved when you restart the app.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                            }
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, Color(0x665F4A91), RoundedCornerShape(24.dp)),
                            colors = CardDefaults.cardColors(containerColor = Color(0xE61A1530)),
                            shape = RoundedCornerShape(24.dp)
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, Color(0x665F4A91), RoundedCornerShape(24.dp)),
                            colors = CardDefaults.cardColors(containerColor = Color(0xE61A1530)),
                            shape = RoundedCornerShape(24.dp)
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, Color(0x665F4A91), RoundedCornerShape(24.dp)),
                            colors = CardDefaults.cardColors(containerColor = Color(0xE61A1530)),
                            shape = RoundedCornerShape(24.dp)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(if (filipino) "Suriin ang posisyon" else "Analyze a chess position", style = MaterialTheme.typography.titleLarge)
                                Text(
                                    if (filipino) "Ilagay ang FEN ng posisyon para suriin ito ng Stockfish." else "Paste a FEN position to get a real Stockfish analysis. This is a manual position input, not live board detection.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                OutlinedTextField(
                                    value = positionFen,
                                    onValueChange = { positionFen = it },
                                    label = { Text("FEN position") },
                                    minLines = 2,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        val fields = positionFen.trim().split(Regex("\\s+"))
                                        val boardRanks = fields.firstOrNull()?.split("/")
                                        val validBoard = boardRanks?.size == 8 && boardRanks.all { rank ->
                                            var squares = 0
                                            rank.forEach { ch ->
                                                if (ch in '1'..'8') squares += ch.digitToInt()
                                                else if (ch in "pnbrqkPNBRQK") squares++
                                                else squares = -100
                                            }
                                            squares == 8
                                        }
                                        val validSide = fields.getOrNull(1) in listOf("w", "b")
                                        val validRights = fields.getOrNull(2)?.let { it == "-" || it.all { ch -> ch in "KQkq" } } == true
                                        if (fields.size != 6 || !validBoard || !validSide || !validRights) {
                                            positionAnalysisStatus = "Invalid FEN. Check the board rows, side to move, castling rights, and all six fields."
                                        } else {
                                            positionAnalysisBusy = true
                                            positionAnalysisStatus = "Stockfish 19 is analyzing this position..."
                                            lifecycleScope.launch {
                                                try {
                                                    val report = Stockfish19Engine(applicationContext).analyze(positionFen.trim(), depth = 14)
                                                    val line = report.variations.firstOrNull()
                                                    val evaluation = line?.mateIn?.let { "Mate in $it" }
                                                        ?: line?.scoreCentipawns?.let { "Evaluation: " + String.format(Locale.US, "%.2f", it / 100.0) }
                                                        ?: "Evaluation unavailable"
                                                    positionAnalysisStatus = if (report.completed) {
                                                        "Best Move: " + report.bestMoveUci +
                                                            "\\n" + evaluation +
                                                            "\\nDepth: " + report.depth +
                                                            "\\nNodes: " + report.nodes +
                                                            "\\nLine: " + (line?.uciMoves?.joinToString(" ") ?: "Not available")
                                                    } else report.diagnostics.joinToString("\\n")
                                                } catch (error: Exception) {
                                                    positionAnalysisStatus = "Analysis failed: " + (error.message ?: error.javaClass.simpleName)
                                                } finally {
                                                    positionAnalysisBusy = false
                                                }
                                            }
                                        }
                                    },
                                    enabled = !positionAnalysisBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (positionAnalysisBusy) "Analyzing position..." else "Analyze with Stockfish")
                                }
                                Text(positionAnalysisStatus, style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, Color(0x665F4A91), RoundedCornerShape(24.dp)),
                            colors = CardDefaults.cardColors(containerColor = Color(0xE61A1530)),
                            shape = RoundedCornerShape(24.dp)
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
        // Refresh permission status only. Granting overlay permission must never
        // launch the bubble automatically; the user starts it with Start Analyze.
        overlayAllowed.value = Settings.canDrawOverlays(this)
    }
}
