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

## Android integration gates

Before this detector can replace the existing wake path:

1. Port the trainer-compatible micro-speech frontend to Android (16 kHz mono,
   10 ms / 160-sample frames, 40 feature bins). Verify feature values against
   Python reference vectors from the exact trainer version.
2. Add a streaming TFLite runtime that preserves model state between frames,
   consumes the configured stride, applies the JSON sliding-window average and
   threshold, and resets state after a trigger.
3. Add unit tests using identical WAV input and reference features/probabilities
   from the Python implementation. Include silence, music, TV speech and
   phonetic negatives such as «комар», «кума», «кумыс» and «куратор».
4. Connect the detector to JarvisService: local wake detection only, then stop
   the detector and start the existing SpeechRecognizer for the command.
   Return to wake detection after command handling and TTS playback.
5. Handle screen-off operation only while the microphone foreground service
   was started from a permitted visible interaction. Pause for calls/audio
   capture conflicts and stop cleanly when the user disables Kumar.
6. Measure CPU, memory, latency, battery drain, false wakes/hour and missed
   wakes on the actual Xiaomi 11T. Do not claim 24/7 reliability until tested.

## Privacy and battery

The detector should process microphone frames locally and discard them after
feature extraction. Only the post-wake command is passed to the existing speech
recognition path. A foreground-service notification remains visible while the
microphone is active. Android and Xiaomi HyperOS may still restrict background
execution; battery-optimization and autostart settings require user consent.
