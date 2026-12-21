package com.gambitpulse.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.lifecycle.lifecycleScope
import com.gambitpulse.core.engine.Stockfish19Engine
import com.gambitpulse.core.engine.MIN_ANALYSIS_DEPTH
import com.gambitpulse.core.engine.MAX_ANALYSIS_DEPTH
import kotlinx.coroutines.launch
import java.util.Locale

private data class ChessApp(val packageName: String, val label: String)
private val Violet = Color(0xFFB58AFF)
private val Cyan = Color(0xFF55E7FF)
private val Muted = Color(0xFFB8B2D0)
private data class AssistantMode(val name: String, val subtitle: String, val icon: String, val hex: String) {
    val color: Color get() = Color(android.graphics.Color.parseColor(hex))
}
private val AssistantModes = listOf(
    AssistantMode("Crazy", "(Risky & Unpredictable)", "♛", "#FF2E93"),
    AssistantMode("Aggressive", "(Attacking & Direct)", "⚔", "#FF3B30"),
    AssistantMode("Trapper", "(Tactical Traps)", "⊕", "#FF9F0A"),
    AssistantMode("Defensive", "(Solid & Safe)", "⬟", "#00D4FF"),
    AssistantMode("Positional", "(Long-Term Play)", "❧", "#30D158"),
    AssistantMode("Counterattacker", "(Strike Back)", "⇄", "#9D4EDD"),
    AssistantMode("Endgame Specialist", "(Endgame Technique)", "♜", "#FFD60A")
)
private fun assistantMode(name: String) = AssistantModes.firstOrNull { it.name == name } ?: AssistantModes[0]

