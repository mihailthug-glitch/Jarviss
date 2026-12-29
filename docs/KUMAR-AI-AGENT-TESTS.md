# Universal Android agent verification

The client and the backend JARVIS_SYSTEM prompt must be deployed together. No app-specific ordinal or navigation command is required.
- JVM: AgentLoopGuardTest repeated scrolling on a fresh page, detection of same-page cycles and single-shot effects; VoiceCommandTextTest complete goal vs exact short offline shortcut.
- Device acceptance (not executed without Android): enable Accessibility and opt into screen context; ask for the 20th chat in a supported list, the third item in another app, a Settings navigation task, and a multi-app task. Verify each UI state independently; do not treat successful tool invocation as goal completion.
- Test ambiguous duplicate labels, stale references, long labels, rotated devices, password/locked/protected screens, no Accessibility permission, no network and cancellation while the model is responding.
- Verify typed tasks don't start microphone, wake-word engine or TTS, and the short foreground service ends on completion/cancellation. Voice still uses the explicit opt-in flow.
- Test conversation history concurrently with a local task, account switching and opening/closing AI Studio.
- Measure battery on a physical Android device with platform battery statistics over comparable tasks; no numerical savings claimed without measurement.
