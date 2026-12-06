# Kumar Heed CPU training experiment

This is a separate, non-production experiment for training a Russian «Кумар» wake-word model with Heed on a free GitHub-hosted CPU runner.

## What it does

- Downloads two Russian Piper voices (Dmitri and Denis) from the public `rhasspy/piper-voices` repository.
- Synthesizes positive «Кумар» clips and Russian near-miss / ordinary-speech negatives locally on the temporary GitHub Actions runner.
- Trains Heed and exports ONNX FP32 + INT8 and `wake.json`.
- Uploads the export as the `kumar-heed-candidate` workflow artifact.

No microphone recordings, Google Drive, Kaggle account, API key, or paid GPU are used. The temporary Piper voice files and generated WAV dataset are not committed to this repository.

## Run

A push to `feature/kumar-heed-cpu-training` that changes this folder or its workflow starts the training job automatically. The artifact is retained for 14 days.

Workflow: https://github.com/mihailthug-glitch/Jarviss/actions/workflows/train-kumar-heed.yml

## Important compatibility note

This is **not** a drop-in replacement for the microWakeWord model in the current Draft PR #42. Heed consumes 40-bin log-mel features and exports a separate `wake.json` preprocessing contract. The existing Kotlin microWakeWord frontend expects a different streaming tensor shape and quantization. Do not copy this model into the current app model path or enable the detector until the Kotlin preprocessing/runtime is ported and verified.

The first candidate is trained only from two synthetic Russian Piper voices. It is a pipeline smoke-test, not proof of reliable detection on the user's voice, other speakers, background noise, or Xiaomi 11T. Real human-voice evaluation and false-activation testing are mandatory before release.

## Voice licensing

The selected Dmitri and Denis voice cards identify their source datasets as CC0. The models are downloaded only during CI and are not redistributed in this repository. See the upstream voice cards before changing voice sources.