class MainActivity : ComponentActivity() {
    private lateinit var screenCaptureLauncher: ActivityResultLauncher<Intent>
    private var pendingCapturePackage: String? = null
    private var installedChessApps: List<ChessApp> = emptyList()
    private val stockfishBusy = mutableStateOf(false)
    private val stockfishStatus = mutableStateOf("Stockfish 19 is ready.")
    private val supported = listOf("com.chess" to "Chess.com", "org.lichess.mobile" to "Lichess")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screenCaptureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val requestedPackage = pendingCapturePackage
            pendingCapturePackage = null
            val consentData = result.data
            if (result.resultCode == Activity.RESULT_OK && consentData != null && requestedPackage != null) {
                launchChessApp(requestedPackage, installedChessApps, result.resultCode, consentData)
            } else {
                stockfishStatus.value = "Screen capture permission was not granted. No capture started."
            }
        }
        val apps = supported.mapNotNull { (pkg, _) ->
            try {
                val info = packageManager.getApplicationInfo(pkg, 0)
                ChessApp(pkg, packageManager.getApplicationLabel(info).toString())
            } catch (_: PackageManager.NameNotFoundException) { null }
        }
        installedChessApps = apps
        val prefs = getSharedPreferences("gambitpulse_settings", MODE_PRIVATE)
        val savedDepth = prefs.getFloat("engine_depth", MAX_ANALYSIS_DEPTH.toFloat())
        val migratedDepth = savedDepth.coerceIn(MIN_ANALYSIS_DEPTH.toFloat(), MAX_ANALYSIS_DEPTH.toFloat())
        if (savedDepth != migratedDepth) prefs.edit().putFloat("engine_depth", migratedDepth).apply()
        setContent {
            var theme by remember { mutableStateOf(prefs.getString("theme", "Neon") ?: "Neon") }
            var customAccent by remember { mutableStateOf(prefs.getString("custom_accent_hex", "#B58AFF") ?: "#B58AFF") }
            var page by remember { mutableStateOf("Home") }
            var selectedApp by remember { mutableStateOf(prefs.getString("selected_chess_app", null)) }
            var showTheme by remember { mutableStateOf(false) }
            var askOverlay by remember { mutableStateOf(false) }
            var depth by remember { mutableFloatStateOf(migratedDepth) }
            var arrows by remember { mutableStateOf(prefs.getBoolean("show_arrows", true)) }
            var evaluation by remember { mutableStateOf(prefs.getBoolean("show_evaluation", true)) }
            var explain by remember { mutableStateOf(prefs.getBoolean("explain_moves", true)) }
            var customColors by remember { mutableStateOf(prefs.getBoolean("custom_colors", false)) }
            var boardStyle by remember { mutableStateOf(prefs.getString("board_style", "Modern") ?: "Modern") }
            var pieceStyle by remember { mutableStateOf(prefs.getString("piece_style", "Classic") ?: "Classic") }
            var bubbleStyle by remember { mutableStateOf(prefs.getString("bubble_style", "Glass") ?: "Glass") }
            var language by remember { mutableStateOf(prefs.getString("language", "en") ?: "en") }
            var selectedMode by remember { mutableStateOf(prefs.getString("assistant_mode", "Crazy") ?: "Crazy") }
            var move by remember { mutableIntStateOf(0) }
            var explanationOpen by remember { mutableStateOf(true) }
            val accent = remember(theme, customAccent, customColors) {
                val hex = if (customColors) customAccent else when (theme) {
                    "Neon" -> "#B58AFF"; "Dark" -> "#9A91B8"; "Light" -> "#8C83D8"
                    "Ocean" -> "#55DDF5"; "Galaxy" -> "#B58AFF"; "Custom" -> customAccent
                    else -> "#B58AFF"
                }
                try { Color(android.graphics.Color.parseColor(hex)) } catch (_: Exception) { Violet }
            }
            MaterialTheme(colorScheme = darkColorScheme(primary = accent, secondary = Cyan, background = Color(0xFF090817), surface = Color(0xFF17132B), onSurface = Color.White)) {
                Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF090817), Color(0xFF17102B), Color(0xFF080D1A))))) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (page) {
                        "Home" -> HomePage(
                            apps, selectedApp, stockfishStatus.value, stockfishBusy.value,
                            { selectedApp = it; prefs.edit().putString("selected_chess_app", it).apply() },
                            {
                                if (selectedApp == null) page = "Chess Engines"
                                else if (!Settings.canDrawOverlays(this@MainActivity)) askOverlay = true
                                else requestScreenCapture(selectedApp!!)
                            },
                            { page = it }, { showTheme = true },
                            { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        )
                        "Analysis" -> AnalysisPage(accent, depth.toInt().coerceIn(MIN_ANALYSIS_DEPTH, MAX_ANALYSIS_DEPTH), arrows, evaluation, explain, boardStyle, pieceStyle, move, explanationOpen, selectedMode, customColors, { explanationOpen = !explanationOpen }, { page = "Home" }, { move = (move - 1 + 5) % 5 }, { move = (move + 1) % 5 })
                        "Settings" -> SettingsPage(
                            theme, { showTheme = true }, depth, { depth = it.coerceIn(MIN_ANALYSIS_DEPTH.toFloat(), MAX_ANALYSIS_DEPTH.toFloat()); prefs.edit().putFloat("engine_depth", depth).apply() },
                            arrows, { arrows = it; prefs.edit().putBoolean("show_arrows", it).apply() },
                            evaluation, { evaluation = it; prefs.edit().putBoolean("show_evaluation", it).apply() },
                            explain, { explain = it; prefs.edit().putBoolean("explain_moves", it).apply() },
                            customColors, { customColors = it; prefs.edit().putBoolean("custom_colors", it).apply() },
                            boardStyle, { boardStyle = it; prefs.edit().putString("board_style", it).apply() },
                            pieceStyle, { pieceStyle = it; prefs.edit().putString("piece_style", it).apply() },
                            bubbleStyle, { bubbleStyle = it; prefs.edit().putString("bubble_style", it).apply() },
                            language, { language = it; prefs.edit().putString("language", it).apply() },
                            selectedMode, { selectedMode = it; prefs.edit().putString("assistant_mode", it).apply() },
                            { page = "Home" }
                        )
                        "Chess Engines" -> EnginesPage(apps, selectedApp, { selectedApp = it; prefs.edit().putString("selected_chess_app", it).apply() }, stockfishStatus.value, stockfishBusy.value, language, { testEngine(depth.toInt()) }, { page = "Home" })
                        "Themes & Style" -> FeaturePage("Themes & Style", "Choose your neon palette, board appearance, piece style and glow effects.", "✦", { showTheme = true }, { page = "Home" })
                        "Saved" -> FeaturePage("Saved Analysis", "Your saved positions and important moves will appear here.", "▣", null, { page = "Home" })
                        "Premium" -> FeaturePage("ChessPulse Premium", "Unlock deeper analysis, richer themes and more ways to study your games.", "♛", null, { page = "Home" })
                        else -> FeaturePage("About ChessPulse", "Your AI Chess Assistant\\nVersion 2.4.0\\nPowered by Stockfish 19.", "♞", null, { page = "Home" })
                    }
                    }
                    if (page in listOf("Home", "Analysis", "Saved", "Premium")) BottomTabs(page) { page = it }
                }
                if (showTheme) ThemePicker(theme, accent, { theme = it }, { customAccent = it; theme = "Custom" }, {
                    prefs.edit().putString("theme", theme).putString("custom_accent_hex", customAccent).apply()
                    showTheme = false
                }, { showTheme = false })
                if (askOverlay) AlertDialog(
                    onDismissRequest = { askOverlay = false },
                    title = { Text("Allow floating bubble?") },
                    text = { Text("ChessPulse needs permission to appear over your chess app. Android Settings will open only if you choose Allow.") },
                    confirmButton = { TextButton(onClick = {
                        askOverlay = false
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
                    }) { Text("Allow") } },
                    dismissButton = { TextButton(onClick = { askOverlay = false }) { Text("Not now") } }
                )
            }
        }
    }

    private fun requestScreenCapture(pkg: String) {
        pendingCapturePackage = pkg
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
        screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
    }

    private fun launchChessApp(pkg: String, apps: List<ChessApp>, resultCode: Int, resultData: Intent) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            stockfishStatus.value = "The selected chess app is no longer installed."
            return
        }
        val label = apps.firstOrNull { it.packageName == pkg }?.label ?: "Chess app"
        startForegroundService(Intent(this, ScreenCaptureService::class.java).apply {
            putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
            putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, resultData)
        })
        startService(Intent(this, FloatingBubbleService::class.java).apply {
            action = FloatingBubbleService.ACTION_START_ANALYSIS
            putExtra(FloatingBubbleService.EXTRA_CHESS_APP_LABEL, label)
        })
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    }

    private fun testEngine(depth: Int) {
        stockfishBusy.value = true
        stockfishStatus.value = "Starting Stockfish 19..."
        lifecycleScope.launch {
            try {
                val report = Stockfish19Engine(applicationContext).analyze(depth = depth, maxTimeMs = if (depth >= 9) 5_000L else null)
                val line = report.variations.firstOrNull()
                val score = line?.mateIn?.let { "Mate in " + it }
                    ?: line?.scoreCentipawns?.let { String.format(Locale.US, "%.2f", it / 100.0) }
                    ?: "Unavailable"
                stockfishStatus.value = if (report.completed && report.bestMoveUci != null) {
                    report.engineName + "\nBest move: " + report.bestMoveUci +
                        "\nDepth: " + report.depth + "\nEvaluation: " + score +
                        "\nNodes: " + report.nodes
                } else report.diagnostics.joinToString("\n")
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    startService(Intent(this@MainActivity, FloatingBubbleService::class.java).apply {
                        action = FloatingBubbleService.ACTION_ENGINE_RESULT
                        putExtra(FloatingBubbleService.EXTRA_BEST_MOVE, report.bestMoveUci ?: "")
                        putExtra(FloatingBubbleService.EXTRA_ENGINE_DETAIL,
                            "Stockfish 19 • Depth ${report.depth} • Eval $score • Nodes ${report.nodes}")
                        putExtra(FloatingBubbleService.EXTRA_ENGINE_SUCCESS, report.completed)
                    })
                }
            } catch (e: Exception) {
                val message = e.message ?: e.javaClass.simpleName
                stockfishStatus.value = "Stockfish test failed: $message"
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    startService(Intent(this@MainActivity, FloatingBubbleService::class.java).apply {
                        action = FloatingBubbleService.ACTION_ENGINE_RESULT
                        putExtra(FloatingBubbleService.EXTRA_BEST_MOVE, "")
                        putExtra(FloatingBubbleService.EXTRA_ENGINE_DETAIL, message)
                        putExtra(FloatingBubbleService.EXTRA_ENGINE_SUCCESS, false)
                    })
                }
            } finally {
                stockfishBusy.value = false
            }
        }
    }
}

