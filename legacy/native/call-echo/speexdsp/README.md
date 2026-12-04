# SpeexDSP (vendored subset)

The acoustic echo canceller (`mdf.c`), preprocessor (`preprocess.c`) and their FFT/filterbank
support from [SpeexDSP 1.2.1](https://github.com/xiph/speexdsp/tree/SpeexDSP-1.2.1).
`include/speex/speexdsp_config_types.h` replaces the configure-generated header.

This port changes `mdf.c` to reset the full multichannel state and use a 32-bit sample-rate divisor.
Built using fixed-point arithmetic with KISS FFT by `../build-native.py`.
Licensed under the BSD-style licence in `COPYING`.
