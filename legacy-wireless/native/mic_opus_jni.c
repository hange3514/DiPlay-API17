#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#include "opus.h"

enum {
    MIC_PCM_RATE = 48000,
    MIC_FRAME_SAMPLES = 960,
    MIC_FRAME_BYTES = MIC_FRAME_SAMPLES * 2,
    MIC_MAX_PACKET_BYTES = 1275,
    DECODER_MAX_PACKET_BYTES = 65535,
    DECODER_MAX_SAMPLES_PER_CHANNEL = 48000 * 120 / 1000,
    DECODER_MAX_CHANNELS = 2
};

#if defined(__BYTE_ORDER__) && __BYTE_ORDER__ != __ORDER_LITTLE_ENDIAN__
#error "Native PCM16 input and output require a little-endian target"
#endif

static OpusEncoder *from_handle(jlong handle) {
    return (OpusEncoder *)(intptr_t)handle;
}

JNIEXPORT jlong JNICALL Java_local_headunit_diplay_NativeUplinkOpus_nativeCreate(
        JNIEnv *env, jclass type, jint bitrate, jint complexity) {
    (void)env;
    (void)type;
    if (bitrate < 500 || bitrate > 512000 || complexity < 0 || complexity > 10)
        return 0;

    int status;
    OpusEncoder *encoder = opus_encoder_create(MIC_PCM_RATE, 1, OPUS_APPLICATION_VOIP, &status);
    if (!encoder) return 0;
    if (status != OPUS_OK
            || opus_encoder_ctl(encoder, OPUS_SET_BITRATE(bitrate)) != OPUS_OK
            || opus_encoder_ctl(encoder, OPUS_SET_COMPLEXITY(complexity)) != OPUS_OK
            || opus_encoder_ctl(encoder, OPUS_SET_SIGNAL(OPUS_SIGNAL_VOICE)) != OPUS_OK
            || opus_encoder_ctl(encoder, OPUS_SET_DTX(0)) != OPUS_OK) {
        opus_encoder_destroy(encoder);
        return 0;
    }
    return (jlong)(intptr_t)encoder;
}

JNIEXPORT jint JNICALL Java_local_headunit_diplay_NativeUplinkOpus_nativeEncode(
        JNIEnv *env, jclass type, jlong handle, jbyteArray pcm, jbyteArray packet) {
    (void)type;
    OpusEncoder *encoder = from_handle(handle);
    if (!encoder || !pcm || !packet || (*env)->GetArrayLength(env, pcm) != MIC_FRAME_BYTES
            || (*env)->GetArrayLength(env, packet) < MIC_MAX_PACKET_BYTES)
        return OPUS_BAD_ARG;

    opus_int16 samples[MIC_FRAME_SAMPLES];
    unsigned char output[MIC_MAX_PACKET_BYTES];
    (*env)->GetByteArrayRegion(env, pcm, 0, MIC_FRAME_BYTES, (jbyte *)samples);
    if ((*env)->ExceptionCheck(env)) return OPUS_INTERNAL_ERROR;
    int encoded = opus_encode(encoder, samples, MIC_FRAME_SAMPLES, output, sizeof(output));
    if (encoded > 0) (*env)->SetByteArrayRegion(env, packet, 0, encoded, (jbyte *)output);
    return encoded;
}

JNIEXPORT jint JNICALL Java_local_headunit_diplay_NativeUplinkOpus_nativeSetComplexity(
        JNIEnv *env, jclass type, jlong handle, jint complexity) {
    (void)env;
    (void)type;
    return handle ? opus_encoder_ctl(from_handle(handle), OPUS_SET_COMPLEXITY(complexity)) : OPUS_BAD_ARG;
}

JNIEXPORT void JNICALL Java_local_headunit_diplay_NativeUplinkOpus_nativeDestroy(
        JNIEnv *env, jclass type, jlong handle) {
    (void)env;
    (void)type;
    if (handle) opus_encoder_destroy(from_handle(handle));
}

typedef struct {
    OpusDecoder *decoder;
    int channels;
    int maximum_samples;
    int minimum_plc_samples;
    unsigned char packet[DECODER_MAX_PACKET_BYTES];
    opus_int16 pcm[DECODER_MAX_SAMPLES_PER_CHANNEL * DECODER_MAX_CHANNELS];
} downlink_decoder;

