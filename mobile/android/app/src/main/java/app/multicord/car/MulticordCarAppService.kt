// Multicord for Android. Copyright (C) 2026 Multicord contributors. AGPL-3.0-or-later, see LICENSE at the repo root.
package app.multicord.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import app.multicord.R

/**
 * Android Auto's entry point. Multicord declares the navigation category: Android Auto lets only navigation
 * apps draw on the car's screen themselves (its map surface), and the head unit this is for cannot tell
 * whether the vehicle moves. See mobile/android/README.md, "Android Auto".
 */
class MulticordCarAppService : CarAppService() {
    // Debug builds take any host (the Desktop Head Unit too); release builds Android Auto alone (res/values/car_hosts.xml).
    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(R.array.car_hosts)
                .build()
        }

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = CarScreen(carContext)
    }
}
