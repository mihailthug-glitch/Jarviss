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
