#include <jni.h>
#include <algorithm>
#include <string>
#include <vector>
#include "AudioEngine.h"

static AudioEngine gEngine;

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_ginting_guitarfx_NativeEngine_start(JNIEnv *, jobject) {
    return gEngine.start() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ginting_guitarfx_NativeEngine_stop(JNIEnv *, jobject) {
    gEngine.stop();
}

JNIEXPORT jboolean JNICALL
Java_com_ginting_guitarfx_NativeEngine_isRunning(JNIEnv *, jobject) {
    return gEngine.isRunning() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ginting_guitarfx_NativeEngine_setParam(JNIEnv *, jobject, jint id, jfloat v) {
    gEngine.setParam(id, v);
}

JNIEXPORT jfloat JNICALL
Java_com_ginting_guitarfx_NativeEngine_getInputLevel(JNIEnv *, jobject) {
    return gEngine.getInputLevel();
}

JNIEXPORT jfloat JNICALL
Java_com_ginting_guitarfx_NativeEngine_getLatencyMs(JNIEnv *, jobject) {
    return gEngine.getLatencyMs();
}

JNIEXPORT jint JNICALL
Java_com_ginting_guitarfx_NativeEngine_getBufferFrames(JNIEnv *, jobject) {
    return gEngine.getBufferFrames();
}

JNIEXPORT jint JNICALL
Java_com_ginting_guitarfx_NativeEngine_getSampleRate(JNIEnv *, jobject) {
    return gEngine.getSampleRate();
}

JNIEXPORT jint JNICALL
Java_com_ginting_guitarfx_NativeEngine_setBufferMultiplier(JNIEnv *, jobject, jint m) {
    return gEngine.setBufferMultiplier(m);
}

JNIEXPORT jstring JNICALL
Java_com_ginting_guitarfx_NativeEngine_getDiagnostics(JNIEnv *env, jobject) {
    std::string s = gEngine.getDiagnostics();
    return env->NewStringUTF(s.c_str());
}


JNIEXPORT void JNICALL
Java_com_ginting_guitarfx_NativeEngine_setControl(JNIEnv *, jobject, jint id, jfloat v) {
    gEngine.setControl(id, v);
}

JNIEXPORT jboolean JNICALL
Java_com_ginting_guitarfx_NativeEngine_backingBegin(JNIEnv *, jobject, jint sampleRate,
                                                    jint channels, jint expectedFrames) {
    return gEngine.backingBegin(sampleRate, channels, expectedFrames) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ginting_guitarfx_NativeEngine_backingAppend(JNIEnv *env, jobject, jshortArray arr,
                                                     jint count) {
    jshort *p = env->GetShortArrayElements(arr, nullptr);
    if (!p) return JNI_FALSE;
    const bool ok = gEngine.backingAppend(reinterpret_cast<const int16_t *>(p), count);
    env->ReleaseShortArrayElements(arr, p, JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jfloat JNICALL
Java_com_ginting_guitarfx_NativeEngine_backingEnd(JNIEnv *, jobject) {
    return gEngine.backingEnd();
}

JNIEXPORT void JNICALL
Java_com_ginting_guitarfx_NativeEngine_setPlaying(JNIEnv *, jobject, jboolean play) {
    gEngine.setPlaying(play == JNI_TRUE);
}

JNIEXPORT jboolean JNICALL
Java_com_ginting_guitarfx_NativeEngine_isPlaying(JNIEnv *, jobject) {
    return gEngine.isPlaying() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ginting_guitarfx_NativeEngine_seekBacking(JNIEnv *, jobject, jfloat sec) {
    gEngine.seekBacking(sec);
}

JNIEXPORT jfloat JNICALL
Java_com_ginting_guitarfx_NativeEngine_getBackingPosition(JNIEnv *, jobject) {
    return gEngine.getBackingPosition();
}

JNIEXPORT jint JNICALL
Java_com_ginting_guitarfx_NativeEngine_recordStart(JNIEnv *, jobject) {
    return gEngine.recordStart();
}

JNIEXPORT void JNICALL
Java_com_ginting_guitarfx_NativeEngine_recordStop(JNIEnv *, jobject) {
    gEngine.recordStop();
}

JNIEXPORT jboolean JNICALL
Java_com_ginting_guitarfx_NativeEngine_isRecording(JNIEnv *, jobject) {
    return gEngine.isRecording() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_ginting_guitarfx_NativeEngine_recordRead(JNIEnv *env, jobject, jshortArray arr,
                                                  jint maxFrames) {
    const jsize len = env->GetArrayLength(arr);
    const int frames = std::min<int>(maxFrames, len / 2);
    if (frames <= 0) return 0;
    std::vector<int16_t> tmp(static_cast<size_t>(frames) * 2);
    const int n = gEngine.recordRead(tmp.data(), frames);
    if (n > 0) {
        env->SetShortArrayRegion(arr, 0, n * 2, reinterpret_cast<const jshort *>(tmp.data()));
    }
    return n;
}

JNIEXPORT jint JNICALL
Java_com_ginting_guitarfx_NativeEngine_getRecordDropped(JNIEnv *, jobject) {
    return gEngine.getRecordDropped();
}

}
