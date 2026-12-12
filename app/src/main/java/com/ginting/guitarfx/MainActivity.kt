package com.ginting.guitarfx

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlin.math.log10
import kotlin.math.max

// Parameter ids. Must match enum Param in Effects.h.
object P {
    const val IN_GAIN = 0
    const val MASTER = 1
    const val GATE_ON = 2
    const val GATE_THR = 3
    const val DRIVE_ON = 4
    const val DRIVE_AMT = 5
    const val DRIVE_TONE = 6
    const val DRIVE_LEVEL = 7
    const val EQ_ON = 8
    const val EQ_BASS = 9
    const val EQ_MID = 10
    const val EQ_TREBLE = 11
    const val DELAY_ON = 12
    const val DELAY_TIME = 13
    const val DELAY_FB = 14
    const val DELAY_MIX = 15
    const val REVERB_ON = 16
    const val REVERB_SIZE = 17
    const val REVERB_MIX = 18
    const val COUNT = 19
}

val DEFAULTS: List<Float> = listOf(
    1f, 1f,
    0f, -60f,
    0f, 0.5f, 0.5f, 0.3f,
    0f, 0f, 0f, 0f,
    0f, 350f, 0.35f, 0.3f,
    0f, 0.5f, 0.25f
)

private val Cyan = Color(0xFF18C8FF)
val CardBg = Color(0xFF151824)
private val ToneFlowColors = darkColorScheme(
    primary = Cyan,
    onPrimary = Color(0xFF00212C),
    secondary = Color(0xFF3D7BFF),
    background = Color(0xFF0B0C12),
    onBackground = Color(0xFFE8EAF2),
    surface = Color(0xFF0B0C12),
    onSurface = Color(0xFFE8EAF2),
    surfaceVariant = Color(0xFF2A2F44),
    onSurfaceVariant = Color(0xFFB9BFD3),
    error = Color(0xFFFF5C5C)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            MaterialTheme(colorScheme = ToneFlowColors) {
                Surface(modifier = Modifier.fillMaxSize()) { MainScreen() }
            }
        }
    }
}

