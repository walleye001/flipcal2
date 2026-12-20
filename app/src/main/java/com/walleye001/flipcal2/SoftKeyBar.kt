package com.walleye001.flipcal2

import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

internal class SoftKeyBar(activity: AppCompatActivity) {
    private val left: TextView
    private val right: TextView
    private var leftAction: () -> Unit = {}
    private var rightAction: () -> Unit = {}

    init {
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val page = content.getChildAt(0)
        content.removeView(page)
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(page, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val accent = TypedValue()
        val textColor = if (activity.theme.resolveAttribute(androidx.appcompat.R.attr.colorAccent, accent, true))
            accent.data else Color.LTGRAY
        fun label(gravityValue: Int) = TextView(activity).apply {
            gravity = gravityValue or Gravity.CENTER_VERTICAL
            textSize = 12f
            setTextColor(textColor)
            setPadding(8, 0, 8, 0)
            maxLines = 1
            isFocusable = false
        }
        left = label(Gravity.START)
        right = label(Gravity.END)
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(themeColor(activity, R.attr.calendarToolbarSurface))
        }
        bar.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        bar.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            (24 * activity.resources.displayMetrics.density).toInt()))
        content.addView(root)
        left.setOnClickListener { leftAction() }
        right.setOnClickListener { rightAction() }
    }

    fun set(leftLabel: String, onLeft: () -> Unit, rightLabel: String, onRight: () -> Unit) {
        left.text = leftLabel
        right.text = rightLabel
        leftAction = onLeft
        rightAction = onRight
    }

    fun dispatch(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_SOFT_LEFT && event.keyCode != KeyEvent.KEYCODE_SOFT_RIGHT) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            if (event.keyCode == KeyEvent.KEYCODE_SOFT_LEFT) leftAction() else rightAction()
        }
        return true
    }
}
