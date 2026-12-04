// Multicord for Android. Copyright (C) 2026 Multicord contributors. AGPL-3.0-or-later, see LICENSE at the repo root.
package app.multicord.car

import android.util.Log
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.multicord.Hub
import app.multicord.MulticordApp
import app.multicord.R

/**
 * Multicord on Android Auto's screen: the phone's pages drawn on the car's map surface (CarDisplay), with
 * the car's taps, scrolls and flings on it. The pages take the whole surface: Android Auto's navigation
 * template must carry an action strip with an action, here a small menu button floating over the pages' top
 * corner, where it covers the bar's own menu button and does what that does (the drawer opens or closes);
 * keeping the pages clear of it (its stable area) cost a column of the screen as wide as the button, all the
 * way down.
 */
class CarScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback, DefaultLifecycleObserver {
    private val hub: Hub? = (carContext.applicationContext as MulticordApp).hubIfSupported()
    private var display: CarDisplay? = null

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
        // An icon alone, the smallest action the template takes, over the bar's own menu button and doing what it does.
        val icon = CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_car_menu)).setTint(CarColor.DEFAULT).build()
        val menu = Action.Builder().setIcon(icon).setOnClickListener { hub?.menu() }.build()
        return NavigationTemplate.Builder()
            .setActionStrip(ActionStrip.Builder().addAction(menu).build())
            .build()
    }

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        val surface = container.surface ?: return
        val hub = hub ?: return
        Log.i(TAG, "[car] surface ${container.width}x${container.height} at ${container.dpi} dpi")
        release()
        display = CarDisplay(carContext, hub, surface, container.width, container.height, container.dpi, { carContext.isDarkMode }) { permissions, done ->
            // Android Auto asks on the phone.
            carContext.requestPermissions(permissions) { granted, _ -> done(granted.toSet()) }
        }
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) {
        release()
    }

    // The car's touch screen: taps (Car API 5), and scrolls and flings (Car API 2), on the surface.
    override fun onClick(x: Float, y: Float) {
        display?.click(x, y)
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        display?.scroll(distanceX, distanceY)
    }

    override fun onFling(velocityX: Float, velocityY: Float) {
        display?.fling(velocityX, velocityY)
    }

    private fun release() {
        display?.release()
        display = null
    }

    private companion object {
        const val TAG = "Multicord"
    }
}
