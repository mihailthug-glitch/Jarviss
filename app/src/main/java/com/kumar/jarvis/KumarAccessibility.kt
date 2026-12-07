package com.kumar.jarvis

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.view.Display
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
        private val protectedAppHints = listOf(
            "bank", "finance", "wallet", "revolut", "wise", "paypal", "payu", "blik",
            "bnp", "bnpparibas", "pkobp", "mbank", "m-bank", "ing", "santander",
            "authenticator", "1password", "bitwarden", "keepass", "dashlane", "nordpass",
            "protonpass", "lastpass", "keeper", "authy", "duo", "okta", "microsoftauthenticator",
            "metamask", "trustwallet", "coinbase", "binance", "kraken", "phantom", "exodus",
            "ledger", "rabby", "bybit", "okx", "cashapp", "venmo", "zelle", "stripe",
            "square", "adyen", "klarna", "afterpay", "affirm", "monzo", "n26", "bunq"
        )
    }

    private fun isProtectedWindow(root: AccessibilityNodeInfo?): Boolean {
        val pkg = root?.packageName?.toString()?.lowercase().orEmpty()
        return pkg.isNotBlank() && protectedAppHints.any { pkg.contains(it) }
    }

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
        val protectedScreen = root == null || isProtectedWindow(root) || hasPasswordField(root)
        if (!AgentLoopGuard.shouldBlockProtectedInteraction(protectedScreen)) return false
        Bus.log("🛡️ Действие заблокировано на защищённом экране или экране с паролем.")
        return true
    }


    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Bus.log("Спец. возможности подключены ✅")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    /**
     * Снимок экрана для визуального анализа. Вызывается только когда пользователь
     * включил передачу контекста экрана. Пароли и защищённые приложения не снимаются.
     */
    fun captureScreenshotJpeg(): ByteArray? {
        if (Build.VERSION.SDK_INT < 30) return null
        val root = rootInActiveWindow ?: return null
        if (isProtectedWindow(root) || hasPasswordField(root)) return null
        val resultBytes = AtomicReference<ByteArray?>(null)
        val latch = CountDownLatch(1)
        return try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                Executor { command -> command.run() },
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        try {
                            val hardware = screenshot.hardwareBuffer
                            val source = Bitmap.wrapHardwareBuffer(hardware, screenshot.colorSpace)
                            val bitmap = source?.copy(Bitmap.Config.ARGB_8888, false)
                            source?.recycle()
                            if (bitmap != null) {
                                val maxSide = 1280
                                val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
                                val scaled = if (scale < 1f) {
                                    Bitmap.createScaledBitmap(
                                        bitmap,
                                        (bitmap.width * scale).toInt().coerceAtLeast(1),
                                        (bitmap.height * scale).toInt().coerceAtLeast(1),
                                        true
                                    )
                                } else bitmap
                                val output = ByteArrayOutputStream()
                                scaled.compress(Bitmap.CompressFormat.JPEG, 65, output)
                                resultBytes.set(output.toByteArray().takeIf { it.size <= 180_000 })
                                if (scaled !== bitmap) scaled.recycle()
                                bitmap.recycle()
                            }
                            hardware.close()
                        } catch (_: Exception) {
                            try { screenshot.hardwareBuffer.close() } catch (_: Exception) { }
                        } finally {
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        latch.countDown()
                    }
                }
            )
            if (!latch.await(1800, TimeUnit.MILLISECONDS)) null else resultBytes.get()
        } catch (_: Exception) {
            null
        }
    }

    /** Текст экрана для ИИ: кнопки, поля, подписи. */
    fun dump(): String {
        val root = rootInActiveWindow ?: return "(экран недоступен)"
        val pkg = root.packageName?.toString()?.lowercase().orEmpty()
        if (isProtectedWindow(root)) return "(защищённое приложение: данные экрана не передаются и управление заблокировано)"
        if (hasPasswordField(root)) return "(экран с полем пароля: данные экрана не передаются)"
        val sb = StringBuilder().append("Приложение: ").append(pkg).append('\n')
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || sb.length > 1800) return
            if (n.isVisibleToUser && !n.isPassword) {
                val t = n.text?.toString() ?: n.contentDescription?.toString()
                if (!t.isNullOrBlank() && !t.contains("password", true) &&
                    !t.contains("парол", true) && !t.contains("verification code", true)) {
                    if (n.isEditable) sb.append("[поле ввода, текст скрыт]\n")
                    else sb.append(if (n.isClickable) "[кнопка] " else "").append(t.take(70)).append('\n')
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)
        return sb.toString()
    }

    fun click(text: String): Boolean {
        if (rejectProtectedAction()) return false
        val root = rootInActiveWindow ?: return false
        val nodes = root.findAccessibilityNodeInfosByText(text)
        val target = nodes.firstOrNull { it.isVisibleToUser } ?: return false
        var n: AccessibilityNodeInfo? = target
        while (n != null && !n.isClickable) n = n.parent
        if (n != null) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val r = Rect()
        target.getBoundsInScreen(r)
        return gesture(r.centerX().toFloat(), r.centerY().toFloat(), null, null, 50)
    }

    private fun findEditable(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        if (root.isEditable && root.isVisibleToUser) return root
        for (i in 0 until root.childCount) {
            val f = findEditable(root.getChild(i))
            if (f != null) return f
        }
        return null
    }

    fun typeText(text: String): Boolean {
        if (rejectProtectedAction()) return false
        val root = rootInActiveWindow ?: return false
        val node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditable(root) ?: return false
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
        val node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditable(root) ?: return false
        if (node.isPassword) {
            Bus.log("🛡️ Отправка формы из поля пароля заблокирована.")
            return false
        }
        if (Build.VERSION.SDK_INT >= 30) {
            return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return false
    }

    fun longPress(text: String): Boolean {
        if (rejectProtectedAction()) return false
        val root = rootInActiveWindow ?: return false
        val target = root.findAccessibilityNodeInfosByText(text).firstOrNull { it.isVisibleToUser } ?: return false
        val bounds = Rect()
        target.getBoundsInScreen(bounds)
        if (bounds.width() <= 0 || bounds.height() <= 0) return false
        return gesture(bounds.centerX().toFloat(), bounds.centerY().toFloat(), null, null, 700)
    }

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