@Composable
private fun HomePage(apps: List<ChessApp>, selected: String?, status: String, busy: Boolean, selectApp: (String) -> Unit, start: () -> Unit, navigate: (String) -> Unit, customize: () -> Unit, openAccessibilitySettings: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(15.dp)).background(Brush.linearGradient(listOf(Color(0xFF9B65FF), Color(0xFF3C226C)))), contentAlignment = Alignment.Center) { Text("♞", fontSize = 30.sp, color = Color.White) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) { Text("ChessPulse", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold); Text("Your AI Chess Assistant", color = Muted, fontSize = 12.sp) }
            TextButton(onClick = { navigate("Settings") }) { Text("⚙", color = Violet, fontSize = 25.sp) }
        }
        Glass(Modifier.fillMaxWidth(), Color(0xFF9B73FF)) {
            Row(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF38215F), Color(0xFF1B1936), Color(0xFF10283A)))).padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("ANALYZE YOUR GAME", color = Color(0xFFD7C4FF), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                    Text("Analyze Your Game", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    Text("Get the best moves, explanations and more!", color = Muted, fontSize = 12.sp)
                    Button(onClick = start, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8653E8)), shape = RoundedCornerShape(13.dp)) { Text("Start Analysis  →") }
                }
                Text("♚", fontSize = 72.sp, color = Color(0xFFC4A8FF))
            }
        }
        Text("YOUR WORKSPACE", color = Color(0xFF9D91C0), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        MenuRow("♜", "Chess Engines", "Stockfish 19 • Chess app support") { navigate("Chess Engines") }
        MenuRow("▣", "Board Reading Access", "Enable ChessPulse move and piece reading", openAccessibilitySettings)
        MenuRow("✦", "Themes & Style", "Customize colors, board and effects", customize)
        MenuRow("⚙", "Settings", "Analysis, appearance and floating bubble") { navigate("Settings") }
        MenuRow("ⓘ", "About", "ChessPulse • Version 2.4.0") { navigate("About") }
        Glass(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Stockfish 19", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); Text(if (busy) "RUNNING" else "READY", color = Cyan, fontSize = 10.sp) }
                Text(status, color = Muted, fontSize = 11.sp)
                Text("Automatic screen-board detection is still under development.", color = Color(0xFF9289A8), fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun AnalysisPage(accent: Color, depth: Int, arrows: Boolean, showEvaluation: Boolean, explainMoves: Boolean, boardStyle: String, pieceStyle: String, move: Int, expanded: Boolean, selectedMode: String, customColors: Boolean, toggle: () -> Unit, back: () -> Unit, prev: () -> Unit, next: () -> Unit) {
    val mode = assistantMode(selectedMode)
    val moveAccent = if (customColors) mode.color else accent
    var playing by remember { mutableStateOf(false) }
    var speed by remember { mutableIntStateOf(1) }
    LaunchedEffect(playing, speed) {
        while (playing) {
            kotlinx.coroutines.delay(1200L / speed)
            next()
        }
    }
    val moves = listOf("Nf3", "d4", "Bb5", "O-O", "Re1")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(15.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text("‹", color = Violet, fontSize = 30.sp, modifier = Modifier.clickable { back() }); Text("Analysis", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(start = 10.dp)); Text("♛", color = Color(0xFFFFD36B), fontSize = 25.sp) }
        if (showEvaluation) Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) { Stat("+0.32", "EVALUATION", Modifier.weight(1f)); Stat("${depth}/${MAX_ANALYSIS_DEPTH}", "DEPTH", Modifier.weight(1f)); Stat("8.3M", "NODES", Modifier.weight(1f)) }
        Glass(Modifier.fillMaxWidth(), accent) {
            Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("♞", color = Cyan, fontSize = 30.sp)
                Column(Modifier.weight(1f).padding(start = 10.dp)) { Text("BEST MOVE", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold); Text(moves[move], color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                Text("TOP LINE", color = Cyan, fontSize = 10.sp)
            }
        }
        Board(arrows, boardStyle, pieceStyle, move, moveAccent)
        if (explainMoves) Glass(Modifier.fillMaxWidth()) {
            Column(Modifier.clickable { toggle() }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("☼", color = Color(0xFFFFD36B), fontSize = 22.sp); Text("Explanation", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 8.dp)); Text(if (expanded) "⌃" else "⌄", color = Muted) }
                if (expanded) Text(listOf(
                    "Nf3 controls the center and prepares to castle.",
                    "d4 claims central space and opens lines for the bishops.",
                    "Bb5 develops with tempo and adds pressure to the knight.",
                    "Castling secures the king and connects the rooks.",
                    "Re1 supports the central e-file and prepares further development."
                )[move], color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
        Glass(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                Text("⏮", color = Muted, fontSize = 22.sp, modifier = Modifier.clickable { playing = false; prev() })
                Text("◀", color = Muted, fontSize = 18.sp, modifier = Modifier.clickable { playing = false; prev() })
                Box(Modifier.size(50.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF9D68FF), Color(0xFF5838B8)))).clickable { playing = !playing }, contentAlignment = Alignment.Center) { Text(if (playing) "Ⅱ" else "▶", color = Color.White, fontSize = 20.sp) }
                Text("▶", color = Muted, fontSize = 18.sp, modifier = Modifier.clickable { playing = false; next() })
                Text("⏭", color = Muted, fontSize = 22.sp, modifier = Modifier.clickable { playing = false; next() })
                Text("${speed}x", color = Cyan, fontSize = 12.sp, modifier = Modifier.clickable { speed = if (speed == 1) 2 else if (speed == 2) 3 else 1 })
            }
        }
        Text("Sample analysis preview • Live board connection is not active yet.", color = Color(0xFF827A9A), fontSize = 9.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun Board(showArrow: Boolean, boardStyle: String, pieceStyle: String, moveIndex: Int, arrowColor: Color) {
    val board = listOf(
        listOf("♜","♞","♝","♛","♚","♝","♞","♜"), List(8){"♟"}, List(8){""}, List(8){""},
        List(8){""}, List(8){""}, List(8){"♙"}, listOf("♖","♘","♗","♕","♔","♗","♘","♖")
    )
    // Sample preview coordinates; live engine coordinates belong to the live-board integration.
    val pair = when (moveIndex) {
        0 -> 52 to 36 // e2-e4
        1 -> 62 to 45 // Ng1-f3, L-shaped knight move
        2 -> 61 to 25 // Bf1-b5, diagonal bishop move
        3 -> 60 to 62 // king-side castle preview
        else -> 60 to 52
    }
    val fromRow = pair.first / 8
    val fromCol = pair.first % 8
    val toRow = pair.second / 8
    val toCol = pair.second % 8
    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)).border(1.dp, arrowColor.copy(alpha = .75f), RoundedCornerShape(10.dp))) {
        Column(Modifier.fillMaxSize()) {
            board.forEachIndexed { r, row -> Row(Modifier.weight(1f)) {
                row.forEachIndexed { col, piece ->
                    val isFrom = r == fromRow && col == fromCol
                    val isTo = r == toRow && col == toCol
                    Box(Modifier.weight(1f).fillMaxHeight().background(
                        if (boardStyle == "Modern") { if ((r+col)%2==0) Color(0xFFD7C9EE) else Color(0xFF765D9D) }
                        else { if ((r+col)%2==0) Color(0xFFE8DCC4) else Color(0xFF8A9B72) }
                    ), contentAlignment = Alignment.Center) {
                        if (piece.isNotEmpty()) Text(piece, fontSize = if (pieceStyle == "Modern") 23.sp else 26.sp, color = if (r < 2) Color(0xFF211A32) else Color.White)
                        if (showArrow && (isFrom || isTo)) Canvas(Modifier.fillMaxSize()) {
                            drawRect(arrowColor.copy(alpha = if (isFrom) .28f else .20f))
                            drawRect(arrowColor.copy(alpha = .95f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.2.dp.toPx()))
                        }
                    }
                }
            } }
        }
        if (showArrow) Canvas(Modifier.fillMaxSize()) {
            val cellW = size.width / 8f
            val cellH = size.height / 8f
            val a = androidx.compose.ui.geometry.Offset((fromCol + .5f) * cellW, (fromRow + .5f) * cellH)
            val b = androidx.compose.ui.geometry.Offset((toCol + .5f) * cellW, (toRow + .5f) * cellH)
            val dx = b.x - a.x
            val dy = b.y - a.y
            val length = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
            val ux = dx / length
            val uy = dy / length
            val start = androidx.compose.ui.geometry.Offset(a.x + ux * cellW * .18f, a.y + uy * cellH * .18f)
            val tip = androidx.compose.ui.geometry.Offset(b.x - ux * cellW * .22f, b.y - uy * cellH * .22f)
            drawLine(arrowColor.copy(alpha = .22f), start, tip, strokeWidth = 9.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(arrowColor, start, tip, strokeWidth = 2.6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            val angle = kotlin.math.atan2(tip.y - start.y, tip.x - start.x)
            val head = 10.dp.toPx()
            val path = Path().apply {
                moveTo(tip.x, tip.y)
                lineTo(tip.x - head * kotlin.math.cos(angle - .48f), tip.y - head * kotlin.math.sin(angle - .48f))
                lineTo(tip.x - head * kotlin.math.cos(angle + .48f), tip.y - head * kotlin.math.sin(angle + .48f))
                close()
            }
            drawPath(path, arrowColor)
        }
    }
}

@Composable
private fun SettingsPage(theme: String, openThemes: () -> Unit, depth: Float, setDepth:(Float)->Unit, arrows:Boolean, setArrows:(Boolean)->Unit, eval:Boolean, setEval:(Boolean)->Unit, explain:Boolean, setExplain:(Boolean)->Unit, custom:Boolean, setCustom:(Boolean)->Unit, board:String, setBoard:(String)->Unit, pieces:String, setPieces:(String)->Unit, bubble:String, setBubble:(String)->Unit, language:String, setLanguage:(String)->Unit, selectedMode:String, setSelectedMode:(String)->Unit, back:()->Unit) {
    val fil = language == "fil"
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(17.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
        Heading(if (fil) "Mga Setting" else "Settings", back)
        Group(if (fil) "ITSURA" else "APPEARANCE") {
            ValueRow(if (fil) "Wika" else "Language", if (language == "fil") "Filipino  ⌄" else "English  ⌄") { setLanguage(if (language == "fil") "en" else "fil") }
            ValueRow(if (fil) "Tema" else "Theme", theme, openThemes)
            ValueRow(if (fil) "Estilo ng Board" else "Board Style", board+"  ⌄") { setBoard(if(board=="Modern") "Classic" else "Modern") }
            ValueRow(if (fil) "Estilo ng Piyesa" else "Piece Style", pieces+"  ⌄") { setPieces(if(pieces=="Classic") "Modern" else "Classic") }
            SwitchRow(if (fil) "Sariling Kulay" else "Custom Colors", custom, setCustom)
            Text("ASSISTANT PLAYSTYLE", color = Color(0xFFB9A5E8), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            Text("Choose how the assistant approaches positions. The selected neon theme colors the board move overlay and bubble.", color = Muted, fontSize = 11.sp)
            AssistantModePicker(selectedMode, setSelectedMode)
        }
        Group(if (fil) "PAGSUSURI" else "ANALYSIS") {
            val selectedDepth = depth.toInt().coerceIn(MIN_ANALYSIS_DEPTH, MAX_ANALYSIS_DEPTH)
            val estimatedStrength = 1345 + ((selectedDepth - 1) * (3500 - 1345) / (MAX_ANALYSIS_DEPTH - MIN_ANALYSIS_DEPTH))
            Text((if (fil) "Lalim ng Engine • " else "Stockfish Depth • ") + selectedDepth + "/18", color = Color.White, fontWeight = FontWeight.SemiBold)
            Slider(
                value = selectedDepth.toFloat(),
                onValueChange = { setDepth(it.toInt().coerceIn(MIN_ANALYSIS_DEPTH, MAX_ANALYSIS_DEPTH).toFloat()) },
                valueRange = MIN_ANALYSIS_DEPTH.toFloat()..MAX_ANALYSIS_DEPTH.toFloat(),
                steps = MAX_ANALYSIS_DEPTH - MIN_ANALYSIS_DEPTH - 1
            )
            Text(
                if (selectedDepth <= 8) {
                    if (fil) "Mabilis • inuuna ang bilis | Tinatayang target: $estimatedStrength Elo" else "Instant mode • speed priority | Approx. target: $estimatedStrength Elo"
                } else {
                    if (fil) "Mas malalim na pagsusuri • hanggang 5 segundo | Tinatayang target: $estimatedStrength Elo" else "Deeper analysis • up to 5 seconds | Approx. target: $estimatedStrength Elo"
                },
                color = Muted,
                fontSize = 11.sp
            )
            Text(
                if (fil) "Paalala: tantiya lamang ang Elo; hindi opisyal na rating ng engine." else "Note: Elo is only a rough estimate, not an official engine rating.",
                color = Muted,
                fontSize = 10.sp
            )
            SwitchRow(if (fil) "Ipakita ang mga Arrow" else "Show Arrows", arrows, setArrows)
            SwitchRow(if (fil) "Ipakita ang Evaluation" else "Show Evaluation", eval, setEval)
            SwitchRow(if (fil) "Ipaliwanag ang mga Galaw" else "Explain Moves", explain, setExplain)
        }
        Group(if (fil) "LUMULUTANG NA BUBBLE" else "FLOATING BUBBLE") {
            ValueRow(if (fil) "Estilo ng Bubble" else "Bubble Style", bubble+"  ⌄") { setBubble(if(bubble=="Glass") "Compact" else "Glass") }
            Text("Glass overlay preview. Live board data will be connected in a later part.", color = Muted, fontSize = 11.sp)
        }
    }
}


@Composable
private fun AssistantModePicker(selected: String, onSelect: (String) -> Unit) {
    AssistantModes.chunked(2).forEach { rowModes ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            rowModes.forEach { mode ->
                val chosen = selected == mode.name
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF11101F))
                        .border(if (chosen) 1.8.dp else 1.dp, if (chosen) mode.color else Color(0xFF3A3450), RoundedCornerShape(14.dp))
                        .clickable { onSelect(mode.name) }.padding(9.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(mode.icon, color = mode.color, fontSize = 20.sp)
                        Text(mode.name, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
                    }
                    Text(mode.subtitle, color = Muted, fontSize = 9.sp, minLines = 1)
                    Canvas(Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(7.dp))) {
                        val cell = size.width / 4f
                        for (r in 0..3) for (col in 0..3) {
                            drawRect(if ((r + col) % 2 == 0) Color(0xFFB6A5C8) else Color(0xFF4A3D60),
                                androidx.compose.ui.geometry.Offset(col * cell, r * cell),
                                androidx.compose.ui.geometry.Size(cell, cell))
                        }
                        val from = androidx.compose.ui.geometry.Offset(cell * .5f, cell * 2.5f)
                        val to = androidx.compose.ui.geometry.Offset(cell * 2.5f, cell * 1.5f)
                        drawRect(mode.color.copy(alpha = .30f), androidx.compose.ui.geometry.Offset(0f, cell * 2f), androidx.compose.ui.geometry.Size(cell, cell))
                        drawRect(mode.color.copy(alpha = .23f), androidx.compose.ui.geometry.Offset(cell * 2f, cell), androidx.compose.ui.geometry.Size(cell, cell))
                        drawRect(mode.color, androidx.compose.ui.geometry.Offset(0f, cell * 2f), androidx.compose.ui.geometry.Size(cell, cell), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                        drawRect(mode.color, androidx.compose.ui.geometry.Offset(cell * 2f, cell), androidx.compose.ui.geometry.Size(cell, cell), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                        drawLine(mode.color.copy(alpha = .28f), from, to, 7.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                        drawLine(mode.color, from, to, 2.2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                    if (chosen) Text("SELECTED ✓", color = mode.color, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (rowModes.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF12101F)).padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("LEGEND", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Text("➜  Best Move Arrow", color = Muted, fontSize = 10.sp)
        Text("▣  From Square (Highlighted)", color = Muted, fontSize = 10.sp)
        Text("▣  To Square (Highlighted)", color = Muted, fontSize = 10.sp)
    }
}

@Composable
private fun EnginesPage(apps:List<ChessApp>, selected:String?, select:(String)->Unit, status:String, busy:Boolean, language:String, test:()->Unit, back:()->Unit) {
    val fil = language == "fil"
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(17.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
        Heading(if (fil) "Mga Chess Engine" else "Chess Engines", back)
        Group("STOCKFISH 19") {
            Text(if (fil) "Nakakabit ang engine" else "Engine integrated", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(if (fil) "Hindi pa nakakabit ang live board input." else "Live board input is not connected yet.", color = Muted, fontSize = 12.sp)
            Button(onClick = test, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if(busy) { if (fil) "Sinusuri..." else "Analyzing..." } else { if (fil) "Subukan ang Engine" else "Run engine test" }) }
            Text(status, color = Muted, fontSize = 11.sp)
        }
        Group(if (fil) "PILIIN ANG CHESS APP" else "CHOOSE YOUR CHESS APP") {
            if (apps.isEmpty()) Text(if (fil) "I-install ang Chess.com o Lichess." else "Install Chess.com or Lichess.", color = Muted)
            apps.forEach { app -> Row(Modifier.fillMaxWidth().clickable { select(app.packageName) }.padding(vertical=4.dp), verticalAlignment = Alignment.CenterVertically) { Text(app.label, color = Color.White, modifier = Modifier.weight(1f)); RadioButton(selected==app.packageName, { select(app.packageName) }) } }
        }
    }
}

@Composable
private fun FeaturePage(title:String, description:String, icon:String, action:(()->Unit)?, back:()->Unit) {
    Column(Modifier.fillMaxSize().padding(17.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Heading(title, back)
        Group(title) {
            Text(icon, color = Violet, fontSize = 48.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
            Text(description, color = Muted, textAlign = TextAlign.Center)
            if(action!=null) Button(onClick=action, modifier=Modifier.fillMaxWidth()) { Text("Customize Your Theme") }
        }
    }
}

@Composable
private fun ThemePicker(theme:String, accent:Color, select:(String)->Unit, setAccent:(String)->Unit, apply:()->Unit, dismiss:()->Unit) {
    var tab by remember { mutableStateOf("Themes") }
    val swatches = listOf("#B58AFF","#55E7FF","#FF6F9D","#FFD36B","#75E0A5","#7B91FF")
    AlertDialog(
        onDismissRequest=dismiss,
        title={ Text("Customize Your Theme", color=Color.White, fontWeight=FontWeight.Bold) },
        text={
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                    listOf("Themes","Board","Pieces","Effects").forEach { t -> Text(t, color=if(tab==t) Cyan else Muted, fontSize=10.sp, textAlign=TextAlign.Center, modifier=Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if(tab==t) Color(0xFF39275E) else Color(0xFF211B35)).clickable { tab=t }.padding(vertical=9.dp)) }
                }
                if(tab=="Themes") {
                    listOf("Neon","Dark","Light","Ocean","Galaxy").chunked(2).forEach { pair -> Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        pair.forEach { name -> Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).border(1.dp,if(theme==name) accent else Color(0xFF4A4264),RoundedCornerShape(12.dp)).background(Color(0xFF211A39)).clickable { select(name) }.padding(10.dp)) {
                            Box(Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(7.dp)).background(when(name) { "Ocean"->Color(0xFF17617A); "Dark"->Color(0xFF25243B); "Light"->Color(0xFF9B91C9); else->Color(0xFF633AA0) }))
                            Text(name+(if(theme==name) " ✓" else ""), color=Color.White, fontSize=12.sp, modifier=Modifier.padding(top=6.dp))
                        } }
                        if(pair.size==1) Spacer(Modifier.weight(1f))
                    } }
                } else Text(when(tab) { "Board"->"Board style options: Modern and Classic."; "Pieces"->"Piece style options: Classic and Modern."; else->"Neon glow and glass effects follow your accent color." }, color=Muted, fontSize=12.sp)
                Text("ACCENT COLOR", color=Muted, fontSize=10.sp, fontWeight=FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) { swatches.forEach { hex -> val c=Color(android.graphics.Color.parseColor(hex)); Box(Modifier.size(30.dp).clip(CircleShape).background(c).border(if(c==accent) 3.dp else 1.dp,Color.White.copy(alpha=.6f),CircleShape).clickable { setAccent(hex) }) } }
            }
        },
        confirmButton={ Button(onClick=apply, modifier=Modifier.fillMaxWidth()) { Text("Apply Theme") } },
        dismissButton={ TextButton(onClick=dismiss) { Text("Cancel") } },
        containerColor=Color(0xFF17132B)
    )
}

@Composable
private fun BottomTabs(page:String, select:(String)->Unit) {
    NavigationBar(containerColor=Color(0xFF100D20)) {
        listOf("Home","Analysis","Saved","Premium").forEach { item ->
            NavigationBarItem(selected=page==item,onClick={select(item)},icon={Text(when(item){"Home"->"⌂";"Analysis"->"♟";"Saved"->"▣";else->"♛"},fontSize=18.sp)},label={Text(item,fontSize=10.sp)},colors=NavigationBarItemDefaults.colors(selectedIconColor=Cyan,selectedTextColor=Cyan,indicatorColor=Color(0xFF342653),unselectedIconColor=Muted,unselectedTextColor=Muted))
        }
    }
}

@Composable
private fun Glass(modifier:Modifier=Modifier,border:Color=Color(0x665F4A91),content:@Composable ColumnScope.()->Unit) {
    Card(modifier.border(1.dp,border,RoundedCornerShape(21.dp)),shape=RoundedCornerShape(21.dp),colors=CardDefaults.cardColors(containerColor=Color(0xFF19152E)),elevation=CardDefaults.cardElevation(7.dp)) {
        Column(Modifier.background(Brush.horizontalGradient(listOf(Color(0xFF251B40),Color(0xFF17172E),Color(0xFF101C2D)))),content=content)
    }
}
@Composable private fun MenuRow(icon:String,title:String,subtitle:String,onClick:()->Unit) {
    Glass(Modifier.fillMaxWidth()) { Row(Modifier.fillMaxWidth().clickable { onClick() }.padding(13.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF39275A)),contentAlignment=Alignment.Center) { Text(icon,color=Violet,fontSize=20.sp) }
        Column(Modifier.weight(1f).padding(start=11.dp)) { Text(title,color=Color.White,fontSize=14.sp,fontWeight=FontWeight.SemiBold); Text(subtitle,color=Muted,fontSize=10.sp) }
        Text("›",color=Cyan,fontSize=24.sp)
    } }
}
@Composable private fun Stat(value:String,label:String,modifier:Modifier) {
    Glass(modifier) { Column(Modifier.fillMaxWidth().padding(vertical=11.dp,horizontal=4.dp),horizontalAlignment=Alignment.CenterHorizontally) { Text(value,color=Color.White,fontSize=16.sp,fontWeight=FontWeight.Bold); Text(label,color=Muted,fontSize=8.sp,fontWeight=FontWeight.Bold) } }
}
@Composable private fun Heading(title:String,back:()->Unit) {
    Row(verticalAlignment=Alignment.CenterVertically) { Text("‹",color=Violet,fontSize=30.sp,modifier=Modifier.clickable { back() }.padding(end=12.dp)); Text(title,color=Color.White,fontSize=23.sp,fontWeight=FontWeight.Bold) }
}
@Composable private fun Group(title:String,content:@Composable ColumnScope.()->Unit) {
    Glass(Modifier.fillMaxWidth()) { Column(Modifier.fillMaxWidth().padding(15.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) { Text(title,color=Color(0xFFB9A5E8),fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=1.2.sp); content() } }
}
@Composable private fun ValueRow(title:String,value:String,onClick:(()->Unit)?=null) {
    Row(Modifier.fillMaxWidth().then(if(onClick!=null) Modifier.clickable { onClick() } else Modifier).padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically) { Text(title,color=Color.White,fontSize=12.sp,modifier=Modifier.weight(1f)); Text(value,color=Cyan,fontSize=11.sp) }
}
@Composable private fun SwitchRow(title:String,checked:Boolean,onChange:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) { Text(title,color=Color.White,fontSize=12.sp,modifier=Modifier.weight(1f)); Switch(checked=checked,onCheckedChange=onChange) }
}
