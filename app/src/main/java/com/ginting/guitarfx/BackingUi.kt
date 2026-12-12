package com.ginting.guitarfx

import android.content.ContentValues
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

// Control ids. Must match enum Ctl in AudioEngine.h.
object Ctl {
    const val BACK_VOL = 0
    const val REC_OFFSET_MS = 1
    const val REC_BACKING = 2
}

class LoadResult(val seconds: Float, val error: String?)

// Decodes a song (MP3, M4A, WAV, ...) with Android's built-in decoder and hands the PCM to the engine.
object BackingLoader {
    private const val MAX_US = 15L * 60L * 1_000_000L

    fun load(ctx: Context, uri: Uri): LoadResult {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(ctx, uri, null)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) return LoadResult(0f, "No audio found in this file")
            val hasDuration = format.containsKey(MediaFormat.KEY_DURATION)
            if (hasDuration && format.getLong(MediaFormat.KEY_DURATION) > MAX_US) {
                return LoadResult(0f, "Song is longer than 15 minutes")
            }
            extractor.selectTrack(trackIndex)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return LoadResult(0f, "Unknown audio type")
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(format, null, null, 0)
            c.start()

            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            val expectedFrames =
                if (hasDuration) (format.getLong(MediaFormat.KEY_DURATION) * sampleRate / 1_000_000L).toInt() else 0

            var begun = false
            var tmp = ShortArray(0)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var failed: String? = null

            while (!outputDone && failed == null) {
                if (!inputDone) {
                    val ii = c.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val ib = c.getInputBuffer(ii)
                        val n = if (ib != null) extractor.readSampleData(ib, 0) else -1
                        if (n < 0) {
                            c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(ii, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val oi = c.dequeueOutputBuffer(info, 10_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = c.outputFormat
                    sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    floatPcm = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (oi >= 0) {
                    if (info.size > 0) {
                        val ob = c.getOutputBuffer(oi)
                        if (ob != null) {
                            if (!begun) {
                                if (!NativeEngine.backingBegin(sampleRate, channels, expectedFrames)) {
                                    failed = "Unsupported audio format"
                                }
                                begun = true
                            }
                            if (failed == null) {
                                ob.position(info.offset)
                                ob.limit(info.offset + info.size)
                                ob.order(ByteOrder.nativeOrder())
                                val count: Int
                                if (floatPcm) {
                                    val fb = ob.asFloatBuffer()
                                    count = fb.remaining()
                                    if (tmp.size < count) tmp = ShortArray(count)
                                    for (k in 0 until count) {
                                        val v = fb.get().coerceIn(-1f, 1f)
                                        tmp[k] = (v * 32767f).toInt().toShort()
                                    }
                                } else {
                                    val sb = ob.asShortBuffer()
                                    count = sb.remaining()
                                    if (tmp.size < count) tmp = ShortArray(count)
                                    sb.get(tmp, 0, count)
                                }
                                if (!NativeEngine.backingAppend(tmp, count)) {
                                    failed = "Song is too long or memory is low"
                                }
                            }
                        }
                    }
                    c.releaseOutputBuffer(oi, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                }
            }

            if (failed != null) return LoadResult(0f, failed)
            val seconds = NativeEngine.backingEnd()
            return if (seconds > 0f) LoadResult(seconds, null)
            else LoadResult(0f, "Could not read any audio from this file")
        } catch (e: Exception) {
            return LoadResult(0f, "Could not open this file")
        } finally {
            try { codec?.stop() } catch (e: Exception) { }
            try { codec?.release() } catch (e: Exception) { }
            extractor.release()
        }
    }
}

// Writes the recording coming from the engine into a 16-bit stereo WAV file.
class WavRecorder(val file: File) {
    @Volatile var done = false
    @Volatile var frames = 0L
    @Volatile var sampleRate = 48000
    @Volatile private var stopRequested = false

    fun start(): Boolean {
        val sr = NativeEngine.recordStart()
        if (sr <= 0) return false
        sampleRate = sr
        val t = Thread {
            try {
                RandomAccessFile(file, "rw").use { raf ->
                    raf.setLength(0)
                    raf.write(header(sr, 0L))
                    val buf = ShortArray(4096 * 2)
                    val bytes = ByteArray(buf.size * 2)
                    var emptyAfterStop = 0
                    while (true) {
                        val n = NativeEngine.recordRead(buf, 4096)
                        if (n > 0) {
                            var o = 0
                            for (k in 0 until n * 2) {
                                val v = buf[k].toInt()
                                bytes[o++] = (v and 0xFF).toByte()
                                bytes[o++] = ((v shr 8) and 0xFF).toByte()
                            }
                            raf.write(bytes, 0, n * 4)
                            frames = frames + n
                            emptyAfterStop = 0
                        } else {
                            if (stopRequested || !NativeEngine.isRecording()) {
                                emptyAfterStop++
                                if (emptyAfterStop >= 3) break
                            }
                            Thread.sleep(20)
                        }
                    }
                    raf.seek(0)
                    raf.write(header(sr, frames))
                }
            } catch (e: Exception) {
                // keep whatever was written
            }
            done = true
        }
        t.start()
        return true
    }

    fun requestStop() {
        NativeEngine.recordStop()
        stopRequested = true
    }

    fun seconds(): Float = frames.toFloat() / sampleRate.toFloat()

    private fun header(sr: Int, frameCount: Long): ByteArray {
        val dataBytes = frameCount * 4L
        val b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray())
        b.putInt((36L + dataBytes).toInt())
        b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray())
        b.putInt(16)
        b.putShort(1.toShort())            // PCM
        b.putShort(2.toShort())            // stereo
        b.putInt(sr)
        b.putInt(sr * 4)
        b.putShort(4.toShort())            // block align
        b.putShort(16.toShort())           // bits per sample
        b.put("data".toByteArray())
        b.putInt(dataBytes.toInt())
        return b.array()
    }
}

private fun formatTime(sec: Float): String {
    val s = sec.toInt()
    return "%d:%02d".format(s / 60, s % 60)
}

private fun queryName(ctx: Context, uri: Uri): String {
    var name = "Backing track"
    try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) name = c.getString(i) ?: name
            }
        }
    } catch (e: Exception) {
        // keep the default name
    }
    return name
}

