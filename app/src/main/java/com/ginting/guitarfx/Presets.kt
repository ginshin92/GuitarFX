package com.ginting.guitarfx

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

data class BuiltInPreset(val name: String, val info: String, val values: Map<Int, Float>)
data class UserPreset(val name: String, val values: List<Float>)

private fun preset(name: String, info: String, vararg v: Pair<Int, Float>) =
    BuiltInPreset(name, info, mapOf(*v))

// Style presets are starting points inspired by the general sound of each style.
// They are not exact copies of any recording. Adjust Input gain and the knobs to your guitar.
object BuiltIns {
    val basic = listOf(
        preset(
            "Clean", "Clear clean tone for soft verses.",
            P.EQ_ON to 1f, P.EQ_BASS to 1f, P.EQ_TREBLE to 2f,
            P.REVERB_ON to 1f, P.REVERB_SIZE to 0.35f, P.REVERB_MIX to 0.12f
        ),
        preset(
            "Warm Crunch", "Light breakup for rhythm playing.",
            P.GATE_ON to 1f, P.GATE_THR to -55f,
            P.DRIVE_ON to 1f, P.DRIVE_AMT to 0.35f, P.DRIVE_TONE to 0.5f, P.DRIVE_LEVEL to 0.35f,
            P.EQ_ON to 1f, P.EQ_BASS to 2f, P.EQ_MID to 1f, P.EQ_TREBLE to 1f,
            P.REVERB_ON to 1f, P.REVERB_SIZE to 0.35f, P.REVERB_MIX to 0.15f
        ),
        preset(
            "Rock Rhythm", "Tight, heavier rhythm tone.",
            P.GATE_ON to 1f, P.GATE_THR to -50f,
            P.DRIVE_ON to 1f, P.DRIVE_AMT to 0.6f, P.DRIVE_TONE to 0.55f, P.DRIVE_LEVEL to 0.35f,
            P.EQ_ON to 1f, P.EQ_BASS to 2f, P.EQ_MID to -1f, P.EQ_TREBLE to 2f,
            P.REVERB_ON to 1f, P.REVERB_SIZE to 0.3f, P.REVERB_MIX to 0.1f
        ),
        preset(
            "Lead Solo", "Singing lead with delay and reverb.",
            P.GATE_ON to 1f, P.GATE_THR to -50f,
            P.DRIVE_ON to 1f, P.DRIVE_AMT to 0.8f, P.DRIVE_TONE to 0.6f, P.DRIVE_LEVEL to 0.4f,
            P.EQ_ON to 1f, P.EQ_MID to 3f, P.EQ_TREBLE to 2f,
            P.DELAY_ON to 1f, P.DELAY_TIME to 380f, P.DELAY_FB to 0.35f, P.DELAY_MIX to 0.25f,
            P.REVERB_ON to 1f, P.REVERB_SIZE to 0.5f, P.REVERB_MIX to 0.2f
        )
    )

