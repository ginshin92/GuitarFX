package com.ginting.guitarfx

object NativeEngine {
    init {
        System.loadLibrary("guitarfx")
    }

    external fun start(): Boolean
    external fun stop()
    external fun setParam(id: Int, value: Float)
    external fun getInputLevel(): Float
    external fun getLatencyMs(): Float
    external fun getBufferFrames(): Int
    external fun getSampleRate(): Int
    external fun setBufferMultiplier(multiplier: Int): Int
    external fun getDiagnostics(): String
}
