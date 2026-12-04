// Multicord for Android. Copyright (C) 2026 Multicord contributors. AGPL-3.0-or-later, see LICENSE at the repo root.
package app.multicord.car

import android.app.Presentation
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.webkit.WebView
import app.multicord.Hub
import app.multicord.call.Call
import app.multicord.shell.ScreenLayout
import app.multicord.shell.Theme

/**
 * The pages on a car's screen, given the surface to draw on (Android Auto's map surface, from CarScreen): a
 * private virtual display renders into it, and a Presentation on it holds the same layout the phone's activity
 * has (ScreenLayout). The Hub moves the WebViews here whenever the phone's activity is not in front. Gestures
 * on the surface reach the pages as one finger's touches (CarGestures).
 *
 * The WebViews keep the density of the phone's screen they were made on wherever they are shown, so the
 * pages' display gets that density too (the pages' CSS pixels and the bar's dp agree), and it is [scale] times
 * the surface's size: the pages lay out on an ordinary display, and taps are scaled to it. It draws into a
 * TextureView, which shows it scaled on a second display of the surface's own size (the "frame"). Neither a
 * display larger than its surface (cropped, not scaled) nor pages scaled as views (Chromium took the window's
 * smaller frame for a keyboard over them) worked, and drawing onto the surface with GL from this process left
 * it taken after the process was killed (an update), so a restarted app could not draw on it again; a
 * display's hold on its surface is the system's, which lets go when the app dies.
 */
