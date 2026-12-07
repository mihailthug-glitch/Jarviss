# Third-party notices: Kumar wake-word runtime

## Kotlin microfrontend port

`app/src/main/java/com/kumar/jarvis/wakeword/MicroFrontend.kt` is derived from
`MicroFrontend.kt` in GlassworksHQ/glassworks
(https://github.com/GlassworksHQ/glassworks), which is a Kotlin port of:

- TensorFlow Lite Micro's audio microfrontend (window, FFT, filterbank,
  noise reduction, PCAN gain control and log scale), Copyright 2018 The
  TensorFlow Authors, Apache License 2.0.
- The 16-bit fixed-point real FFT used by that frontend (kissfft
  `kiss_fft.c` and `kiss_fftr.c`), Copyright (c) 2003-2010 Mark Borgerding,
  BSD 3-Clause License.

The Glassworks implementation was itself ported from
`rhasspy/pymicro-features` v2.0.2, commit
`96bd69cfad79aa67697e176570d3dd87052c3def`. The upstream copyright and
licence notices are retained in the source header. Full license texts are in
`wakeword/licenses/`.

## Runtime

The streaming detector in `KumarWakeWordEngine.kt` is an adaptation of the
microWakeWord streaming inference procedure. The app uses LiteRT
(`com.google.ai.edge.litert:litert`) for on-device model execution.


## Russian streaming ASR model

- Model: `alphacep/vosk-model-small-streaming-ru` (Small Zipformer2, int8 ONNX files).
- Source: https://huggingface.co/alphacep/vosk-model-small-streaming-ru
- License: Apache License 2.0 (see the model repository metadata).
- Model files are downloaded on first use from a pinned Hugging Face revision and stored in app-private storage.
