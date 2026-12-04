#include <jni.h>
#include <stdint.h>

#include "call_echo.h"

_Static_assert(sizeof(jshort) == sizeof(int16_t), "Expected PCM16 JNI samples");

JNIEXPORT jlong JNICALL Java_local_headunit_diplay_NativeCallEcho_create(
        JNIEnv *env, jclass cls, jint rate, jint frame, jint tail, jint channels) {
    (void)env;
    (void)cls;
    return (jlong)(intptr_t)call_echo_create(rate, frame, tail, channels);
}

JNIEXPORT jboolean JNICALL Java_local_headunit_diplay_NativeCallEcho_process(
        JNIEnv *env, jclass cls, jlong handle, jshortArray capture,
        jshortArray reference, jshortArray output) {
    (void)cls;
    CallEcho *call = (CallEcho *)(intptr_t)handle;
    if (!call || !capture || !reference || !output) return JNI_FALSE;
    const int frame = call_echo_frame_size(call);
    const int reference_samples = frame * call_echo_reference_channels(call);
    if ((*env)->GetArrayLength(env, capture) != frame ||
        (*env)->GetArrayLength(env, reference) != reference_samples ||
        (*env)->GetArrayLength(env, output) != frame) return JNI_FALSE;

    jshort input[CALL_ECHO_MAX_FRAME_SAMPLES];
    jshort far_end[CALL_ECHO_MAX_FRAME_SAMPLES * CALL_ECHO_MAX_REFERENCE_CHANNELS];
    jshort result[CALL_ECHO_MAX_FRAME_SAMPLES];
    (*env)->GetShortArrayRegion(env, capture, 0, frame, input);
    if ((*env)->ExceptionCheck(env)) return JNI_FALSE;
    (*env)->GetShortArrayRegion(env, reference, 0, reference_samples, far_end);
    if ((*env)->ExceptionCheck(env)) return JNI_FALSE;
    call_echo_process(call, input, far_end, result);
    (*env)->SetShortArrayRegion(env, output, 0, frame, result);
    return (*env)->ExceptionCheck(env) ? JNI_FALSE : JNI_TRUE;
}

JNIEXPORT void JNICALL Java_local_headunit_diplay_NativeCallEcho_reset(
        JNIEnv *env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    call_echo_reset((CallEcho *)(intptr_t)handle);
}

JNIEXPORT void JNICALL Java_local_headunit_diplay_NativeCallEcho_destroy(
        JNIEnv *env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    call_echo_destroy((CallEcho *)(intptr_t)handle);
}
