# Jarviss / Кумар для Android

## Android privacy and setup

- Default HTTPS endpoint: `https://kumar-bot.ethiodeploy.app`.
- Each user must supply their own server credential/token. No shared bearer token is embedded in this public APK or repository.
- API requests use HTTPS and a bearer token encrypted at rest with Android Keystore (AES-GCM).
- Android speech recognition is provided by the configured system speech service; the provider may process audio according to its own policy.
- Screen text sharing is OFF by default. The user must explicitly enable it in the app. Avoid enabling it in banking, password-manager, authentication, or other private apps. Known financial/authenticator package names are filtered locally.
- Accessibility permission is optional and must be enabled manually in Android Settings. It allows requested UI clicks, typing, scrolling, Back/Home and related actions. Grant it only if you trust this app.
- Calls open the dialer for manual confirmation. SMS opens a compose screen and requires the user to press Send. Alarms/timers open system UI for confirmation.
- The app does not request SMS sending or call placing permissions.

## Build

GitHub Actions builds a debug APK and, when signing secrets are configured, a signed release APK. Download the latest successful `jarviss-signed-release-apk` artifact for installation.

## Security

Never commit API keys, passwords, signing keys, or `.env` files. Keep the release keystore and its passwords backed up offline. A shared bearer token should never be shipped inside a public APK.

Latest Android accessibility and app-launch fixes are included in the current main branch.

## User token onboarding

The Android app ships with only the public HTTPS server URL. It does not contain a shared API token.
For the current backend, a user needs an individual bearer token issued by the service administrator. Until a self-service registration/token-issuance endpoint is implemented on the backend, users cannot mint their own token inside the APK; the administrator must create/provision one through the backend's supported admin mechanism and deliver it privately.
Never place bearer tokens in source code, APK resources, GitHub Actions artifacts, screenshots, or public chat. Revoke and rotate any token that has been exposed.
