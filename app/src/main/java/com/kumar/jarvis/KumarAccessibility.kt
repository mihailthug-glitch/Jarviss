package com.kumar.jarvis

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

    fun isProtectedApp(): Boolean = isProtectedWindow(rootInActiveWindow)

    private fun rejectProtectedAction(): Boolean {
        if (!isProtectedApp()) return false
        Bus.log("🛡️ Действие заблокировано в финансовом приложении или аутентификаторе.")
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

    /** Текст экрана для ИИ: кнопки, поля, подписи. */
    fun dump(): String {
        val root = rootInActiveWindow ?: return "(экран недоступен)"
        val pkg = root.packageName?.toString()?.lowercase().orEmpty()
        if (isProtectedWindow(root)) return "(защищённое приложение: данные экрана не передаются и управление заблокировано)"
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

    fun scroll(down: Boolean): Boolean {
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        val from = m.heightPixels * (if (down) 0.7f else 0.3f)
        val to = m.heightPixels * (if (down) 0.3f else 0.7f)
        return gesture(x, from, x, to, 350)
    }

    fun global(action: Int): Boolean = performGlobalAction(action)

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
