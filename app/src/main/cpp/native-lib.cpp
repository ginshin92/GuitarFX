#include <jni.h>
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
Java_com_ginting_guitarfx_NativeEngine_setGain(JNIEnv *, jobject, jfloat g) {
    gEngine.setGain(g);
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

}
