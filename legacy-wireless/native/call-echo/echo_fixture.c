#include "call_echo.h"

#include <math.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

enum { RATE = 16000, HISTORY = 8192, SECONDS = 22 };

static int filtered_noise(uint32_t *seed, int *previous) {
    uint32_t x = *seed;
    x ^= x << 13;
    x ^= x >> 17;
    x ^= x << 5;
    *seed = x;
    *previous = (*previous * 3 + ((int)(x >> 19) - 4096)) / 4;
    return *previous;
}

static int run_fixture(int rate, int frame, int channels) {
    CallEcho *echo = call_echo_create(rate, frame, rate / 4, channels);
    if (!echo) return 1;
    int16_t capture[CALL_ECHO_MAX_FRAME_SAMPLES];
    int16_t near_end[CALL_ECHO_MAX_FRAME_SAMPLES];
    int16_t output[CALL_ECHO_MAX_FRAME_SAMPLES];
    int16_t reference[CALL_ECHO_MAX_FRAME_SAMPLES * CALL_ECHO_MAX_REFERENCE_CHANNELS];
    int16_t history[CALL_ECHO_MAX_REFERENCE_CHANNELS][HISTORY] = {{0}};
    uint32_t seed[] = {746u, 1173u, 3895u, 39059u, 9089u};
    int state[5] = {0};
    const unsigned delays[] = {267, 534, 993, 1547};
    double echo_in_energy = 0;
    double echo_out_energy = 0;
    double near_energy = 0;
    double near_cross = 0;
    double process_seconds = 0;

    for (int cursor = 0; cursor < rate * SECONDS; cursor += frame) {
        for (int i = 0; i < frame; ++i) {
            const unsigned t = (unsigned)(cursor + i);
            int acoustic_echo = 0;
            for (int channel = 0; channel < channels; ++channel) {
                int16_t sample = (int16_t)filtered_noise(&seed[channel], &state[channel]);
                reference[i * channels + channel] = sample;
                history[channel][t % HISTORY] = sample;
                const unsigned delay = delays[channel] * (unsigned)rate / RATE;
                acoustic_echo += history[channel][(t - delay) % HISTORY] / 3;
                acoustic_echo -= history[channel][(t - delay - 62u) % HISTORY] / 8;
            }
            near_end[i] = cursor >= rate * 17
                ? (int16_t)(filtered_noise(&seed[4], &state[4]) * 2) : 0;
            capture[i] = (int16_t)(acoustic_echo + near_end[i]);
        }
        const clock_t before = clock();
        call_echo_process(echo, capture, reference, output);
        process_seconds += (double)(clock() - before) / CLOCKS_PER_SEC;
        if (cursor >= rate * 13 && cursor < rate * 17) {
            for (int i = 0; i < frame; ++i) {
                echo_in_energy += (double)capture[i] * capture[i];
                echo_out_energy += (double)output[i] * output[i];
            }
        } else if (cursor >= rate * 18) {
            for (int i = 0; i < frame; ++i) {
                near_energy += (double)near_end[i] * near_end[i];
                near_cross += (double)near_end[i] * output[i];
            }
        }
    }

    const double reduction_db = 10 * log10(echo_in_energy / echo_out_energy);
    const double near_gain = near_cross / near_energy;
    call_echo_reset(echo);
    memset(capture, 0, sizeof(capture));
    memset(reference, 0, sizeof(reference));
    call_echo_process(echo, capture, reference, output);
    int silent_after_reset = 1;
    for (int i = 0; i < frame; ++i) {
        if (output[i] != 0) silent_after_reset = 0;
    }
    call_echo_destroy(echo);
    printf("rate=%d frame=%d refs=%d erle=%.2f dB nearGain=%.3f "
           "hostMeasuredMsPer10ms=%.3f resetSilence=%d\n", rate, frame, channels, reduction_db,
           near_gain, process_seconds * 10 / SECONDS, silent_after_reset);
#ifdef EXPECT_UNCOLORED_CAPTURE
    return !(reduction_db >= 5.0 && near_gain >= 0.95 && near_gain <= 1.05 && silent_after_reset);
#else
    return !(reduction_db >= 8.0 && near_gain >= 0.7 && near_gain <= 1.2 && silent_after_reset);
#endif
}

int main(void) {
    int failed = 0;
    if (call_echo_create(RATE, 79, 4000, 4) ||
        call_echo_create(RATE, 160, 4000, 3) ||
        call_echo_create(RATE, 160, 8001, 2) ||
        call_echo_create(19900, 199, 4000, 2)) {
        fprintf(stderr, "Invalid configuration accepted\n");
        return 1;
    }
    const int frames[] = {80, 160, 320};
    for (unsigned i = 0; i < sizeof(frames) / sizeof(frames[0]); ++i)
        for (int channels = 2; channels <= 4; channels += 2)
            failed |= run_fixture(RATE, frames[i], channels);
    failed |= run_fixture(44100, 441, 4);
    failed |= run_fixture(48000, 480, 4);
    return failed;
}
