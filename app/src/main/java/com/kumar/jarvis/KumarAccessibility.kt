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

    /** Also block screenshots of browser pages or apps with an active password field. */
    private fun hasPasswordField(root: AccessibilityNodeInfo?): Boolean {
        if (root == null) return false
        var visited = 0
        fun inspect(node: AccessibilityNodeInfo, depth: Int): Boolean {
            if (depth > 20 || visited++ >= 250) return false
            if (node.isPassword) return true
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

    fun isProtectedApp(): Boolean = isProtectedWindow(rootInActiveWindow)

    private fun rejectProtectedAction(): Boolean {
        val root = rootInActiveWindow
        val protectedScreen = root == null || isProtectedWindow(root) || hasPasswordField(root) ||
            getSystemService(android.os.PowerManager::class.java)?.isInteractive != true ||
            getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == true
        if (!AgentLoopGuard.shouldBlockProtectedInteraction(protectedScreen)) return false
        Bus.log("🛡️ Действие заблокировано на защищённом экране или экране с паролем.")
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
                if (node.isPassword || (node.isVisibleToUser && (node.isEditable || pattern.containsMatchIn(nodeLabel(node))))) return true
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
        if (node.isEditable) node.hintText?.toString()?.takeIf { it.isNotBlank() }
            ?: node.contentDescription?.toString()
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

    private fun walkVisible(root: AccessibilityNodeInfo, visit: (AccessibilityNodeInfo, String) -> Unit) {
        var visited = 0
        fun walk(node: AccessibilityNodeInfo, path: String, depth: Int) {
            if (depth > 24 || visited++ >= 420) return
            if (node.isVisibleToUser && !node.isPassword) visit(node, path)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try { walk(child, "$path.$i", depth + 1) } finally { child.recycle() }
                if (visited >= 420) break
            }
        }
        walk(root, "0", 0)
    }

    /** A bounded, ordered accessibility tree: labels, roles and list positions, never editable text. */
    fun dump(): String {
        if (getSystemService(android.os.PowerManager::class.java)?.isInteractive != true ||
            getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == true) return ""
        val root = rootInActiveWindow ?: return ""
        val pkg = root.packageName?.toString()?.lowercase().orEmpty()
        if (isProtectedWindow(root) || hasPasswordField(root)) return ""
        val sb = StringBuilder().append("Приложение: ").append(pkg).append('\n')
        try {
            walkVisible(root) { node, path ->
                if (sb.length > 2800) return@walkVisible
                val label = nodeLabel(node)
                val position = node.collectionItemInfo?.let { " [строка ${it.rowIndex + 1}]" }.orEmpty()
                if (node.isEditable) sb.append(nodeRef(node, path)).append(" [поле ввода, текст скрыт] ").append(label.take(70)).append('\n')
                else if (label.isNotBlank() && !label.contains("password", true) &&
                    !label.contains("парол", true) && !label.contains("verification code", true)) {
                    val role = when {
                        node.isClickable -> "[кнопка]"
                        node.isScrollable -> "[список]"
                        node.isCheckable -> if (node.isChecked) "[включено]" else "[выключено]"
                        else -> "[текст]"
                    }
                    sb.append(nodeRef(node, path)).append(' ').append(role).append(position).append(' ').append(label.take(90)).append('\n')
                } else if (node.isScrollable) sb.append("[прокручиваемый список]\n")
            }
        } finally { root.recycle() }
        return sb.toString().take(3000)
    }

    private val forbiddenTarget = Regex(
        "отправ|send|оплат|pay|перевод|перевест|transfer|удал|delete|купить|buy|заказать|подтверд|confirm|парол|password|wyślij|zapłać|usuń|kup|potwierdź",
        RegexOption.IGNORE_CASE
    )

    /** References resolve only against the current tree. Text must be an unambiguous exact match. */
    private fun exactTarget(root: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? {
        if (forbiddenTarget.containsMatchIn(text)) return null
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        val isRef = text.startsWith("@ui:")
        walkVisible(root) { node, path ->
            val label = nodeLabel(node)
            if (node.isEnabled && (label.isNotBlank() || (node.isEditable && isRef)) &&
                !forbiddenTarget.containsMatchIn(label) &&
                (if (isRef) nodeRef(node, path) == text else label.equals(text.trim(), true))) {
                nodes.add(AccessibilityNodeInfo.obtain(node))
            }
        }
        if (nodes.size == 1) return nodes[0]
        nodes.forEach { it.recycle() }
        return null
    }

    private fun performTarget(text: String, long: Boolean): Boolean {
        if (rejectProtectedAction()) return false
        val root = rootInActiveWindow ?: return false
        val target = try { exactTarget(root, text) } finally { root.recycle() } ?: return false
        var n: AccessibilityNodeInfo? = target
        while (n != null) {
            val current = n
            try {
                if (forbiddenTarget.containsMatchIn(nodeLabel(current))) return false
                if (current.isEditable) {
                    if (long) return false
                    return current.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                }
                val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
                if (current.isEnabled && current.isVisibleToUser && current.actionList.any { it.id == action }) {
                    return current.performAction(action)
                }
                n = current.parent
            } finally { current.recycle() }
        }
        return false
    }

    fun click(text: String): Boolean = performTarget(text, false)

    private fun findEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val fields = mutableListOf<AccessibilityNodeInfo>()
        walkVisible(root) { node, _ ->
            if (node.isEditable && node.isEnabled && !node.isPassword) fields.add(AccessibilityNodeInfo.obtain(node))
        }
        if (fields.size == 1) return fields[0]
        fields.forEach { it.recycle() }
        return null
    }

    fun typeText(text: String): Boolean {
        if (rejectProtectedAction()) return false
        val root = rootInActiveWindow ?: return false
        val node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable && it.isVisibleToUser } ?: findEditable(root) ?: return false
        if (node.isPassword) {
            Bus.log("🛡️ Ввод в поле пароля заблокирован.")
            return false
        }
        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    fun enter(): Boolean {
        if (rejectProtectedAction()) return false
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString()?.lowercase().orEmpty()
        if (listOf("telegram", "whatsapp", "viber", "messenger", "signal", "discord", "kumar", "instagram", "mms").any { pkg.contains(it) }) return false
        val node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable && it.isVisibleToUser } ?: findEditable(root) ?: return false
        if (node.isPassword) {
            Bus.log("🛡️ Отправка формы из поля пароля заблокирована.")
            return false
        }
        if (!Regex("поиск|search|szukaj|buscar|recherche|suche", RegexOption.IGNORE_CASE).containsMatchIn(nodeLabel(node))) return false
        if (Build.VERSION.SDK_INT >= 30) {
            return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return false
    }

    fun longPress(text: String): Boolean = performTarget(text, true)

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
        if (rejectProtectedAction()) return false
        val root = rootInActiveWindow ?: return false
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
