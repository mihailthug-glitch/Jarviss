# Kumar Wake Word (microWakeWord)

This directory contains the reproducible starting recipe for a custom Russian
wake phrase, **«Кумар»**. The detector is intended to run locally on the phone;
audio must not be sent to a server during wake-word detection.

## Status

**Training recipe only. Android inference is not wired up yet.** Do not enable
the existing `always_listen` setting expecting this model to be active. The
current JarvisService still uses Android SpeechRecognizer while the display is
on and pauses its recognizer when the display turns off.

The selected microWakeWord trainer exports a streaming, quantized TFLite model.
Its documented inference pipeline also requires the matching 16 kHz audio
frontend (`pymicro-features`), stateful model invocation, and sliding-window
thresholding. A TFLite file alone is not a compatible Android implementation.
The trainer's reference runtime is Python/Linux and ESPHome-oriented, so this
project must port or package the exact frontend for Android before enabling
the feature. No placeholder detector or unverified TFLite dependency is added.

## Why this route

The trainer project documents a Russian «Джарвис» model trained from Piper
voices, with 47/50 held-out real activations and 1/140 mined hard negatives.
Those are the trainer author's results for their own word, device and corpus,
not a performance promise for «Кумар» or Xiaomi 11T. Our model must be trained
and evaluated independently.

- Trainer: https://github.com/interkelstar/microwakeword-trainer
- Upstream microWakeWord: https://github.com/kahrendt/microWakeWord
- Runtime feature reference: https://github.com/kahrendt/pymicro-features
- Android app: JarvisService remains the owner of the microphone lifecycle.

## Train the first candidate

Use a Linux x86_64 machine with Python 3.9+, enough free disk space (reserve at
least 15 GB), and preferably an NVIDIA GPU. Training is not intended for the
Android phone or a low-memory free notebook.

```bash
git clone https://github.com/interkelstar/microwakeword-trainer.git
cd microwakeword-trainer
chmod +x setup_mww.sh
./setup_mww.sh
cp /path/to/Jarviss/wakeword/ru_kumar.yaml ./ru_kumar.yaml
./run_mww.sh --config ru_kumar.yaml
```

The setup script installs the trainer, Python dependencies and Linux x86_64
Piper binary. The first run generates synthetic positives and adversarial
negatives, extracts features, trains and exports. The expected artifacts are:

- `ru_kumar_mww.tflite`
- `ru_kumar_mww.json`

Do not commit generated training audio, model checkpoints, or downloaded voice
models to the Android repository. Keep model artifacts versioned separately
until licensing, hashes, size and Android compatibility have been checked.

## Runtime integration status

Implemented in this branch:

- `MicroFrontend.kt`: Kotlin port of the microWakeWord/TFLite Micro frontend.
- `KumarWakeWordEngine.kt`: 16 kHz mono PCM capture, streaming LiteRT inference,
  int8 quantization and sliding-window scoring. The detector stops before the
  existing SpeechRecognizer starts, so the two components do not compete for
  the microphone.
- `JarvisService`: starts local detection when the model file exists; after a
  wake it hands the microphone to the existing Russian SpeechRecognizer and
  returns to local detection after the response. The previous behavior remains
  the fallback while no model is installed.
- Unit tests cover the frontend's 10 ms frame cadence and 40-feature output.

Still required before enabling this in a release:

1. Train and export `ru_kumar_mww.tflite` and validate its tensor shape and
   quantization against this runtime. Install it at
   `filesDir/wakeword/ru_kumar_mww.tflite` (app-private storage).
2. Add Python reference WAV fixtures and compare Kotlin feature rows and model
   scores with the trainer's reference implementation.
3. Add phone-call/audio-capture arbitration and verify microphone recovery.
4. Test on Xiaomi 11T: CPU, memory, latency, battery drain, false wakes/hour,
   missed wakes, screen-off behavior and HyperOS background restrictions.
5. Do not ship wake detection as enabled by default until the model and device
   tests pass.

## Privacy and battery

The detector should process microphone frames locally and discard them after
feature extraction. Only the post-wake command is passed to the existing speech
recognition path. A foreground-service notification remains visible while the
microphone is active. Android and Xiaomi HyperOS may still restrict background
execution; battery-optimization and autostart settings require user consent.
