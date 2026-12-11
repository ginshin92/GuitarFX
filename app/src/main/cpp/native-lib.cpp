#include <jni.h>
#include <string>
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

}
