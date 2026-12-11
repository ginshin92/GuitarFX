package com.ginting.guitarfx

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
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
    var running by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Stopped") }
    var gain by remember { mutableStateOf(1f) }
    var latency by remember { mutableStateOf(-1f) }
    var buffer by remember { mutableStateOf(0) }
    var rate by remember { mutableStateOf(0) }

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

    LaunchedEffect(running) {
        while (running) {
            latency = NativeEngine.getLatencyMs()
            buffer = NativeEngine.getBufferFrames()
            rate = NativeEngine.getSampleRate()
            delay(500)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("GuitarFX", style = MaterialTheme.typography.headlineMedium)
        Text("Use wired headphones or a USB audio interface. Bluetooth adds a lot of delay.")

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

        Text("Status: $status")

        Text("Input gain: ${"%.2f".format(gain)}")
        Slider(
            value = gain,
            onValueChange = { gain = it; NativeEngine.setGain(it) },
            valueRange = 0f..2f
        )

        if (running) {
            Text(
                if (latency > 0f) "Estimated latency: ${"%.1f".format(latency)} ms"
                else "Estimated latency: not available on this device"
            )
            Text("Buffer: $buffer frames @ $rate Hz")
        }
    }
}