    val worship = listOf(
        preset(
            "Hillsong Style: Clean Arpeggio",
            "Bright clean with dotted delay and wide reverb. Use Tap tempo to match the song.",
            P.EQ_ON to 1f, P.EQ_TREBLE to 3f,
            P.DELAY_ON to 1f, P.DELAY_TIME to 375f, P.DELAY_FB to 0.4f, P.DELAY_MIX to 0.3f,
            P.REVERB_ON to 1f, P.REVERB_SIZE to 0.65f, P.REVERB_MIX to 0.3f
        ),
        preset(
            "Hillsong Style: Ambient Lead",
            "Soft drive, long repeats and big space for melody lines.",
            P.GATE_ON to 1f, P.GATE_THR to -55f,
            P.DRIVE_ON to 1f, P.DRIVE_AMT to 0.4f, P.DRIVE_TONE to 0.5f, P.DRIVE_LEVEL to 0.35f,
            P.EQ_ON to 1f, P.EQ_MID to 2f, P.EQ_TREBLE to 1f,
            P.DELAY_ON to 1f, P.DELAY_TIME to 375f, P.DELAY_FB to 0.45f, P.DELAY_MIX to 0.35f,
            P.REVERB_ON to 1f, P.REVERB_SIZE to 0.8f, P.REVERB_MIX to 0.35f
        ),
        preset(
            "Hillsong Style: Driven Chorus",
            "Medium drive with a touch of delay for big chorus parts.",
            P.GATE_ON to 1f, P.GATE_THR to -50f,
            P.DRIVE_ON to 1f, P.DRIVE_AMT to 0.55f, P.DRIVE_TONE to 0.55f, P.DRIVE_LEVEL to 0.35f,
            P.EQ_ON to 1f, P.EQ_BASS to 2f, P.EQ_MID to 1f, P.EQ_TREBLE to 2f,
            P.DELAY_ON to 1f, P.DELAY_TIME to 375f, P.DELAY_FB to 0.3f, P.DELAY_MIX to 0.2f,
            P.REVERB_ON to 1f, P.REVERB_SIZE to 0.55f, P.REVERB_MIX to 0.2f
        ),
        preset(
            "JPCC Style: Clean Pop",
            "Bright, polished clean for modern pop worship.",
            P.EQ_ON to 1f, P.EQ_BASS to 1f, P.EQ_TREBLE to 3f,
            P.DELAY_ON to 1f, P.DELAY_TIME to 300f, P.DELAY_FB to 0.25f, P.DELAY_MIX to 0.15f,
            P.REVERB_ON to 1f, P.REVERB_SIZE to 0.45f, P.REVERB_MIX to 0.2f
        ),
        preset(
            "JPCC Style: Crunch Rhythm",
            "Gentle crunch for steady rhythm under vocals.",
            P.GATE_ON to 1f, P.GATE_THR to -55f,
            P.DRIVE_ON to 1f, P.DRIVE_AMT to 0.4f, P.DRIVE_TONE to 0.6f, P.DRIVE_LEVEL to 0.35f,
            P.EQ_ON to 1f, P.EQ_BASS to 1f, P.EQ_MID to 1f, P.EQ_TREBLE to 2f,
            P.REVERB_ON to 1f, P.REVERB_SIZE to 0.4f, P.REVERB_MIX to 0.15f
        ),
        preset(
            "Bethel Style: Soaking Swell",
            "Lots of delay and reverb for long ambient swells.",
            P.EQ_ON to 1f, P.EQ_BASS to 1f, P.EQ_TREBLE to 2f,
            P.DELAY_ON to 1f, P.DELAY_TIME to 500f, P.DELAY_FB to 0.55f, P.DELAY_MIX to 0.4f,
            P.REVERB_ON to 1f, P.REVERB_SIZE to 0.9f, P.REVERB_MIX to 0.5f
        ),
        preset(
            "Elevation Style: Big Drive",
            "Fuller, louder drive for energetic songs.",
            P.GATE_ON to 1f, P.GATE_THR to -50f,
            P.DRIVE_ON to 1f, P.DRIVE_AMT to 0.7f, P.DRIVE_TONE to 0.6f, P.DRIVE_LEVEL to 0.35f,
            P.EQ_ON to 1f, P.EQ_BASS to 2f, P.EQ_TREBLE to 2f,
            P.DELAY_ON to 1f, P.DELAY_TIME to 375f, P.DELAY_FB to 0.3f, P.DELAY_MIX to 0.2f,
            P.REVERB_ON to 1f, P.REVERB_SIZE to 0.6f, P.REVERB_MIX to 0.25f
        )
    )
}

// Saves the current knob positions and the user's own presets on the phone.
object PresetStore {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("toneflow", Context.MODE_PRIVATE)

    fun loadCurrent(ctx: Context): List<Float>? {
        val s = prefs(ctx).getString("current", null) ?: return null
        val parts = s.split(",")
        if (parts.size != P.COUNT) return null
        return try {
            parts.map { it.toFloat() }
        } catch (e: NumberFormatException) {
            null
        }
    }

    fun saveCurrent(ctx: Context, values: List<Float>) {
        prefs(ctx).edit().putString("current", values.joinToString(",")).apply()
    }

