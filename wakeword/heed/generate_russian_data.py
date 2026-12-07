#!/usr/bin/env python3
"""Create synthetic Russian positive/negative clips for the Kumar Heed experiment.

Uses Piper's Python API so each utterance is written to its own WAV file.
No microphone audio or personal data is collected or uploaded.
"""
from __future__ import annotations

import argparse
import random
import wave
from pathlib import Path

from piper import PiperVoice, SynthesisConfig

NEGATIVES = [
    "Комар", "Комары", "Комара", "Комару", "Комарик",
    "Кумыс", "Куратор", "Кураторы", "Гумар", "Губар",
    "Кувар", "Куман", "Куран", "Куранты", "Кулинар",
    "Куда", "Куда идти", "Куда едем", "Купи", "Купил",
    "Как дела", "Ну-ка", "Давай", "Привет", "Джарвис",
    "Алиса", "Маруся", "Компьютер", "Стоп", "Хватит",
    "Открой", "Включи", "Выключи", "Помоги", "Ответь",
]
POSITIVE_VARIANTS = ["Кумар", "Кумар!", "Кумар?", "Кумар…"]


def synthesize_batch(
    voice: PiperVoice,
    entries: list[tuple[str, Path]],
    rng: random.Random,
    noise_scale: float,
) -> None:
    for phrase, output in entries:
        output.parent.mkdir(parents=True, exist_ok=True)
        config = SynthesisConfig(
            noise_scale=noise_scale * rng.uniform(0.85, 1.15),
            noise_w_scale=rng.uniform(0.65, 0.95),
            length_scale=rng.uniform(0.88, 1.12),
        )
        with wave.open(str(output), "wb") as wav_file:
            voice.synthesize_wav(phrase, wav_file, syn_config=config)

        if not output.is_file() or output.stat().st_size < 1024:
            raise RuntimeError(f"Piper produced an empty or invalid WAV: {output}")
        with wave.open(str(output), "rb") as wav_file:
            if wav_file.getnframes() <= 0 or wav_file.getframerate() <= 0:
                raise RuntimeError(f"Piper produced an invalid WAV header: {output}")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--voices-dir", type=Path, required=True)
    parser.add_argument("--project-dir", type=Path, required=True)
    args = parser.parse_args()

    positive_dir = args.project_dir / "positive"
    negative_dir = args.project_dir / "negative"
    positive_dir.mkdir(parents=True, exist_ok=True)
    negative_dir.mkdir(parents=True, exist_ok=True)

    rng = random.Random(20261207)
    for voice_name in ["dmitri", "denis"]:
        model = args.voices_dir / f"ru_RU-{voice_name}-medium.onnx"
        config = Path(str(model) + ".json")
        if not model.is_file() or not config.is_file():
            raise FileNotFoundError(f"Missing Piper model/config pair: {model} and {config}")

        print(f"Loading Russian Piper voice: {voice_name}", flush=True)
        voice = PiperVoice.load(str(model))

        positives = [
            (POSITIVE_VARIANTS[i % len(POSITIVE_VARIANTS)], positive_dir / f"{voice_name}_{i:03d}.wav")
            for i in range(24)
        ]
        distractors = NEGATIVES[:]
        rng.shuffle(distractors)
        negatives = [
            (phrase, negative_dir / f"{voice_name}_{i:03d}.wav")
            for i, phrase in enumerate(distractors)
        ]

        synthesize_batch(voice, positives, rng, noise_scale=0.65)
        synthesize_batch(voice, negatives, rng, noise_scale=0.8)
        del voice

    pos_count = len(list(positive_dir.glob("*.wav")))
    neg_count = len(list(negative_dir.glob("*.wav")))
    if pos_count < 40 or neg_count < 60:
        raise RuntimeError(f"Dataset unexpectedly small: {pos_count} positives, {neg_count} negatives")

    print(f"Generated and validated {pos_count} positive and {neg_count} negative Russian WAV clips.")
    print("All samples are synthetic Piper TTS; evaluate with real human speech before release.")


if __name__ == "__main__":
    main()
