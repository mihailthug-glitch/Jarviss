# Universal Android agent verification

The client and the backend JARVIS_SYSTEM prompt must be deployed together. No app-specific ordinal or navigation command is required.
- JVM: AgentLoopGuardTest repeated scrolling on a fresh page, detection of same-page cycles and single-shot effects; VoiceCommandTextTest complete goal vs exact short offline shortcut.
- Device acceptance (not executed without Android): enable Accessibility and opt into screen context; ask for the 20th chat in a supported list, the third item in another app, a Settings navigation task, and a multi-app task. Verify each UI state independently; do not treat successful tool invocation as goal completion.
- Test ambiguous duplicate labels, stale references, long labels, rotated devices, password/locked/protected screens, no Accessibility permission, no network and cancellation while the model is responding.
- Verify typed tasks don't start microphone, wake-word engine or TTS, and the short foreground service ends on completion/cancellation. Voice still uses the explicit opt-in flow.
- Test conversation history concurrently with a local task, account switching and opening/closing AI Studio.
- Measure battery on a physical Android device with platform battery statistics over comparable tasks; no numerical savings claimed without measurement.

## Vision and manual skills (next release)
- Unit tests: opt-in/live-screen gate, three-frame budget, repeat suppression; exact skill matching, bounded navigation hints and secret/dangerous-label filtering.
- Physical device (Android 14+): enable Accessibility and Vision explicitly, inspect a non-editable third-party window, verify a screenshot is sent only during a live task. Change window, lock screen, open an editable or protected screen; no frame is sent. Disable the toggle and confirm subsequent tasks use only the semantic snapshot.
- Teach a named goal from AI Studio → Skills. Navigate manually, return before 90 seconds, review and save. Test expiry, cancellation, login change, notification, duplicate goal, 12-step limit and deletion. The selected skill is a model hint, not coordinate replay.
- Test visual provider unavailable: do not claim the frame was analysed; a bounded text-only retry is explicit.
- Device battery and real-world cross-app coverage require measurement; no savings or arbitrary app compatibility assumed.
