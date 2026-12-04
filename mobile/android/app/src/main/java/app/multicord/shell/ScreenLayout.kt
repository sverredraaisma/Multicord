// Multicord for Android. Copyright (C) 2026 Multicord contributors. AGPL-3.0-or-later, see LICENSE at the repo root.
package app.multicord.shell

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView

/**
 * How a screen lays out the pages (Hub.Screen.place): the chat view under the shell page's bar, or the shell
 * page over everything (its drawer, its settings page). The phone's activity and Android Auto's screen
 * (car/CarScreen) both use it; while the pages are on the other screen, it says where they are instead.
 */
class ScreenLayout(context: Context, private val elsewhereText: String) {
    val root = FrameLayout(context)
    private val viewArea = FrameLayout(context)
    private val notice = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        gravity = Gravity.CENTER
        setPadding(48, 48, 48, 48)
        visibility = View.GONE
    }

    init {
        root.addView(viewArea, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { topMargin = barHeight() })
        root.addView(notice, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** The shell page's bar: 56 dp, as its CSS (--bar) has it. */
    fun barHeight() = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 56f, root.resources.displayMetrics).toInt()

    fun place(shell: WebView?, view: WebView?, shellFull: Boolean) {
        for (i in viewArea.childCount - 1 downTo 0) if (viewArea.getChildAt(i) !== view) viewArea.removeViewAt(i)
        if (view != null && view.parent !== viewArea) {
            (view.parent as? ViewGroup)?.removeView(view)
            viewArea.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        // Under the open drawer the chat view is out of a screen reader's reach, as the shell page's own parts are.
        view?.importantForAccessibility = if (shellFull) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        for (i in root.childCount - 1 downTo 0) {
            val child = root.getChildAt(i)
            if (child !== viewArea && child !== notice && child !== shell) root.removeViewAt(i)
        }
        if (shell == null) return
        val params = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (shellFull) ViewGroup.LayoutParams.MATCH_PARENT else barHeight())
        if (shell.parent !== root) {
            (shell.parent as? ViewGroup)?.removeView(shell)
            // Above the chat view: its bar, and its drawer over the view.
            root.addView(shell, params)
        } else {
            shell.layoutParams = params
        }
    }

    /** While the pages are on the other screen, this one says so. */
    fun elsewhere(away: Boolean) {
        notice.text = if (away) elsewhereText else ""
        notice.visibility = if (away) View.VISIBLE else View.GONE
    }

    /** The screen behind the pages. */
    fun paint(dark: Boolean) {
        root.setBackgroundColor(Theme.background(dark))
        notice.setTextColor(if (dark) Color.WHITE else Color.BLACK)
    }
}
