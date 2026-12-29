package com.kumar.jarvis

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.text.InputType
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.Executor

class KumarAccessibility : AccessibilityService() {

    companion object {
        @Volatile var instance: KumarAccessibility? = null
    }

    private fun isProtectedWindow(root: AccessibilityNodeInfo?): Boolean =
        AgentPrivacy.isProtectedPackage(root?.packageName?.toString().orEmpty())

    private fun isTextField(node: AccessibilityNodeInfo): Boolean =
        node.isEditable || node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }

    private fun isSecretField(node: AccessibilityNodeInfo): Boolean {
        if (node.isPassword) return true
        val fieldClass = node.inputType and InputType.TYPE_MASK_CLASS
        val variation = node.inputType and InputType.TYPE_MASK_VARIATION
        return (fieldClass == InputType.TYPE_CLASS_TEXT && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (fieldClass == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    /** If the IME has focus, use only its single focused underlying application.
     * Never choose a different app behind a dialog or a protected window. */
    private fun activeUiRoot(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val active = windows.firstOrNull { it.id == root.windowId }
        if (active?.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) return root
        root.recycle()
        val app = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }.singleOrNull()
            ?: return null
        val appRoot = app.root ?: return null
        val focus = appRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val valid = try { focus != null && focus.isVisibleToUser && isTextField(focus) &&
            !isSecretField(focus) && !isProtectedWindow(appRoot) && !hasPasswordField(appRoot) }
            finally { focus?.recycle() }
        if (!valid) { appRoot.recycle(); return null }
        return appRoot
    }

    /** Also block screenshots of browser pages or apps with an active password field. */
    private fun hasPasswordField(root: AccessibilityNodeInfo?): Boolean {
        if (root == null) return false
        var visited = 0
        fun inspect(node: AccessibilityNodeInfo, depth: Int): Boolean {
            if (depth > 20 || visited++ >= 250) return false
            if (isSecretField(node)) return true
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                val found = inspect(child, depth + 1)
                child.recycle()
                if (found) return true
            }
            return false
        }
        return inspect(root, 0)
    }

    fun isProtectedApp(): Boolean {
        val root = activeUiRoot()
        return try { root == null || isProtectedWindow(root) || hasPasswordField(root) }
        finally { root?.recycle() }
    }

    private fun safeUiRoot(): AccessibilityNodeInfo? {
        if (getSystemService(android.os.PowerManager::class.java)?.isInteractive != true ||
            getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == true) return null
        val root = activeUiRoot() ?: return null
        if (isProtectedWindow(root) || hasPasswordField(root)) { root.recycle(); return null }
        return root
    }

    private fun rejectProtectedAction(): Boolean {
        val root = safeUiRoot()
        if (root != null) { root.recycle(); return false }
        Bus.log("🛡️ Действие заблокировано: активный экран недоступен или защищён.")
        return true
    }


    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Bus.log("Спец. возможности подключены ✅")
    }

    private val teachingHandler = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var teachingActive = false
    private var lastTeachingPackage = ""
    private var normalEventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
    private val teachingTimeout = Runnable { stopTeaching(); android.widget.Toast.makeText(this, "Обучение закончено. Вернись в Навыки для проверки.", android.widget.Toast.LENGTH_LONG).show() }

    /** Explicit, bounded demonstration: events only during the named training session. */
    fun startTeaching(goal: String): Boolean {
        if (!AgentSkills.begin(this, goal)) return false
        try {
            teachingActive = true
            lastTeachingPackage = ""
            val info = serviceInfo ?: throw IllegalStateException("Нет конфигурации специальных возможностей")
            normalEventTypes = info.eventTypes
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_SCROLLED
            serviceInfo = info
            teachingHandler.postDelayed(teachingTimeout, 90_000L)
            val manager = getSystemService(android.app.NotificationManager::class.java)
            manager?.createNotificationChannel(android.app.NotificationChannel("kumar_teaching", "Кумар · обучение", android.app.NotificationManager.IMPORTANCE_LOW))
            val open = android.app.PendingIntent.getActivity(this, 413, android.content.Intent(this, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
            val notice = android.app.Notification.Builder(this, "kumar_teaching")
                .setSmallIcon(android.R.drawable.ic_menu_edit).setContentTitle("Кумар учится")
                .setContentText("До 90 секунд. Вернись в AI Studio → Навыки, чтобы закончить.")
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build()
            if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                try { manager?.notify(413, notice) } catch (_: SecurityException) { }
            }
            return true
        } catch (_: Exception) {
            stopTeaching(discard = true)
            return false
        }
    }

    fun stopTeaching(discard: Boolean = false) {
        teachingHandler.removeCallbacks(teachingTimeout)
        teachingActive = false
        try { serviceInfo?.let { info -> info.eventTypes = normalEventTypes; serviceInfo = info } } catch (_: Exception) { }
        getSystemService(android.app.NotificationManager::class.java)?.cancel(413)
        if (discard) AgentSkills.discard() else AgentSkills.finish(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!teachingActive || event == null) return
        if (!AgentSkills.recording(this) || JarvisService.running) { stopTeaching(); return }
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isBlank() || pkg == packageName || pkg.contains("systemui", true) || pkg.contains("inputmethod", true) || pkg.contains("keyboard", true) || pkg.contains("launcher", true)) return
        val current = rootInActiveWindow ?: return
        val sameWindow = try { current.packageName?.toString() == pkg && (event.windowId == current.windowId || event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) } finally { current.recycle() }
        if (!sameWindow) return
        if (rejectProtectedAction()) { stopTeaching(discard = true); return }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg != lastTeachingPackage) {
            lastTeachingPackage = pkg
            // Package IDs identify the app without reading its content.
            if (pkg.matches(Regex("[a-zA-Z0-9._]{3,100}"))) AgentSkills.addStep(this, "Открыто приложение: $pkg")
        } else if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            val node = event.source ?: return
            try {
                if (!node.isEditable && !node.isPassword && node.isVisibleToUser) {
                    AgentSkillModel.safeLabel(nodeLabel(node))?.let { AgentSkills.addStep(this, "Видимый элемент: $it") }
                }
            } finally { node.recycle() }
        } else if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED && Build.VERSION.SDK_INT >= 28) {
            val direction = when {
                event.scrollDeltaY > 0 -> "вниз"
                event.scrollDeltaY < 0 -> "вверх"
                else -> return
            }
            AgentSkills.addStep(this, "Прокрутка: $direction")
        }
        if (!AgentSkills.recording(this)) stopTeaching()
    }
    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        stopTeaching(discard = true)
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stopTeaching(discard = true)
        instance = null
        super.onDestroy()
    }

    /** Only an active app window, opt-in and fail closed. Never capture the entire display. */
    private fun eligibleVisionWindow(): Int? {
        if (Build.VERSION.SDK_INT < 34 || !Brain.prefs(this).getBoolean("share_screen_context", false) ||
            !Brain.prefs(this).getBoolean("share_screen_vision", false) || teachingActive ||
            getSystemService(android.os.PowerManager::class.java)?.isInteractive != true ||
            getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == true) return null
        val root = rootInActiveWindow ?: return null
        try {
            val pkg = root.packageName?.toString().orEmpty()
            if (pkg.isBlank() || pkg == packageName || pkg.contains("systemui", true) ||
                pkg.contains("inputmethod", true) || isProtectedWindow(root) || hasPasswordField(root)) return null
            val window = windows.firstOrNull { it.id == root.windowId && it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive } ?: return null
            if (windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }) return null
            val pattern = Regex("password|парол|pin.?code|пин.?код|verification code|код подтверж|otp|cvv|card number|номер карт|оплатить|payment", RegexOption.IGNORE_CASE)
            var visited = 0
            fun sensitive(node: AccessibilityNodeInfo, depth: Int): Boolean {
                // Incomplete inspection is not permission to send pixels.
                if (depth > 24 || ++visited > 420) return true
                if (isSecretField(node) || (node.isVisibleToUser && (isTextField(node) || pattern.containsMatchIn(nodeLabel(node))))) return true
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    val blocked = try { sensitive(child, depth + 1) } finally { child.recycle() }
                    if (blocked) return true
                }
                return false
            }
            return window.id.takeUnless { sensitive(root, 0) }
        } finally { root.recycle() }
    }

    /** Android 14+ window-scoped capture. At most a small JPEG, never stored on disk. */
    fun captureScreenshotJpeg(): ByteArray? {
        if (Build.VERSION.SDK_INT < 34) return null
        val windowId = eligibleVisionWindow() ?: return null
        val resultBytes = AtomicReference<ByteArray?>(null)
        val latch = CountDownLatch(1)
        return try {
            takeScreenshotOfWindow(windowId, Executor { it.run() }, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val hardware = screenshot.hardwareBuffer
                    try {
                        val source = Bitmap.wrapHardwareBuffer(hardware, screenshot.colorSpace)
                        val bitmap = source?.copy(Bitmap.Config.ARGB_8888, false)
                        source?.recycle()
                        if (bitmap != null) {
                            val scale = minOf(1f, 960f / maxOf(bitmap.width, bitmap.height))
                            val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bitmap,
                                (bitmap.width * scale).toInt().coerceAtLeast(1),
                                (bitmap.height * scale).toInt().coerceAtLeast(1), true) else bitmap
                            try {
                                val output = ByteArrayOutputStream()
                                scaled.compress(Bitmap.CompressFormat.JPEG, 62, output)
                                resultBytes.set(output.toByteArray().takeIf { it.size <= 150_000 })
                            } finally {
                                if (scaled !== bitmap) scaled.recycle()
                                bitmap.recycle()
                            }
                        }
                    } catch (_: Exception) { } finally { hardware.close(); latch.countDown() }
                }
                override fun onFailure(errorCode: Int) { latch.countDown() }
            })
            if (!latch.await(1800, TimeUnit.MILLISECONDS) || eligibleVisionWindow() != windowId) null else resultBytes.get()
        } catch (_: Exception) { null }
    }

    private fun nodeLabel(node: AccessibilityNodeInfo): String = (
        if (isTextField(node)) node.hintText?.toString()?.takeIf { it.isNotBlank() }
            ?: node.text?.toString()?.takeIf { node.isShowingHintText && it.isNotBlank() }
            ?: node.contentDescription?.toString()?.takeUnless { it == node.text?.toString() }
        else node.text?.toString()?.takeIf { it.isNotBlank() } ?: node.contentDescription?.toString()
    ).orEmpty().replace(Regex("[\\r\\n]+"), " ").trim()

    /** Opaque, position-bound reference: no guessing or stale index reuse on a different viewport. */
    private fun nodeRef(node: AccessibilityNodeInfo, path: String): String {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val identity = listOf(node.packageName, node.className, path, rect.toShortString(), nodeLabel(node)).joinToString("|")
        return "@ui:" + java.security.MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8)).take(8).joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun walkVisible(root: AccessibilityNodeInfo, includeSecret: Boolean = false, visit: (AccessibilityNodeInfo, String) -> Unit): Boolean {
        var visited = 0
        var complete = true
        fun walk(node: AccessibilityNodeInfo, path: String, depth: Int) {
            if (depth > 24 || visited++ >= 420) { complete = false; return }
            if (node.isVisibleToUser && (includeSecret || !isSecretField(node))) visit(node, path)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                if (child == null) { complete = false; continue }
                try { walk(child, "$path.$i", depth + 1) } finally { child.recycle() }
                if (visited >= 420 && i + 1 < node.childCount) { complete = false; break }
            }
        }
        walk(root, "0", 0)
        return complete
    }

    /** A bounded, ordered accessibility tree. Input focus/value state is visible,
     * but the editable text itself (including private drafts) is never exported. */
    fun dump(): String {
        val root = safeUiRoot() ?: return ""
        val pkg = root.packageName?.toString()?.lowercase().orEmpty()
        val fields = mutableListOf<String>()
        val labels = mutableListOf<String>()
        val inputFocus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        var focusFound = false
        var labelChars = 0
        try {
            walkVisible(root) { node, path ->
                val label = nodeLabel(node)
                val position = node.collectionItemInfo?.let { " [строка ${it.rowIndex + 1}]" }.orEmpty()
                if (isTextField(node) && node.isEnabled && !sensitiveInputLabel.containsMatchIn(label)) {
                    val focused = node.isFocused || node == inputFocus
                    if (fields.size < 12 || focused) {
                        val hasValue = !node.isShowingHintText && !node.text.isNullOrEmpty()
                        val line = nodeRef(node, path) + " " + AgentLoopGuard.fieldState(focused, hasValue) + " " + label.take(70)
                        if (focused) { fields.add(0, line); focusFound = true } else fields.add(line)
                    }
                } else if (!isTextField(node) && labelChars < 2800) {
                    val line = if (label.isNotBlank() && !label.contains("password", true) &&
                        !label.contains("парол", true) && !label.contains("verification code", true)) {
                        val role = when {
                            !node.isEnabled -> "[недоступно]"
                            node.isClickable -> "[кнопка]"
                            node.isScrollable -> "[список]"
                            node.isCheckable -> if (node.isChecked) "[включено]" else "[выключено]"
                            else -> "[текст]"
                        }
                        nodeRef(node, path) + " " + role + position + " " + label.take(90)
                    } else if (node.isScrollable) "[прокручиваемый список]" else ""
                    if (line.isNotEmpty()) { labels.add(line); labelChars += line.length + 1 }
                }
            }
            if (!focusFound && inputFocus != null && eligibleField(inputFocus)) {
                // A virtual focused field may not appear in the bounded tree.
                // Expose its state, not a fabricated actionable reference.
                fields.add(0, AgentLoopGuard.fieldState(true,
                    !inputFocus.isShowingHintText && !inputFocus.text.isNullOrEmpty()) + " " + nodeLabel(inputFocus).take(70))
            }
        } finally { inputFocus?.recycle(); root.recycle() }
        val sb = StringBuilder().append("Приложение: ").append(pkg).append('\n')
        // Important fields are always visible in the bounded report, even
        // when a large list precedes them in the accessibility tree.
        for (line in fields + labels) {
            if (sb.length + line.length + 1 > 3000) break
            sb.append(line).append('\n')
        }
        return sb.toString()
    }

    private val sensitiveInputLabel = Regex("password|парол|pin.?code|пин.?код|verification code|код подтверж|otp|cvv|card number|номер карт", RegexOption.IGNORE_CASE)

    private val forbiddenTarget = Regex(
        "отправ|send|оплат|pay|перевод|перевест|transfer|удал|delete|купить|buy|заказать|подтверд|confirm|парол|password|wyślij|zapłać|usuń|kup|potwierdź|позвон|вызов|звонок|videocall|video call|voice call|\\bcall\\b|zadzwoń",
        RegexOption.IGNORE_CASE
    )

    private data class TargetHit(val node: AccessibilityNodeInfo, val ref: String)

    /** Resolve only visible, enabled nodes. The same normalization used by the
     * planner handles whitespace and known presence suffixes, never substrings. */
    private fun exactTarget(root: AccessibilityNodeInfo, text: String): TargetHit? {
        if (forbiddenTarget.containsMatchIn(text)) return null
        val ref = if (text.startsWith("@ui:")) {
            if (!Regex("^@ui:[0-9a-f]{16}$").matches(text)) return null
            text
        } else {
            val candidates = mutableListOf<AgentVisibleTarget.Candidate>()
            walkVisible(root) { node, path ->
                val label = nodeLabel(node)
                if (node.isEnabled && label.isNotBlank() &&
                    !forbiddenTarget.containsMatchIn(label) && !sensitiveInputLabel.containsMatchIn(label)) {
                    candidates.add(AgentVisibleTarget.Candidate(nodeRef(node, path), label))
                }
            }
            AgentVisibleTarget.resolve(text, candidates).ref ?: return null
        }
        val hits = mutableListOf<AccessibilityNodeInfo>()
        walkVisible(root) { node, path ->
            if (node.isEnabled && (nodeLabel(node).isNotBlank() || isTextField(node)) && nodeRef(node, path) == ref &&
                !forbiddenTarget.containsMatchIn(nodeLabel(node)) && !sensitiveInputLabel.containsMatchIn(nodeLabel(node))) {
                hits.add(AccessibilityNodeInfo.obtain(node))
            }
        }
        val hit = hits.singleOrNull()
        if (hit == null) { hits.forEach { it.recycle() }; return null }
        return TargetHit(hit, ref)
    }

    /** Android documents a direct tap fallback for clickable accessible nodes
     * whose ACTION_CLICK fails. Never accept coordinates from the model.
     * Re-resolve the exact node, ensure the same app/bounds and no higher
     * window or protected control at the point, then dispatch at most once. */
    private fun verifiedTap(ref: String, windowId: Int, expectedBounds: Rect): Boolean {
        val root = safeUiRoot() ?: return false
        try {
            if (root.windowId != windowId) return false
            val hit = exactTarget(root, ref) ?: return false
            val target = hit.node
            val bounds = Rect()
            val clickable: Boolean
            try {
                target.getBoundsInScreen(bounds)
                if (bounds != expectedBounds || bounds.isEmpty || isTextField(target)) return false
                val x = bounds.centerX()
                val y = bounds.centerY()
                // Require a visible clickable ancestor at the actual point.
                // The selected label may be a non-clickable child of a row.
                var n: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(target)
                var found = false
                while (n != null) {
                    val current = n
                    try {
                        if (forbiddenTarget.containsMatchIn(nodeLabel(current)) || isSecretField(current)) return false
                        val r = Rect().apply { current.getBoundsInScreen(this) }
                        if (current.isEnabled && current.isVisibleToUser && r.contains(x, y) &&
                            (current.isClickable || current.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK })) {
                            found = true; break
                        }
                        n = current.parent
                    } finally { current.recycle() }
                }
                clickable = found
                if (!clickable) return false
            } finally { target.recycle() }
            val x = bounds.centerX()
            val y = bounds.centerY()
            val allWindows = windows
            val window = allWindows.singleOrNull { it.id == windowId } ?: return false
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION || (!window.isFocused && !window.isActive)) return false
            if (Build.VERSION.SDK_INT >= 30 && window.displayId != android.view.Display.DEFAULT_DISPLAY) return false
            val windowBounds = Rect().apply { window.getBoundsInScreen(this) }
            if (!windowBounds.contains(x, y) || bounds.height() > windowBounds.height() / 2) return false
            if (allWindows.any { other ->
                    other.id != window.id && other.layer > window.layer &&
                    Rect().apply { other.getBoundsInScreen(this) }.contains(x, y)
                }) return false
            var dangerousOverlap = false
            val inspected = walkVisible(root, includeSecret = true) { node, _ ->
                if (!dangerousOverlap && Rect().apply { node.getBoundsInScreen(this) }.contains(x, y)) {
                    val label = nodeLabel(node)
                    if (forbiddenTarget.containsMatchIn(label) || sensitiveInputLabel.containsMatchIn(label) ||
                        isSecretField(node) || isTextField(node)) dangerousOverlap = true
                }
            }
            if (!inspected || dangerousOverlap) return false
            // Last check: the same focused application is still present.
            val current = safeUiRoot() ?: return false
            val same = try {
                if (current.windowId != windowId) false
                else {
                    val latest = exactTarget(current, ref)
                    if (latest == null) false
                    else try {
                        Rect().apply { latest.node.getBoundsInScreen(this) } == bounds
                    } finally { latest.node.recycle() }
                }
            } finally { current.recycle() }
            if (!same) return false
            return gesture(x.toFloat(), y.toFloat(), null, null, 65)
        } finally { root.recycle() }
    }

    private fun performTarget(text: String, long: Boolean): String {
        if (forbiddenTarget.containsMatchIn(text)) return "действие заблокировано: запрещённая цель"
        val root = safeUiRoot() ?: return "действие заблокировано: активный экран недоступен или защищён"
        val windowId = root.windowId
        val hit = try { exactTarget(root, text) } finally { root.recycle() }
            ?: return "действие не выполнено: точный элемент отсутствует, недоступен или неоднозначен"
        val target = hit.node
        val bounds = Rect().apply { target.getBoundsInScreen(this) }
        var n: AccessibilityNodeInfo? = target
        while (n != null) {
            val current = n
            try {
                if (forbiddenTarget.containsMatchIn(nodeLabel(current))) return "действие заблокировано: запрещённая цель"
                if (isTextField(current)) {
                    if (long || isSecretField(current) || sensitiveInputLabel.containsMatchIn(nodeLabel(current)))
                        return "действие заблокировано: защищённое поле"
                    if (current.isFocused) return "поле уже в фокусе"
                    return if (current.performAction(AccessibilityNodeInfo.ACTION_FOCUS) ||
                        current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) "поле сфокусировано"
                    else "действие не выполнено: Android отклонил фокус поля"
                }
                val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
                if (current.isEnabled && current.isVisibleToUser &&
                    (current.actionList.any { it.id == action } || (!long && current.isClickable) || (long && current.isLongClickable))) {
                    if (current.performAction(action)) return "нажатие принято Android"
                    if (!long && verifiedTap(hit.ref, windowId, bounds))
                        return "нажатие по подтверждённому элементу передано Android; проверь новый экран"
                    return "действие не выполнено: Android отклонил нажатие, резервный тап недоступен"
                }
                n = current.parent
            } finally { current.recycle() }
        }
        return "действие не выполнено: у элемента нет доступного действия нажатия"
    }

    fun clickResult(text: String): String = performTarget(text, false)

    private fun eligibleField(node: AccessibilityNodeInfo): Boolean =
        node.isEnabled && node.isVisibleToUser && isTextField(node) && !isSecretField(node) &&
            !sensitiveInputLabel.containsMatchIn(nodeLabel(node))

    private fun findEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val fields = mutableListOf<AccessibilityNodeInfo>()
        walkVisible(root) { node, _ ->
            if (eligibleField(node)) fields.add(AccessibilityNodeInfo.obtain(node))
        }
        if (fields.size == 1) return fields[0]
        fields.forEach { it.recycle() }
        return null
    }

    /** ACTION_SET_TEXT only, never clipboard/IME submit. Verify locally;
     * report status without exporting any text already present in the field. */
    fun typeTextResult(text: String): String {
        val root = safeUiRoot() ?: return "действие заблокировано: активный экран недоступен или защищён"
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && isTextField(focused) && (isSecretField(focused) || sensitiveInputLabel.containsMatchIn(nodeLabel(focused)))) {
            focused.recycle(); root.recycle()
            return "действие заблокировано: защищённое поле ввода"
        }
        val node = if (focused != null && eligibleField(focused)) focused
                   else { focused?.recycle(); findEditable(root) }
        if (node == null) {
            root.recycle()
            return "действие не выполнено: нет однозначного доступного поля ввода; выбери видимое поле или другой безопасный путь"
        }
        try {
            if (!node.isFocused) {
                val focusedOk = node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) ||
                    node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (!focusedOk) return "действие не выполнено: Android не смог сфокусировать поле ввода"
            }
            val b = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b))
                return "действие не выполнено: Android отклонил ввод текста в поле"
            // Verify against the requested text only on-device. Some apps
            // replace the node as search results arrive; then acceptance is
            // known, but exact value still needs a fresh observation.
            Thread.sleep(100)
            val verified = node.refresh() && !isSecretField(node) && node.text?.toString() == text
            return if (verified) "текст введён и подтверждён в поле; не повторяй ввод, проверь результаты на новом экране"
                else "Android принял действие ввода; проверь результаты на новом экране, точный текст скрыт"
        } finally { node.recycle(); root.recycle() }
    }

    fun enter(): Boolean {
        val root = safeUiRoot() ?: return false
        try {
            val pkg = root.packageName?.toString()?.lowercase().orEmpty()
            if (listOf("telegram", "whatsapp", "viber", "messenger", "signal", "discord", "kumar", "instagram", "mms").any { pkg.contains(it) }) return false
            val focus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            val node = if (focus != null && eligibleField(focus)) focus else { focus?.recycle(); findEditable(root) } ?: return false
            try {
                if (!Regex("поиск|search|szukaj|buscar|recherche|suche", RegexOption.IGNORE_CASE).containsMatchIn(nodeLabel(node))) return false
                if (Build.VERSION.SDK_INT >= 30) return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                return false
            } finally { node.recycle() }
        } finally { root.recycle() }
    }

    fun longPressResult(text: String): String = performTarget(text, true)

    fun swipe(direction: String): Boolean {
        if (rejectProtectedAction()) return false
        val m = resources.displayMetrics
        val cx = m.widthPixels / 2f
        val cy = m.heightPixels / 2f
        val (x1, y1, x2, y2) = when (direction) {
            "up" -> listOf(cx, m.heightPixels * 0.78f, cx, m.heightPixels * 0.28f)
            "down" -> listOf(cx, m.heightPixels * 0.28f, cx, m.heightPixels * 0.78f)
            "left" -> listOf(m.widthPixels * 0.82f, cy, m.widthPixels * 0.18f, cy)
            "right" -> listOf(m.widthPixels * 0.18f, cy, m.widthPixels * 0.82f, cy)
            else -> return false
        }
        return gesture(x1, y1, x2, y2, 350)
    }

    fun scroll(down: Boolean): Boolean {
        val root = safeUiRoot() ?: return false
        val containers = mutableListOf<AccessibilityNodeInfo>()
        try {
            walkVisible(root) { node, _ ->
                if (node.isScrollable && node.isEnabled) containers.add(AccessibilityNodeInfo.obtain(node))
            }
        } finally { root.recycle() }
        val count = containers.size
        if (count > 0) {
            try {
                if (count != 1) return false
                return containers[0].performAction(
                    if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                )
            } finally { containers.forEach { it.recycle() } }
        }
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        val from = m.heightPixels * (if (down) 0.7f else 0.3f)
        val to = m.heightPixels * (if (down) 0.3f else 0.7f)
        return gesture(x, from, x, to, 350)
    }

    fun global(action: Int): Boolean {
        if (rejectProtectedAction()) return false
        return performGlobalAction(action)
    }

    private fun gesture(x1: Float, y1: Float, x2: Float?, y2: Float?, duration: Long): Boolean {
        val p = Path()
        p.moveTo(x1, y1)
        if (x2 != null && y2 != null) p.lineTo(x2, y2)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, duration))
            .build()
        val latch = CountDownLatch(1)
        var ok = false
        val sent = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                ok = true
                latch.countDown()
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                latch.countDown()
            }
        }, null)
        if (!sent) return false
        latch.await(3, TimeUnit.SECONDS)
        return ok
    }
}
