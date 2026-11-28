# Jarviss / Кумар для Android

## Privacy-first build (work in progress)

The app uses Android's system speech-recognition service. Depending on the selected Android speech provider and device settings, audio may be processed by that provider. Recognized command text is sent to the HTTPS endpoint configured by the user, with a bearer token stored using Android Keystore encryption.

The app does **not** send screen contents to the remote assistant. Accessibility-based screen reading and unattended taps/text entry are disabled in this build. Calls open the dialer for manual confirmation; SMS opens a compose screen and requires the user to press Send. Alarm creation opens the system UI for confirmation.

## Build

Open GitHub → Actions → Build APK → select the latest successful run → download the `jarviss-debug-apk` artifact.

This is a debug APK for testing, not a production-signed release. Do not distribute it as a trusted production build.

## Security notes

- API requests require HTTPS and a configured bearer token.
- Tokens are encrypted with AES-GCM using a key held by Android Keystore.
- App backup is disabled.
- CI has read-only repository permissions and does not publish APK releases.
- Never commit API keys, passwords, signing keys, or `.env` files.

Portrait avatar is now used for the launcher and home screen.


Release signing secrets are configured in the repository. A fresh workflow run will verify the signed release pipeline.
