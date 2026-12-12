package com.ginting.guitarfx

object NativeEngine {
    init {
        System.loadLibrary("guitarfx")
    }

    external fun start(): Boolean
    external fun stop()
    external fun isRunning(): Boolean
    external fun setParam(id: Int, value: Float)
    external fun getInputLevel(): Float
    external fun getLatencyMs(): Float
    external fun getBufferFrames(): Int
    external fun getSampleRate(): Int
    external fun setBufferMultiplier(multiplier: Int): Int
    external fun getDiagnostics(): String

    // Backing track and recording options (ids in object Ctl)
    external fun setControl(id: Int, value: Float)

    // Backing track
    external fun backingBegin(sampleRate: Int, channels: Int, expectedFrames: Int): Boolean
    external fun backingAppend(data: ShortArray, count: Int): Boolean
    external fun backingEnd(): Float
    external fun setPlaying(play: Boolean)
    external fun isPlaying(): Boolean
    external fun seekBacking(sec: Float)
    external fun getBackingPosition(): Float

    // Recording
    external fun recordStart(): Int
    external fun recordStop()
    external fun isRecording(): Boolean
    external fun recordRead(buf: ShortArray, maxFrames: Int): Int
    external fun getRecordDropped(): Int
}
