package com.ginting.guitarfx

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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

// Presets only override what they list; everything else goes back to default.
// Input gain and master volume are left alone.
val PRESETS: List<Pair<String, Map<Int, Float>>> = listOf(
    "Clean" to mapOf(
        P.EQ_ON to 1f, P.EQ_BASS to 2f, P.EQ_TREBLE to 2f,
        P.REVERB_ON to 1f, P.REVERB_SIZE to 0.4f, P.REVERB_MIX to 0.15f
    ),
    "Crunch" to mapOf(
        P.GATE_ON to 1f, P.GATE_THR to -55f,
        P.DRIVE_ON to 1f, P.DRIVE_AMT to 0.45f, P.DRIVE_TONE to 0.55f, P.DRIVE_LEVEL to 0.35f,
        P.EQ_ON to 1f, P.EQ_BASS to 2f, P.EQ_MID to 1f, P.EQ_TREBLE to 1f,
        P.REVERB_ON to 1f, P.REVERB_SIZE to 0.35f, P.REVERB_MIX to 0.15f
    ),
    "Lead" to mapOf(
        P.GATE_ON to 1f, P.GATE_THR to -50f,
        P.DRIVE_ON to 1f, P.DRIVE_AMT to 0.8f, P.DRIVE_TONE to 0.6f, P.DRIVE_LEVEL to 0.4f,
        P.EQ_ON to 1f, P.EQ_MID to 3f, P.EQ_TREBLE to 2f,
        P.DELAY_ON to 1f, P.DELAY_TIME to 380f, P.DELAY_FB to 0.35f, P.DELAY_MIX to 0.25f,
        P.REVERB_ON to 1f, P.REVERB_SIZE to 0.5f, P.REVERB_MIX to 0.2f
    ),
    "Ambient" to mapOf(
        P.EQ_ON to 1f, P.EQ_BASS to 1f, P.EQ_TREBLE to 3f,
        P.DELAY_ON to 1f, P.DELAY_TIME to 500f, P.DELAY_FB to 0.5f, P.DELAY_MIX to 0.4f,
        P.REVERB_ON to 1f, P.REVERB_SIZE to 0.85f, P.REVERB_MIX to 0.45f
    )
)

private val Cyan = Color(0xFF18C8FF)
private val CardBg = Color(0xFF151824)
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

    override fun onStop() {
        super.onStop()
        NativeEngine.stop()
    }
}

@Composable
fun MainScreen() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val params = remember { mutableStateListOf<Float>().apply { addAll(DEFAULTS) } }
    var running by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Stopped") }
    var latency by remember { mutableStateOf(-1f) }
    var level by remember { mutableStateOf(0f) }
    var showDiag by remember { mutableStateOf(false) }
    var diag by remember { mutableStateOf("") }

    val setP: (Int, Float) -> Unit = { id, v ->
        params[id] = v
        NativeEngine.setParam(id, v)
    }

    // Push the UI state to the engine once when the screen opens.
    LaunchedEffect(Unit) {
        for (i in 0 until P.COUNT) NativeEngine.setParam(i, params[i])
    }

    fun startEngine() {
        if (NativeEngine.start()) {
            running = true
            status = "Running"
        } else {
            running = false
            status = "Failed to open audio streams"
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startEngine() else status = "Microphone permission denied"
    }

    LaunchedEffect(running, showDiag) {
        var tick = 0
        while (running) {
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
                    running = false
                    status = "Stopped"
                } else {
                    val has = ContextCompat.checkSelfPermission(
                        ctx, Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (has) startEngine() else permLauncher.launch(Manifest.permission.RECORD_AUDIO)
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

        Text("Presets", style = MaterialTheme.typography.titleSmall)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for ((name, over) in PRESETS) {
                OutlinedButton(onClick = {
                    for (i in 2 until P.COUNT) setP(i, over[i] ?: DEFAULTS[i])
                }) { Text(name) }
            }
        }

        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardBg)) {
            Column(Modifier.padding(16.dp)) {
                Text("Input / Output", style = MaterialTheme.typography.titleMedium)
                Knob("Input gain", P.IN_GAIN, params, setP, 0f, 4f, "", 2)
                Knob("Master volume", P.MASTER, params, setP, 0f, 2f, "", 2)
            }
        }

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
            withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.ExtraBold, fontStyle = FontStyle.Italic)) {
                append("tone")
            }
            withStyle(SpanStyle(color = Cyan, fontWeight = FontWeight.ExtraBold, fontStyle = FontStyle.Italic)) {
                append("FLOW")
            }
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
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardBg)) {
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
