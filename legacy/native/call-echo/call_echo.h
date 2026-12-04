#ifndef DIPLAY_CALL_ECHO_H
#define DIPLAY_CALL_ECHO_H

#include <stdint.h>

enum {
    CALL_ECHO_MAX_FRAME_SAMPLES = 960,
    CALL_ECHO_MAX_REFERENCE_CHANNELS = 4
};

typedef struct CallEcho CallEcho;

CallEcho *call_echo_create(int rate, int frame, int tail, int channels);
int call_echo_frame_size(const CallEcho *call);
int call_echo_reference_channels(const CallEcho *call);
void call_echo_process(CallEcho *call, const int16_t *capture,
                       const int16_t *interleaved_reference, int16_t *output);
void call_echo_reset(CallEcho *call);
void call_echo_destroy(CallEcho *call);

#endif
