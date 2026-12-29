# Kumar Signature offline voice

The signature voice uses the public **ru_RU-denis-medium** Piper VITS model,
converted for sherpa-onnx. The archive's model card identifies the dataset as
CC0: https://huggingface.co/rhasspy/piper-voices/blob/main/ru/ru_RU/denis/medium/MODEL_CARD

The pinned converted archive is downloaded into app-private storage only once:
https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-ru_RU-denis-medium.tar.bz2
SHA-256: efa4c18e0b5e32b81d1b6df36b9d312831e5d545200e27848ef926a4cd930300

The archive is ~67.2 MB; extraction is bounded and the checksum is verified
before installing. The model uses the existing sherpa-onnx CPU runtime, two
threads, one loaded voice at a time. No APK model weight is embedded.

KumarVoiceTone is a project-specific DSP profile, not a newly trained voice
model or a likeness of a named celebrity. It applies a restrained pitch/formant
shift, low-mid warmth and soft compression with peak safety. The existing
Dmitri profile is retained as a user-selectable alternative and installed
offline backup. Voice generation and audio processing never send reply text
to the server. If no local model is available, only an installed Russian
Android offline voice may be used. The AI's answer itself may still need
the configured online language model. The settings preview uses fixed local
text and works after download without access to the AI server.

Validate the signature voice via JVM DSP tests, real CPU synthesis with the
pinned archive, and a physical Android device after verified installation.

## Kumar Live (Supertonic 3)

The new default requested by the project owner is **Kumar Live — deep**.
After the device user accepts the model licence, downloads the model once,
and activates local neural voice, speaker 8 is selected by default; speaker
5 is the energetic alternative. Signature and Dmitri remain selectable
local fallbacks. If the Live licence is declined, no Live archive is
downloaded and the previous on-device profile remains available.

- Model card: https://huggingface.co/Supertone/supertonic-3
- Model licence: BigScience Open RAIL-M, included in
  `app/src/main/assets/licences/supertonic-3.txt`; the app links usage to
  explicit acceptance. The model weights are not embedded or republished.
- Official converted archive:
  https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2
- SHA-256: 82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427
- Archive size ~128.8 MB; resident voice model inference tested on local CPU
  using sherpa-onnx 1.13.5, 2 threads, Russian language tag, 8 generation
  steps, speed 1.02. On the test computer speaker 8 produced ~7 seconds of
  speech in ~2.4 seconds, process RSS ~319 MB. Phone performance not measured.
- KumarLiveTone preserves the generated phrase's actual pitch and timing.
  It only balances gain, reduces low-frequency rumble, and softens peaks.
- For a fresh offline test, stop the assistant, enable airplane mode after
  model installation, and press the local preview button; unlike previous
  cached preview, this path forcibly resynthesizes with the installed model.
