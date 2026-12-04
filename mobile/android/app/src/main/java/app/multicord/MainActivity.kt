// Multicord for Android. Copyright (C) 2026 Multicord contributors. AGPL-3.0-or-later, see LICENSE at the repo root.
package app.multicord

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.browser.customtabs.CustomTabsIntent
import app.multicord.background.NotificationTarget
import app.multicord.call.Call
import app.multicord.shell.ScreenLayout
import app.multicord.shell.Theme

/**
 * The screen: the shell page (src/core with the bar, the drawer and the settings page) over the chat view
 * of the service it shows, one view at a time. Everything behind them lives in the [Hub], which keeps
 * running when this activity goes away.
 */
class MainActivity : Activity(), Hub.Screen {
    private lateinit var layout: ScreenLayout
    private var hub: Hub? = null
    /** The open document picker's caller; one picker at a time. */
    private var picking: ((List<String>) -> Unit)? = null
    /** The open permission request's caller and what it asked; one request at a time. */
    private var permitting: Pair<List<String>, (Set<String>) -> Unit>? = null
    private var backCallback: OnBackInvokedCallback? = null
    /** The theme setting, as the hub last said ("system" until the shell page says otherwise). */
    private var theme = "system"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as MulticordApp
        app.webViewProblem?.let { problem ->
            // Nothing starts: no Hub, no engines, no background service.
            Log.w(TAG, "WebView not supported: ${problem.message}")
            setContentView(TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setPadding(48, 48, 48, 48)
                setTextColor(Color.WHITE)
                setBackgroundColor(BACKGROUND)
                text = problem.message
            })
            return
        }
        // Inspecting pages over adb, in debug builds only.
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        layout = ScreenLayout(this, "Multicord is on the car screen.")
        layout.root.fitsSystemWindows = true
        layout.root.setBackgroundColor(BACKGROUND)
        setContentView(layout.root)
        paintTheme()
        val hub = app.hub()
        this.hub = hub
        hub.attach(this, this)
        NotificationTarget.from(intent)?.let(hub::openNotification)
        // Android 13 and later ask before an app may notify; asked once, the system remembers a refusal.
        if (Build.VERSION.SDK_INT >= 33 && !hub.notifier.allowed()) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFY)
        if (Build.VERSION.SDK_INT >= 33) {
            backCallback = OnBackInvokedCallback { hub.back() }.also {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it)
            }
        }
    }

    override fun place(shell: WebView?, view: WebView?, shellFull: Boolean) = layout.place(shell, view, shellFull)

    override fun elsewhere(away: Boolean) = layout.elsewhere(away)

    override fun theme(theme: String) {
        this.theme = theme
        paintTheme()
    }

    /** The phone's dark theme was turned on or off (the manifest keeps the activity through uiMode changes). */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        paintTheme()
    }

    /** The screen behind the pages, and the system bars' icons, as the theme setting says. */
    private fun paintTheme() {
        if (!::layout.isInitialized) return
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val dark = Theme.isDark(theme, night)
        layout.paint(dark)
        if (Build.VERSION.SDK_INT >= 30) {
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (dark) 0 else light, light)
        }
    }

    override fun onStart() {
        super.onStart()
        hub?.setAppVisible(true)
    }

    override fun onStop() {
        hub?.setAppVisible(false)
        super.onStop()
    }

    /**
     * Back before Android 13, which sends the back key (gesture or button) here; from Android 13 the
     * OnBackInvokedCallback above has it (the manifest opts in), so back gestures with predictive back reach it too.
     */
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val hub = hub
        if (Build.VERSION.SDK_INT < 33 && hub != null && keyCode == KeyEvent.KEYCODE_BACK && event.isTracking && !event.isCanceled) {
            hub.back()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        NotificationTarget.from(intent)?.let { hub?.openNotification(it) }
    }

    override fun leave() {
        moveTaskToBack(true)
    }

    override fun close() {
        finishAndRemoveTask()
    }

    override fun pickDocuments(done: (List<String>) -> Unit): Boolean {
        if (picking != null) return false
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        return try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_PICK)
            picking = done
            true
        } catch (error: ActivityNotFoundException) {
            Log.w(TAG, "No document picker: ${error.message}")
            false
        }
    }

    override fun requestPermissions(permissions: List<String>, done: (Set<String>) -> Unit): Boolean {
        val held = permissions.filter { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }.toSet()
        if (held.size == permissions.size) {
            done(held)
            return true
        }
        if (permitting != null) return false
        permitting = permissions to done
        requestPermissions(permissions.toTypedArray(), REQUEST_PERMISSIONS)
        return true
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_PERMISSIONS) return
        val (asked, done) = permitting ?: return
        permitting = null
        done(asked.filter { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }.toSet())
    }

    override fun inCall(call: Call?) {
        // Volume keys set the call's volume while one is in progress; a video call keeps the screen on.
        volumeControlStream = if (call != null) AudioManager.STREAM_VOICE_CALL else AudioManager.USE_DEFAULT_STREAM_TYPE
        if (call?.video == true) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun openBrowser(url: String): Boolean = try {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(this, Uri.parse(url))
        true
    } catch (error: ActivityNotFoundException) {
        Log.w(TAG, "No browser: ${error.message}")
        false
    }

    @Deprecated("Activity results for the document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK) return
        val done = picking ?: return
        picking = null
        val uris = ArrayList<String>()
        if (resultCode == RESULT_OK && data != null) {
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it.toString() }
            } else {
                data.data?.let { uris += it.toString() }
            }
        }
        done(uris)
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) backCallback?.let(onBackInvokedDispatcher::unregisterOnBackInvokedCallback)
        // A picker this activity opened can no longer answer.
        picking?.invoke(emptyList())
        picking = null
        permitting?.second?.invoke(emptySet())
        permitting = null
        hub?.detach(this)
        hub = null
        super.onDestroy()
    }

    private companion object {
        const val TAG = "Multicord"
        const val REQUEST_PICK = 1
        const val REQUEST_NOTIFY = 2
        const val REQUEST_PERMISSIONS = 3
        val BACKGROUND = Theme.DARK_BACKGROUND
    }
}