    fun loadUser(ctx: Context): List<UserPreset> {
        val out = mutableListOf<UserPreset>()
        val s = prefs(ctx).getString("user_presets", null) ?: return out
        try {
            val arr = JSONArray(s)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val v = o.getJSONArray("v")
                if (v.length() != P.COUNT) continue
                out.add(UserPreset(o.getString("n"), List(P.COUNT) { v.getDouble(it).toFloat() }))
            }
        } catch (e: Exception) {
            // ignore corrupt data
        }
        return out
    }

    fun saveUser(ctx: Context, list: List<UserPreset>) {
        val arr = JSONArray()
        for (p in list) {
            val o = JSONObject()
            o.put("n", p.name)
            val v = JSONArray()
            for (x in p.values) v.put(x.toDouble())
            o.put("v", v)
            arr.put(o)
        }
        prefs(ctx).edit().putString("user_presets", arr.toString()).apply()
    }
}

@Composable
private fun BuiltInRow(label: String, list: List<BuiltInPreset>, onPick: (BuiltInPreset) -> Unit) {
    Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        for (p in list) {
            OutlinedButton(onClick = { onPick(p) }) { Text(p.name) }
        }
    }
}

@Composable
fun PresetPanel(
    current: List<Float>,
    onApplyMap: (Map<Int, Float>) -> Unit,
    onApplyValues: (List<Float>) -> Unit
) {
    val ctx = LocalContext.current
    var userPresets by remember { mutableStateOf(PresetStore.loadUser(ctx)) }
    var info by remember { mutableStateOf("") }
    var showSave by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var editMode by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Presets", style = MaterialTheme.typography.titleSmall)

        BuiltInRow("Basic", BuiltIns.basic) {
            onApplyMap(it.values)
            info = it.info
        }
        BuiltInRow("Worship styles", BuiltIns.worship) {
            onApplyMap(it.values)
            info = it.info
        }

        Text("My presets", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = {
                newName = ""
                showSave = true
            }) { Text("+ Save current") }

            for (p in userPresets) {
                OutlinedButton(onClick = {
                    if (editMode) {
                        userPresets = userPresets.filter { it !== p }
                        PresetStore.saveUser(ctx, userPresets)
                    } else {
                        onApplyValues(p.values)
                        info = "Loaded ${p.name}"
                    }
                }) { Text(if (editMode) "✕ ${p.name}" else p.name) }
            }

            if (userPresets.isNotEmpty()) {
                TextButton(onClick = { editMode = !editMode }) {
                    Text(if (editMode) "Done" else "Delete…")
                }
            }
        }

        if (info.isNotEmpty()) {
            Text(info, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (showSave) {
        AlertDialog(
            onDismissRequest = { showSave = false },
            title = { Text("Save preset") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it.take(30) },
                    singleLine = true,
                    label = { Text("Name") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val n = newName.trim()
                    if (n.isNotEmpty()) {
                        userPresets = userPresets.filter { it.name != n } + UserPreset(n, current.toList())
                        PresetStore.saveUser(ctx, userPresets)
                        info = "Saved $n"
                    }
                    showSave = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showSave = false }) { Text("Cancel") }
            }
        )
    }
}

// Tap the button on the beat; sets the delay time from the tempo.
@Composable
fun TapTempo(onDelayMs: (Float) -> Unit) {
    var bpm by remember { mutableStateOf(0f) }
    var factor by remember { mutableStateOf(0.75f) }
    val taps = remember { mutableListOf<Long>() }

    fun applyDelay() {
        if (bpm > 0f) onDelayMs(60000f / bpm * factor)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedButton(onClick = {
            val now = System.currentTimeMillis()
            if (taps.isNotEmpty() && now - taps.last() > 2000L) taps.clear()
            taps.add(now)
            if (taps.size > 6) taps.removeAt(0)
            if (taps.size >= 2) {
                val avg = (taps.last() - taps.first()).toFloat() / (taps.size - 1)
                bpm = 60000f / avg
                applyDelay()
            }
        }) { Text("Tap tempo") }
        Text(
            if (bpm > 0f) "${bpm.roundToInt()} BPM" else "Tap 2+ times",
            fontSize = 13.sp
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { factor = 1f; applyDelay() }) { Text("1/4") }
        OutlinedButton(onClick = { factor = 0.75f; applyDelay() }) { Text("Dotted 1/8") }
        OutlinedButton(onClick = { factor = 0.5f; applyDelay() }) { Text("1/8") }
    }
    val noteName = when (factor) {
        1f -> "1/4"
        0.5f -> "1/8"
        else -> "dotted 1/8"
    }
    Text(
        "Delay = $noteName note",
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
