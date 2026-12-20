package com.walleye001.flipcal2

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.AbsListView
import androidx.appcompat.app.AppCompatActivity

private class DpadFocusHighlight(private val root: View) {
    private var focused: View? = null
    private val outline = GradientDrawable().apply {
        setColor(Color.TRANSPARENT)
        setStroke((3 * root.resources.displayMetrics.density).toInt().coerceAtLeast(1),
            themeColor(root.context, androidx.appcompat.R.attr.colorAccent))
        cornerRadius = 3 * root.resources.displayMetrics.density
    }
    private val layoutListener = View.OnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
        outline.setBounds(0, 0, view.width, view.height)
    }

    init {
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, newFocus -> update(newFocus) }
        update(root.findFocus())
    }

    private fun update(view: View?) {
        focused?.let {
            it.overlay.remove(outline)
            it.removeOnLayoutChangeListener(layoutListener)
        }
        focused = view?.takeUnless { it is AbsListView }
        focused?.let {
            outline.setBounds(0, 0, it.width, it.height)
            it.addOnLayoutChangeListener(layoutListener)
            it.overlay.add(outline)
        }
    }
}

internal fun AppCompatActivity.installDpadFocusHighlight() {
    DpadFocusHighlight(window.decorView)
}

internal fun Dialog.showWithDpadFocusHighlight() {
    show()
    window?.decorView?.let { DpadFocusHighlight(it) }
}