static downlink_decoder *decoder_from_handle(jlong handle) {
    return (downlink_decoder *)(intptr_t)handle;
}

JNIEXPORT jlong JNICALL Java_local_headunit_diplay_NativeUplinkOpus_nativeCreateDecoder(
        JNIEnv *env, jclass type, jint sample_rate, jint channels) {
    (void)env;
    (void)type;
    if ((sample_rate != 8000 && sample_rate != 12000 && sample_rate != 16000
            && sample_rate != 24000 && sample_rate != 48000)
            || channels < 1 || channels > DECODER_MAX_CHANNELS)
        return 0;

    downlink_decoder *state = malloc(sizeof(*state));
    if (!state) return 0;
    int status;
    state->decoder = opus_decoder_create(sample_rate, channels, &status);
    if (!state->decoder || status != OPUS_OK) {
        if (state->decoder) opus_decoder_destroy(state->decoder);
        free(state);
        return 0;
    }
    state->channels = channels;
    state->maximum_samples = sample_rate * 120 / 1000;
    state->minimum_plc_samples = sample_rate / 400;
    return (jlong)(intptr_t)state;
}

JNIEXPORT jint JNICALL Java_local_headunit_diplay_NativeUplinkOpus_nativeDecode(
        JNIEnv *env, jclass type, jlong handle, jbyteArray packet, jint offset, jint length,
        jint missing_samples, jbyteArray pcm) {
    (void)type;
    downlink_decoder *state = decoder_from_handle(handle);
    if (!state || !pcm) return OPUS_BAD_ARG;

    const unsigned char *payload = NULL;
    int expected_samples;
    if (packet) {
        int array_length = (*env)->GetArrayLength(env, packet);
        if (missing_samples != 0 || length <= 0 || length > DECODER_MAX_PACKET_BYTES
                || offset < 0 || offset > array_length || length > array_length - offset)
            return OPUS_BAD_ARG;

        (*env)->GetByteArrayRegion(env, packet, offset, length, (jbyte *)state->packet);
        if ((*env)->ExceptionCheck(env)) return OPUS_INTERNAL_ERROR;
        payload = state->packet;
        expected_samples = opus_decoder_get_nb_samples(state->decoder, payload, length);
        if (expected_samples <= 0 || expected_samples > state->maximum_samples)
            return OPUS_INVALID_PACKET;
    } else {
        if (offset != 0 || length != 0 || missing_samples <= 0
                || missing_samples > state->minimum_plc_samples * 12
                || missing_samples % state->minimum_plc_samples != 0)
            return OPUS_BAD_ARG;
        expected_samples = missing_samples;
    }

    int byte_stride = state->channels * sizeof(opus_int16);
    if ((*env)->GetArrayLength(env, pcm) < expected_samples * byte_stride)
        return OPUS_BUFFER_TOO_SMALL;
    int decoded = opus_decode(state->decoder, payload, length, state->pcm, expected_samples, 0);
    if (decoded < 0) return decoded;
    if (decoded != expected_samples) return OPUS_INTERNAL_ERROR;
    (*env)->SetByteArrayRegion(env, pcm, 0, decoded * byte_stride, (jbyte *)state->pcm);
    return decoded;
}

JNIEXPORT jint JNICALL Java_local_headunit_diplay_NativeUplinkOpus_nativeResetDecoder(
        JNIEnv *env, jclass type, jlong handle) {
    (void)env;
    (void)type;
    downlink_decoder *state = decoder_from_handle(handle);
    return state ? opus_decoder_ctl(state->decoder, OPUS_RESET_STATE) : OPUS_BAD_ARG;
}

JNIEXPORT void JNICALL Java_local_headunit_diplay_NativeUplinkOpus_nativeDestroyDecoder(
        JNIEnv *env, jclass type, jlong handle) {
    (void)env;
    (void)type;
    downlink_decoder *state = decoder_from_handle(handle);
    if (!state) return;
    opus_decoder_destroy(state->decoder);
    free(state);
}