@Composable
fun MainScreen() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val params = remember {
        mutableStateListOf<Float>().apply { addAll(PresetStore.loadCurrent(ctx) ?: DEFAULTS) }
    }
    var running by remember { mutableStateOf(NativeEngine.isRunning()) }
    var status by remember {
        mutableStateOf(if (NativeEngine.isRunning()) "Running" else "Stopped")
    }
    var latency by remember { mutableStateOf(-1f) }
    var level by remember { mutableStateOf(0f) }
    var showDiag by remember { mutableStateOf(false) }
    var diag by remember { mutableStateOf("") }
    var dirty by remember { mutableStateOf(0) }

    val setP: (Int, Float) -> Unit = { id, v ->
        params[id] = v
        NativeEngine.setParam(id, v)
        dirty++
    }

    // Push the saved knob positions to the engine once when the screen opens.
    LaunchedEffect(Unit) {
        for (i in 0 until P.COUNT) NativeEngine.setParam(i, params[i])
    }

    // Save the knob positions shortly after the last change.
    LaunchedEffect(dirty) {
        if (dirty > 0) {
            delay(600)
            PresetStore.saveCurrent(ctx, params.toList())
        }
    }

    fun hasMic(): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun startEngine() {
        ContextCompat.startForegroundService(ctx, Intent(ctx, AudioService::class.java))
        if (NativeEngine.start()) {
            running = true
            status = "Running"
        } else {
            ctx.stopService(Intent(ctx, AudioService::class.java))
            running = false
            status = "Failed to open audio streams"
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        if (hasMic()) startEngine() else status = "Microphone permission denied"
    }

    LaunchedEffect(running, showDiag) {
        var tick = 0
        while (running) {
            if (!NativeEngine.isRunning()) {
                running = false
                status = "Stopped"
                break
            }
            val peak = NativeEngine.getInputLevel()
            val db = if (peak > 0.0001f) 20f * log10(peak) else -90f
            val shown = ((db + 60f) / 60f).coerceIn(0f, 1f)
            level = max(shown, level * 0.85f)
            if (tick % 6 == 0) {
                latency = NativeEngine.getLatencyMs()
                if (showDiag) diag = NativeEngine.getDiagnostics()
            }
            tick++
            delay(80)
        }
        level = 0f
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AppTitle()

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(onClick = {
                    if (running) {
                        NativeEngine.stop()
                        ctx.stopService(Intent(ctx, AudioService::class.java))
                        running = false
                        status = "Stopped"
                    } else {
                        val needed = mutableListOf<String>()
                        if (!hasMic()) needed.add(Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(
                                ctx, Manifest.permission.POST_NOTIFICATIONS
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            needed.add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        if (needed.isEmpty()) startEngine()
                        else permLauncher.launch(needed.toTypedArray())
                    }
                }) { Text(if (running) "Stop" else "Start") }

                Column {
                    Text(status, fontSize = 13.sp)
                    if (running) {
                        Text(
                            if (latency > 0f) "Latency ~${"%.0f".format(latency)} ms" else "Latency n/a",
                            fontSize = 13.sp
                        )
                    }
                }
            }

            Text("Input level (keep it out of the red)", fontSize = 12.sp)
            LevelMeter(level)

            PresetPanel(
                current = params,
                onApplyMap = { over ->
                    for (i in 2 until P.COUNT) setP(i, over[i] ?: DEFAULTS[i])
                },
                onApplyValues = { values ->
                    for (i in 2 until P.COUNT) setP(i, values[i])
                }
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CardBg)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Input / Output", style = MaterialTheme.typography.titleMedium)
                    Knob("Input gain", P.IN_GAIN, params, setP, 0f, 4f, "", 2)
                    Knob("Master volume", P.MASTER, params, setP, 0f, 2f, "", 2)
                }
            }

            BackingCard(running = running)

            FxCard("Noise Gate", P.GATE_ON, params, setP) {
                Knob("Threshold", P.GATE_THR, params, setP, -80f, -20f, " dB", 0)
            }

            FxCard("Overdrive", P.DRIVE_ON, params, setP) {
                Knob("Drive", P.DRIVE_AMT, params, setP, 0f, 1f, "", 2)
                Knob("Tone", P.DRIVE_TONE, params, setP, 0f, 1f, "", 2)
                Knob("Level", P.DRIVE_LEVEL, params, setP, 0f, 1f, "", 2)
            }

            FxCard("EQ", P.EQ_ON, params, setP) {
                Knob("Bass", P.EQ_BASS, params, setP, -12f, 12f, " dB", 1)
                Knob("Mid", P.EQ_MID, params, setP, -12f, 12f, " dB", 1)
                Knob("Treble", P.EQ_TREBLE, params, setP, -12f, 12f, " dB", 1)
            }

            FxCard("Delay", P.DELAY_ON, params, setP) {
                Knob("Time", P.DELAY_TIME, params, setP, 40f, 1000f, " ms", 0)
                Knob("Feedback", P.DELAY_FB, params, setP, 0f, 0.88f, "", 2)
                Knob("Mix", P.DELAY_MIX, params, setP, 0f, 1f, "", 2)
                TapTempo { ms -> setP(P.DELAY_TIME, ms.coerceIn(40f, 1000f)) }
            }

            FxCard("Reverb", P.REVERB_ON, params, setP) {
                Knob("Size", P.REVERB_SIZE, params, setP, 0f, 1f, "", 2)
                Knob("Mix", P.REVERB_MIX, params, setP, 0f, 1f, "", 2)
            }

            OutlinedButton(onClick = { showDiag = !showDiag }) {
                Text(if (showDiag) "Hide audio diagnostics" else "Show audio diagnostics")
            }
            if (showDiag) {
                if (running) {
                    Text("Output buffer size (x burst):", fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (m in listOf(1, 2, 3, 4)) {
                            OutlinedButton(onClick = { NativeEngine.setBufferMultiplier(m) }) {
                                Text("${m}x")
                            }
                        }
                    }
                    Text("Crackling? Use a larger value.", fontSize = 12.sp)
                }
                Text(
                    if (diag.isEmpty()) "Press Start to see diagnostics." else diag,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            }
        }
        Text(
            "toneFLOW by A.Ginting",
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        )
    }
}

@Composable
fun AppTitle() {
    Text(
        buildAnnotatedString {
            withStyle(
                SpanStyle(
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    fontStyle = FontStyle.Italic
                )
            ) { append("tone") }
            withStyle(
                SpanStyle(
                    color = Cyan,
                    fontWeight = FontWeight.ExtraBold,
                    fontStyle = FontStyle.Italic
                )
            ) { append("FLOW") }
        },
        fontSize = 30.sp
    )
}

@Composable
fun LevelMeter(level: Float) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val bar = if (level > 0.95f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Box(
        Modifier
            .fillMaxWidth()
            .height(10.dp)
            .background(track)
    ) {
        Box(
            Modifier
                .fillMaxWidth(level.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(bar)
        )
    }
}

@Composable
fun FxCard(
    title: String,
    onId: Int,
    params: List<Float>,
    set: (Int, Float) -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val on = params[onId] > 0.5f
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CardBg)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                Switch(checked = on, onCheckedChange = { set(onId, if (it) 1f else 0f) })
            }
            Column(Modifier.alpha(if (on) 1f else 0.45f)) { content() }
        }
    }
}

@Composable
fun Knob(
    label: String,
    id: Int,
    params: List<Float>,
    set: (Int, Float) -> Unit,
    min: Float,
    max: Float,
    unit: String,
    decimals: Int
) {
    val shown = String.format("%.${decimals}f", params[id])
    Text("$label: $shown$unit", fontSize = 13.sp)
    Slider(
        value = params[id],
        onValueChange = { set(id, it) },
        valueRange = min..max
    )
}
