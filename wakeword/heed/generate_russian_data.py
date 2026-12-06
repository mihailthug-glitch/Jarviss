#!/usr/bin/env python3
"""Create synthetic Russian positive/negative clips for the Kumar Heed experiment.

Uses only locally downloaded Piper voices. No microphone audio or personal data
is collected or uploaded. Generated WAVs stay inside the ephemeral CI runner.
"""
from __future__ import annotations
import argparse
import json
import random
import subprocess
from pathlib import Path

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

def synthesize_batch(model: Path, entries: list[tuple[str, Path]], noise_scale: float) -> None:
    payload = "".join(
        json.dumps({"text": phrase, "output_file": str(output)}, ensure_ascii=False) + "\n"
        for phrase, output in entries
    )
    subprocess.run(
        ["piper", "--model", str(model), "--json-input", "--noise-scale", str(noise_scale)],
        input=payload, text=True, check=True,
    )
    missing = [str(path) for _, path in entries if not path.is_file() or path.stat().st_size < 1024]
    if missing:
        raise RuntimeError("Piper did not create expected WAV files: " + ", ".join(missing))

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
        if not model.is_file():
            raise FileNotFoundError(model)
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
        synthesize_batch(model, positives, noise_scale=0.55)
        synthesize_batch(model, negatives, noise_scale=0.75)
    pos_count = len(list(positive_dir.glob("*.wav")))
    neg_count = len(list(negative_dir.glob("*.wav")))
    if pos_count < 40 or neg_count < 50:
        raise RuntimeError(f"Dataset unexpectedly small: {pos_count} positives, {neg_count} negatives")
    print(f"Generated {pos_count} positive and {neg_count} negative Russian WAV clips.")
    print("All samples are synthetic Piper TTS; evaluate with real human speech before release.")

if __name__ == "__main__":
    main()
