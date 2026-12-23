package com.gnsic.eleventhsec.ui

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import android.widget.EditText
import androidx.test.platform.app.InstrumentationRegistry
import com.gnsic.eleventhsec.TestOutput
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.data.Projects
import com.gnsic.eleventhsec.ui.editor.EditorActivity
import org.junit.Assert.fail

/** Ekrana gerçek dokunuşlar gönderir. Düğmeleri ekran okuyucunun gördüğü adlarıyla bulur. */
class Ui {
    val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    val context = instrumentation.targetContext!!

    fun string(id: Int, vararg args: Any): String = context.getString(id, *args)

    fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    fun open(project: Project): EditorActivity {
        Projects.of(context).store.save(project)
        val intent = EditorActivity.intent(context, project.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return instrumentation.startActivitySync(intent) as EditorActivity
    }

    fun close(activity: Activity?) {
        if (activity == null) return
        main { activity.finish() }
        waitUntil("ekran kapanmadı") { activity.isDestroyed }
    }

    /** [start] ile açılan [T] ekranı. */
    inline fun <reified T : Activity> opened(crossinline start: () -> Unit): T = watching(T::class.java) { monitor ->
        start()
        monitor.waitForActivityWithTimeout(20_000) as T? ?: throw AssertionError("${T::class.simpleName} açılmadı")
    }

    /**
     * [block] sürerken açılan [type] ekranlarını izler. İzleyici sonunda kaldırılır: Android bir açılışı yalnızca
     * ilk eşleşen izleyiciye sayar, unutulan izleyici sonraki testlerin sayacını çalar.
     */
    fun <T> watching(type: Class<out Activity>, block: (Instrumentation.ActivityMonitor) -> T): T {
        val monitor = instrumentation.addMonitor(type.name, null, false)
        try {
            return block(monitor)
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    /** [condition] ana iş parçacığında sağlanana kadar bekler. */
    fun waitUntil(message: String, timeoutMs: Long = 20_000, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (!main(condition)) {
            if (SystemClock.uptimeMillis() > end) fail(message)
            SystemClock.sleep(50)
        }
    }

    // --- düğmeler

    fun tap(id: Int) = tap(string(id))

    fun tap(text: String) {
        val at = bounds(text) ?: throw AssertionError("ekranda yok: $text").also { shot("hata") }
        tap(at.exactCenterX(), at.exactCenterY())
    }

    /** Kaydırılan bir bölümde kalan düğmeyi görünür yapar, sonra dokunur. */
    fun scrollAndTap(id: Int) {
        val node = automation.rootInActiveWindow?.let { root -> search(root, string(id)) { true } }
            ?: throw AssertionError("ekranda yok: ${string(id)}")
        node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
        tap(id)
    }

    fun isShown(text: String): Boolean = find(text) != null

    fun waitFor(text: String) {
        bounds(text) ?: throw AssertionError("ekranda yok: $text").also { shot("hata") }
    }

    fun isEnabled(text: String): Boolean = find(text)?.isEnabled ?: false

    /** [text] görünüp yeri sabitlenene kadar bekler. */
    private fun bounds(text: String): Rect? {
        val end = SystemClock.uptimeMillis() + 15_000
        var last: Rect? = null
        while (SystemClock.uptimeMillis() < end) {
            val now = find(text)?.let { node -> Rect().also(node::getBoundsInScreen) }
            if (now != null && now == last && !now.isEmpty) return now
            if (now == null) closeStuckApp()
            last = now
            SystemClock.sleep(60)
        }
        return null
    }

    /**
     * Emülatörün ana ekranı açılışta takılırsa Android'in "yanıt vermiyor" penceresi, ana ekran toparlansa bile
     * bütün testlerin üstünde kalır; takılan uygulama kapatılır. Bizim uygulamamızın takılmasını gizlemez:
     * testler onun sürecinde koşar, o kapanırsa koşu da başarısız olur.
     */
    private fun closeStuckApp() {
        automation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId("android:id/aerr_close")
            ?.forEach { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
    }

    /** Bir pencerenin başlığı ile düğmesi aynı adı taşıyabilir; düğme önceliklidir. */
    private fun find(text: String): AccessibilityNodeInfo? = automation.rootInActiveWindow?.let { root ->
        search(root, text) { it.isVisibleToUser && it.isClickable } ?: search(root, text) { it.isVisibleToUser }
    }

    private fun search(node: AccessibilityNodeInfo, text: String, wanted: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if ((node.text?.toString() == text || node.contentDescription?.toString() == text) && wanted(node)) return node
        for (i in 0 until node.childCount) node.getChild(i)?.let { child -> search(child, text, wanted) }?.let { return it }
        return null
    }

    /** Klavyeden yazar. Yeni açılan pencere, göründükten biraz sonra odaklanır; o arada basılan tuşlar kaybolur. */
    fun type(text: String) {
        waitUntil("yazılacak alan odaklanmadı") {
            WindowInspector.getGlobalWindowViews().any { it.hasWindowFocus() && it.findFocus() is EditText }
        }
        instrumentation.sendStringSync(text)
    }

    fun back() {
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        instrumentation.waitForIdleSync()
    }

    // --- parmak

    fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        // Beklemeden gönderilir; yavaş emülatörde dokunuş "basılı tutma" sayılmasın.
        send(down, MotionEvent.ACTION_DOWN, listOf(PointF(x, y)), wait = false)
        send(down, MotionEvent.ACTION_UP, listOf(PointF(x, y)))
        instrumentation.waitForIdleSync()
    }

    /** [from] noktasından [to] noktasına sürükler; [holdMs] verilirse önce basılı tutar. */
    fun drag(from: PointF, to: PointF, holdMs: Long = 0, steps: Int = 12, before: () -> Unit = {}) = gesture(from, to, steps, holdMs, before)

    private fun gesture(from: PointF, to: PointF, steps: Int, holdMs: Long = 0, beforeRelease: () -> Unit = {}) {
        val down = SystemClock.uptimeMillis()
        send(down, MotionEvent.ACTION_DOWN, listOf(from))
        if (holdMs > 0) SystemClock.sleep(holdMs)
        // Olaylar gerçek ekrandaki gibi 10 ms arayla: Android, ekran tazelenirken parmağın gideceği yeri tahmin edip
        // birkaç piksel ileriyi bildirir. Yavaş emülatörde de aynısı olsun.
        val start = SystemClock.uptimeMillis()
        for (i in 1..steps) {
            val at = minOf(start + i * 10, SystemClock.uptimeMillis())
            send(down, MotionEvent.ACTION_MOVE, listOf(between(from, to, i / steps.toFloat())), at = at)
        }
        // Parmak aynı noktada kalırsa son tahmin hiç düzeltilmez; gerçek parmak gibi yavaşça yerine otursun.
        // Hız da sıfırlanır, bırakınca savrulma olmaz.
        if (steps > 0) for (away in 2 downTo 0) {
            SystemClock.sleep(60)
            send(down, MotionEvent.ACTION_MOVE, listOf(PointF(to.x + away, to.y)))
        }
        beforeRelease()
        send(down, MotionEvent.ACTION_UP, listOf(to))
        instrumentation.waitForIdleSync()
    }

    /** İki parmak: her parmak kendi başlangıcından kendi bitişine gider. */
    fun pinch(from: Pair<PointF, PointF>, to: Pair<PointF, PointF>, steps: Int = 12) {
        val down = SystemClock.uptimeMillis()
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(down, MotionEvent.ACTION_DOWN, listOf(from.first))
        send(down, MotionEvent.ACTION_POINTER_DOWN or second, from.toList())
        for (i in 1..steps) {
            val t = i / steps.toFloat()
            send(down, MotionEvent.ACTION_MOVE, listOf(between(from.first, to.first, t), between(from.second, to.second, t)))
        }
        send(down, MotionEvent.ACTION_POINTER_UP or second, to.toList())
        send(down, MotionEvent.ACTION_UP, listOf(to.first))
        instrumentation.waitForIdleSync()
    }

    private fun between(a: PointF, b: PointF, t: Float) = PointF(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

    private fun send(down: Long, action: Int, points: List<PointF>, wait: Boolean = true, at: Long = SystemClock.uptimeMillis()) {
        val event = event(down, action, points.indices.associateWith(points::get), at)
        check(automation.injectInputEvent(event, wait)) { "dokunma gönderilemedi" }
        event.recycle()
    }

    /** [fingers]: parmağın numarası ve yeri. */
    private fun event(down: Long, action: Int, fingers: Map<Int, PointF>, at: Long): MotionEvent {
        val properties = fingers.keys.map { finger ->
            MotionEvent.PointerProperties().apply {
                id = finger
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = fingers.values.map { point ->
            MotionEvent.PointerCoords().apply {
                x = point.x
                y = point.y
                pressure = 1f
                size = 1f
            }
        }
        return MotionEvent.obtain(
            down, at, action, fingers.size, properties.toTypedArray(), coords.toTypedArray(), 0, 0, 1f, 1f, 0, 0,
            InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
    }

    /**
     * [view] görünümüne doğrudan verilen parmaklar: sistemin hareketi yarıda kesmesi ve parmakların basıp kalkma
     * sırası gerçek dokunuşlarla denenemez. Noktalar görünümün içindedir.
     */
    inner class Fingers(private val view: View) {
        private val down = SystemClock.uptimeMillis()

        /** Android parmakları numara sırasıyla bildirir. */
        private val fingers = sortedMapOf<Int, PointF>()

        fun press(id: Int, at: PointF) {
            fingers[id] = at
            send(if (fingers.size == 1) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_POINTER_DOWN, id)
        }

        fun move(id: Int, to: PointF, steps: Int = 10) {
            val from = fingers.getValue(id)
            for (i in 1..steps) {
                fingers[id] = between(from, to, i / steps.toFloat())
                send(MotionEvent.ACTION_MOVE)
            }
        }

        fun lift(id: Int) {
            send(if (fingers.size == 1) MotionEvent.ACTION_UP else MotionEvent.ACTION_POINTER_UP, id)
            fingers -= id
        }

        /** Sistem hareketi devraldı. */
        fun cancel() = send(MotionEvent.ACTION_CANCEL)

        private fun send(action: Int, id: Int = fingers.firstKey()) {
            val index = fingers.keys.indexOf(id) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
            val event = event(down, action or index, fingers, SystemClock.uptimeMillis())
            main { view.dispatchTouchEvent(event) }
            event.recycle()
        }
    }

    // --- diğer

    inline fun <reified T : View> view(activity: Activity): T = main { child(activity.window.decorView, T::class.java) as T }

    fun child(view: View, type: Class<*>): View? {
        if (type.isInstance(view)) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) child(view.getChildAt(i), type)?.let { return it }
        return null
    }

    /** Görünümün içindeki bir noktanın ekrandaki yeri. */
    fun onScreen(view: View, x: Float, y: Float): PointF {
        val at = IntArray(2)
        main { view.getLocationOnScreen(at) }
        return PointF(at[0] + x, at[1] + y)
    }

    /** Dosya seçici yerine [uris] seçilmiş gibi yanıt verir. */
    fun answerPicker(vararg uris: Uri, during: () -> Unit) {
        val data = Intent().apply {
            clipData = android.content.ClipData.newRawUri("media", uris.first()).apply {
                for (uri in uris.drop(1)) addItem(android.content.ClipData.Item(uri))
            }
        }
        val filter = IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addDataType("*/*")
        }
        val monitor = instrumentation.addMonitor(filter, Instrumentation.ActivityResult(Activity.RESULT_OK, data), true)
        try {
            during()
            waitUntil("dosya seçici açılmadı") { monitor.hits > 0 }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    fun shotOfNotifications(name: String) {
        automation.executeShellCommand("cmd statusbar expand-notifications").close()
        SystemClock.sleep(3000)
        shot(name)
        automation.executeShellCommand("cmd statusbar collapse").close()
        SystemClock.sleep(1000)
    }

    /** İncelemek için ekran görüntüsü. */
    fun shot(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(250)
        val image = automation.takeScreenshot() ?: return
        TestOutput.file("shots/$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
