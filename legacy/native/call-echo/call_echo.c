#include "call_echo.h"
#include <stdlib.h>

#include "speex/speex_echo.h"

struct CallEcho {
    SpeexEchoState *echo;
    int frame;
    int channels;
};

CallEcho *call_echo_create(int rate, int frame, int tail, int channels) {
    switch (rate) {
        case 8000:
        case 16000:
        case 24000:
        case 32000:
        case 44100:
        case 48000:
            break;
        default:
            return NULL;
    }
    if (frame < 1 || frame > CALL_ECHO_MAX_FRAME_SAMPLES) return NULL;
    const int ticks = frame * 1000;
    if (ticks != rate * 5 && ticks != rate * 10 && ticks != rate * 20) return NULL;
    if (tail < frame || tail > rate / 2 || (channels != 2 && channels != 4)) return NULL;
    CallEcho *call = calloc(1, sizeof(*call));
    if (!call) return NULL;
    call->echo = speex_echo_state_init_mc(frame, tail, 1, channels);
    if (!call->echo || speex_echo_ctl(call->echo, SPEEX_ECHO_SET_SAMPLING_RATE, &rate) != 0) {
        call_echo_destroy(call);
        return NULL;
    }
    call->frame = frame;
    call->channels = channels;
    return call;
}

int call_echo_frame_size(const CallEcho *call) {
    return call->frame;
}

int call_echo_reference_channels(const CallEcho *call) {
    return call->channels;
}

void call_echo_process(CallEcho *call, const int16_t *capture,
                       const int16_t *interleaved_reference, int16_t *output) {
    speex_echo_cancellation(call->echo, capture, interleaved_reference, output);
}

void call_echo_reset(CallEcho *call) {
    if (call) speex_echo_state_reset(call->echo);
}

void call_echo_destroy(CallEcho *call) {
    if (!call) return;
    if (call->echo) speex_echo_state_destroy(call->echo);
    free(call);
}
