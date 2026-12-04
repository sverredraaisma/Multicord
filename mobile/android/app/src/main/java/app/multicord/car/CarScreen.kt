// Multicord for Android. Copyright (C) 2026 Multicord contributors. AGPL-3.0-or-later, see LICENSE at the repo root.
package app.multicord.car

import android.app.Presentation
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.util.Log
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.multicord.Hub
import app.multicord.MulticordApp
import app.multicord.call.Call
import app.multicord.shell.ScreenLayout
import app.multicord.shell.Theme

/**
 * Multicord on Android Auto's screen: the phone's pages (the shell page's bar and drawer over the chat view)
 * drawn on the car's map surface. A private virtual display renders into that surface, and a Presentation on
 * it holds the same layout the phone's activity has (ScreenLayout); the Hub moves the WebViews here whenever
 * the phone's activity is not in front, and back when it is. Android Auto's template over the surface has a
 * Back button, which goes back as the phone's back does. Nothing reaches the car's touch screen yet.
 */
class CarScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback, DefaultLifecycleObserver {
    private val hub: Hub? = (carContext.applicationContext as MulticordApp).hubIfSupported()
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var layout: ScreenLayout? = null
    private var frame: ScaledFrame? = null
    /** The part of the surface Android Auto keeps clear of its own controls, once it says. */
    private var stableArea: Rect? = null
    /** The surface's size in pixels. */
    private var width = 0
    private var height = 0
    private var theme = "system"

    /** What the Hub sees: a screen that shows the pages and has no pickers, browser or leaving of its own. */
    private val screen = object : Hub.Screen {
        override fun place(shell: WebView?, view: WebView?, shellFull: Boolean) {
            layout?.place(shell, view, shellFull)
        }

        override fun pickDocuments(done: (List<String>) -> Unit): Boolean = false

        override fun openBrowser(url: String): Boolean = false

        // Android Auto asks on the phone.
        override fun requestPermissions(permissions: List<String>, done: (Set<String>) -> Unit): Boolean {
            val held = permissions.filter { carContext.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }.toSet()
            if (held.size == permissions.size) {
                done(held)
                return true
            }
            carContext.requestPermissions(permissions) { granted, _ -> done(held + granted) }
            return true
        }

        // Back past everything stays on the car's screen: there is nothing to leave to.
        override fun leave() {}

        override fun close() {}

        override fun inCall(call: Call?) {}

        override fun theme(theme: String) {
            this@CarScreen.theme = theme
            paint()
        }

        override fun elsewhere(away: Boolean) {
            layout?.elsewhere(away)
        }
    }

    init {
        lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) {
        if (hub == null) {
            CarToast.makeText(carContext, "Multicord cannot run with this phone's WebView", CarToast.LENGTH_LONG).show()
            return
        }
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
    }

    override fun onDestroy(owner: LifecycleOwner) {
        release()
    }

    override fun onGetTemplate(): Template {
        val back = Action.Builder().setTitle("Back").setOnClickListener { hub?.back() }.build()
        return NavigationTemplate.Builder()
            .setActionStrip(ActionStrip.Builder().addAction(back).build())
            .build()
    }

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        val surface = container.surface ?: return
        val hub = hub ?: return
        release()
        // The WebViews keep the density of the phone's screen, where they were made, wherever they are shown;
        // the car's display gets that density too, so the pages' CSS pixels and the bar's dp agree.
        val density = Resources.getSystem().displayMetrics.densityDpi
        val manager = carContext.getSystemService(DisplayManager::class.java)
        // A private display: only this app's windows, never mirrored anywhere else.
        val display = manager.createVirtualDisplay("Multicord on Android Auto", container.width, container.height, density, surface, 0)
        this.display = display
        width = container.width
        height = container.height
        val presentation = Presentation(carContext, display.display)
        val layout = ScreenLayout(presentation.context, "Multicord is open on the phone.")
        this.layout = layout
        this.presentation = presentation
        val frame = ScaledFrame(presentation.context, layoutScale(container.width, container.height, density, container.dpi))
        frame.addView(layout.root)
        this.frame = frame
        presentation.setContentView(frame)
        try {
            presentation.show()
        } catch (error: Exception) {
            Log.w(TAG, "[car] could not show on the car's screen: ${error.message}")
            release()
            return
        }
        stableArea?.let(::pad)
        paint()
        Log.i(TAG, "[car] showing on a ${container.width}x${container.height} surface at ${container.dpi} dpi, the pages at ${frame.scale}x")
        hub.attachCar(screen, presentation.context)
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        Log.i(TAG, "[car] stable area $stableArea")
        this.stableArea = stableArea
        pad(stableArea)
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        Log.i(TAG, "[car] visible area $visibleArea")
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) {
        release()
    }

    /** The pages keep to the part of the surface Android Auto keeps clear. */
    private fun pad(area: Rect) {
        val frame = frame ?: return
        if (area.isEmpty || area.right > width || area.bottom > height) return
        frame.setPadding(area.left, area.top, width - area.right, height - area.bottom)
    }

    private fun paint() {
        layout?.paint(Theme.isDark(theme, carContext.isDarkMode))
    }

    private fun release() {
        hub?.detachCar(screen)
        presentation?.dismiss()
        presentation = null
        layout = null
        frame = null
        display?.release()
        display = null
    }

    /**
     * Holds the pages laid out `scale` times the size it has and drawn that much smaller, inside its padding:
     * the pages get the phone's density in pixels the car's screen has fewer of.
     */
    private class ScaledFrame(context: Context, val scale: Float) : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val height = MeasureSpec.getSize(heightMeasureSpec)
            setMeasuredDimension(width, height)
            val inner = { size: Int -> MeasureSpec.makeMeasureSpec(maxOf(0, (size * scale).toInt()), MeasureSpec.EXACTLY) }
            for (i in 0 until childCount) {
                getChildAt(i).measure(inner(width - paddingLeft - paddingRight), inner(height - paddingTop - paddingBottom))
            }
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            for (i in 0 until childCount) {
                val child: View = getChildAt(i)
                child.layout(paddingLeft, paddingTop, paddingLeft + child.measuredWidth, paddingTop + child.measuredHeight)
                child.pivotX = 0f
                child.pivotY = 0f
                child.scaleX = 1 / scale
                child.scaleY = 1 / scale
            }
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