private fun newRecordingFile(ctx: Context): File {
    val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: ctx.filesDir
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    return File(dir, "toneFLOW_$stamp.wav")
}

private fun saveToMusic(ctx: Context, file: File): String {
    if (Build.VERSION.SDK_INT < 29) {
        return "Saving to the Music folder needs Android 10 or newer."
    }
    return try {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Music/toneFLOW")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            "Could not create the file"
        } else {
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            "Saved to Music/toneFLOW"
        }
    } catch (e: Exception) {
        "Could not save the file"
    }
}

@Composable
fun BackingCard(running: Boolean) {
    val ctx = LocalContext.current
    var songName by remember { mutableStateOf("") }
    var duration by remember { mutableStateOf(0f) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var playing by remember { mutableStateOf(false) }
    var pos by remember { mutableStateOf(0f) }
    var seeking by remember { mutableStateOf(false) }
    var backVol by remember { mutableStateOf(0.8f) }
    var recWithBacking by remember { mutableStateOf(true) }
    var offsetMs by remember { mutableStateOf(30f) }
    var recorder by remember { mutableStateOf<WavRecorder?>(null) }
    var recording by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var recSeconds by remember { mutableStateOf(0f) }
    var lastFile by remember { mutableStateOf<File?>(null) }
    var message by remember { mutableStateOf("") }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var previewing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        NativeEngine.setControl(Ctl.BACK_VOL, backVol)
        NativeEngine.setControl(Ctl.REC_OFFSET_MS, offsetMs)
        NativeEngine.setControl(Ctl.REC_BACKING, if (recWithBacking) 1f else 0f)
    }

    LaunchedEffect(Unit) {
        while (true) {
            if (!seeking) pos = NativeEngine.getBackingPosition()
            playing = NativeEngine.isPlaying()
            recording = NativeEngine.isRecording()
            val r = recorder
            if (r != null) {
                recSeconds = r.seconds()
                if (r.done) {
                    lastFile = r.file
                    recorder = null
                    saving = false
                    message = "Recording ready. Play it to check the sync, then save it."
                }
            }
            delay(100)
        }
    }

    DisposableEffect(Unit) {
        onDispose { player?.release() }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            NativeEngine.setPlaying(false)
            loading = true
            error = ""
            songName = queryName(ctx, uri)
            Thread {
                val res = BackingLoader.load(ctx, uri)
                if (res.error != null) {
                    error = res.error
                    duration = 0f
                } else {
                    duration = res.seconds
                    pos = 0f
                }
                loading = false
            }.start()
        }
    }

    fun togglePreview() {
        val f = lastFile ?: return
        if (previewing) {
            player?.release()
            player = null
            previewing = false
            return
        }
        try {
            player?.release()
            val mp = MediaPlayer()
            mp.setDataSource(f.absolutePath)
            mp.setOnCompletionListener { previewing = false }
            mp.prepare()
            mp.start()
            player = mp
            previewing = true
        } catch (e: Exception) {
            message = "Could not play the recording"
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CardBg)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Backing track and recording", style = MaterialTheme.typography.titleMedium)
            Text(
                "The backing track is mixed after the effects, so it is never processed by them. Use headphones.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("audio/*")) },
                    enabled = !loading && !recording
                ) { Text(if (duration > 0f) "Change song" else "Pick song") }
                Text(
                    when {
                        loading -> "Loading…"
                        error.isNotEmpty() -> error
                        duration > 0f -> "$songName (${formatTime(duration)})"
                        else -> "No song loaded"
                    },
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    enabled = running && duration > 0f && !loading,
                    onClick = {
                        val next = !playing
                        NativeEngine.setPlaying(next)
                        playing = next
                    }
                ) { Text(if (playing) "Pause" else "Play") }
                Text(
                    if (running) "${formatTime(pos)} / ${formatTime(duration)}" else "Press Start first",
                    fontSize = 13.sp
                )
            }

            val range = max(duration, 0.1f)
            Slider(
                value = pos.coerceIn(0f, range),
                onValueChange = {
                    pos = it
                    seeking = true
                },
                onValueChangeFinished = {
                    NativeEngine.seekBacking(pos)
                    seeking = false
                },
                valueRange = 0f..range,
                enabled = duration > 0f
            )

            Text("Backing volume: ${(backVol * 100f).roundToInt()}%", fontSize = 13.sp)
            Slider(
                value = backVol,
                onValueChange = {
                    backVol = it
                    NativeEngine.setControl(Ctl.BACK_VOL, it)
                },
                valueRange = 0f..1.2f
            )

            Text("Recording", style = MaterialTheme.typography.titleSmall)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Switch(
                    checked = recWithBacking,
                    onCheckedChange = {
                        recWithBacking = it
                        NativeEngine.setControl(Ctl.REC_BACKING, if (it) 1f else 0f)
                    }
                )
                Text("Include the backing track", fontSize = 13.sp)
            }

            Text("Sync offset: ${offsetMs.roundToInt()} ms", fontSize = 13.sp)
            Slider(
                value = offsetMs,
                onValueChange = {
                    offsetMs = it
                    NativeEngine.setControl(Ctl.REC_OFFSET_MS, it)
                },
                valueRange = 0f..200f
            )
            Text(
                "Your guitar reaches the recording slightly after the backing track. If the guitar sounds late in the recording, raise the offset. If it sounds early, lower it.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    enabled = running && !saving,
                    onClick = {
                        if (recording) {
                            recorder?.requestStop()
                            saving = true
                        } else {
                            val r = WavRecorder(newRecordingFile(ctx))
                            if (r.start()) {
                                recorder = r
                                recording = true
                                lastFile = null
                                message = ""
                            } else {
                                message = "Could not start recording"
                            }
                        }
                    }
                ) { Text(if (recording) "Stop recording" else "Record") }
                if (recording) Text("● ${formatTime(recSeconds)}", fontSize = 13.sp)
                if (saving) Text("Saving…", fontSize = 13.sp)
            }

            val f = lastFile
            if (f != null && !recording && !saving) {
                Text(f.name, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { togglePreview() }) {
                        Text(if (previewing) "Stop" else "Play recording")
                    }
                    OutlinedButton(onClick = { message = saveToMusic(ctx, f) }) {
                        Text("Save to Music")
                    }
                }
            }
            if (message.isNotEmpty()) {
                Text(message, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