class CarDisplay(
    private val context: Context,
    private val hub: Hub,
    surface: Surface,
    width: Int,
    height: Int,
    carDpi: Int,
    /** Whether the car is in its night mode, for the "system" theme. */
    private val night: () -> Boolean,
    /** Asks for Android permissions on the phone; `done` gets those granted. */
    private val askPermissions: (List<String>, (Set<String>) -> Unit) -> Unit,
) {
    private val density = Resources.getSystem().displayMetrics.densityDpi
    val scale = layoutScale(width, height, density, carDpi)
    private val layoutWidth = (width * scale).toInt()
    private val layoutHeight = (height * scale).toInt()
    private var released = false
    /** The display on the surface, holding the TextureView that shows the pages' display. */
    private var frameDisplay: VirtualDisplay? = null
    private var frame: Presentation? = null
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var layout: ScreenLayout? = null
    private var theme = "system"
    private val gestures = CarGestures()
    /** The view and whether the shell page covered it, as last placed. */
    private var placed: Pair<WebView?, Boolean>? = null
    private val main = Handler(Looper.getMainLooper())
    /** The finger lifts once the scrolling stops. */
    private val lift = Runnable { touch(gestures.lift(SystemClock.uptimeMillis())) }

    /** What the Hub sees: a screen that shows the pages and has no pickers, browser or leaving of its own. */
    private val screen = object : Hub.Screen {
        override fun place(shell: WebView?, view: WebView?, shellFull: Boolean) {
            layout?.place(shell, view, shellFull)
            // The shell page over a chat view is its drawer: scrolls start in it unless a tap aims them (Android
            // Auto says not where they start); a tap from before the layout changed aims no more.
            if (view !== placed?.first || shellFull != placed?.second) gestures.forgetTap()
            placed = view to shellFull
            gestures.start = if (shellFull && view != null) drawerMiddle() else null
        }

        override fun pickDocuments(done: (List<String>) -> Unit): Boolean = false

        override fun openBrowser(url: String): Boolean = false

        override fun requestPermissions(permissions: List<String>, done: (Set<String>) -> Unit): Boolean {
            val held = permissions.filter { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }.toSet()
            if (held.size == permissions.size) done(held) else askPermissions(permissions) { granted -> done(held + granted) }
            return true
        }

        // Back past everything stays on the car's screen: there is nothing to leave to.
        override fun leave() {}

        override fun close() {}

        override fun inCall(call: Call?) {}

        override fun theme(theme: String) {
            this@CarDisplay.theme = theme
            paint()
        }

        override fun elsewhere(away: Boolean) {
            layout?.elsewhere(away)
        }
    }

    init {
        val manager = context.getSystemService(DisplayManager::class.java)
        // Private displays: only this app's windows, never mirrored anywhere else.
        val frameDisplay = manager.createVirtualDisplay("Multicord on a car's screen", width, height, carDpi.coerceAtLeast(1), surface, 0)
        this.frameDisplay = frameDisplay
        val frame = Presentation(context, frameDisplay.display)
        val texture = TextureView(frame.context)
        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                // The pages' size, which the TextureView scales to its own.
                st.setDefaultBufferSize(layoutWidth, layoutHeight)
                if (!released) show(Surface(st), width, height, carDpi)
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                st.setDefaultBufferSize(layoutWidth, layoutHeight)
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                release()
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        frame.setContentView(texture)
        try {
            frame.show()
            this.frame = frame
        } catch (error: Exception) {
            Log.w(TAG, "[car] could not show on the car's screen: ${error.message}")
            release()
        }
    }

    private fun show(input: Surface, width: Int, height: Int, carDpi: Int) {
        val manager = context.getSystemService(DisplayManager::class.java)
        // A private display: only this app's windows, never mirrored anywhere else.
        val display = manager.createVirtualDisplay("Multicord's pages on a car's screen", layoutWidth, layoutHeight, density, input, 0)
        this.display = display
        val presentation = Presentation(context, display.display)
        val layout = ScreenLayout(presentation.context, "Multicord is open on the phone.")
        presentation.setContentView(layout.root)
        try {
            presentation.show()
            this.presentation = presentation
            this.layout = layout
            paint()
            Log.i(TAG, "[car] showing on a ${width}x$height surface at $carDpi dpi, the pages at ${scale}x")
            hub.attachCar(screen, presentation.context)
        } catch (error: Exception) {
            Log.w(TAG, "[car] could not show on the car's screen: ${error.message}")
            release()
        }
    }

    fun click(x: Float, y: Float) {
        main.removeCallbacks(lift)
        touch(gestures.click(x, y, SystemClock.uptimeMillis()))
    }

    fun scroll(distanceX: Float, distanceY: Float) {
        val view = presentation?.window?.decorView ?: return
        touch(gestures.scroll(distanceX, distanceY, SystemClock.uptimeMillis(), (view.width / scale).toInt(), (view.height / scale).toInt()))
        main.removeCallbacks(lift)
        main.postDelayed(lift, CarGestures.IDLE_MS)
    }

    fun fling(velocityX: Float, velocityY: Float) {
        val view = presentation?.window?.decorView ?: return
        main.removeCallbacks(lift)
        touch(gestures.fling(velocityX, velocityY, SystemClock.uptimeMillis(), (view.width / scale).toInt(), (view.height / scale).toInt()))
    }

    /** The car's night mode changed. */
    fun paint() {
        layout?.paint(Theme.isDark(theme, night()))
    }

    fun release() {
        if (released) return
        released = true
        main.removeCallbacks(lift)
        touch(gestures.lift(SystemClock.uptimeMillis()))
        hub.detachCar(screen)
        presentation?.dismiss()
        presentation = null
        layout = null
        display?.release()
        display = null
        frame?.dismiss()
        frame = null
        frameDisplay?.release()
        frameDisplay = null
    }

    /** The middle of the shell page's drawer, in the surface's pixels: min(320px, 85vw) wide (static/mobile/shell.css). */
    private fun drawerMiddle(): Pair<Float, Float> {
        val cssPixel = density / 160f
        val drawer = minOf(320f * cssPixel, layoutWidth * 0.85f)
        return (drawer / 2 / scale) to (layoutHeight / 2 / scale)
    }

    /** One finger's touches on the pages, through the presentation's window as a touch screen's, scaled to the display. */
    private fun touch(touches: List<CarGestures.Touch>) {
        val view = presentation?.window?.decorView ?: return
        for (t in touches) {
            val action = when (t.action) {
                CarGestures.Action.DOWN -> MotionEvent.ACTION_DOWN
                CarGestures.Action.MOVE -> MotionEvent.ACTION_MOVE
                CarGestures.Action.UP -> MotionEvent.ACTION_UP
                CarGestures.Action.CANCEL -> MotionEvent.ACTION_CANCEL
            }
            val properties = MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
            val coords = MotionEvent.PointerCoords().apply {
                x = t.x * scale
                y = t.y * scale
                pressure = 1f
                size = 1f
            }
            val event = MotionEvent.obtain(t.downTime, t.time, action, 1, arrayOf(properties), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    internal companion object {
        private const val TAG = "Multicord"
        /** The most pixels the pages are laid out in: past it, they show larger on the car rather than cost more to draw. */
        private const val MAX_LAYOUT_PIXELS = 4_000_000f

        /**
         * How much larger than the surface the pages are laid out: the phone's density over the car's, so a CSS
         * pixel on the car is the size of one of its own dp (as Android Auto sizes things for it), capped at
         * MAX_LAYOUT_PIXELS.
         */
        fun layoutScale(width: Int, height: Int, phoneDpi: Int, carDpi: Int): Float {
            // A car that names no density gets the pages at the phone's.
            val wanted = if (carDpi > 0) phoneDpi.toFloat() / carDpi else 1f
            val area = width.toFloat() * height
            val cap = if (area > 0) kotlin.math.sqrt(MAX_LAYOUT_PIXELS / area) else wanted
            return minOf(wanted, cap).coerceAtLeast(1f)
        }
    }
}
