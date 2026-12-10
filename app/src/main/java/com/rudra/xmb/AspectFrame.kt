package com.rudra.xmb

import android.content.Context
import android.widget.FrameLayout

/**
 * The app's root. With [force169] on (Settings › System Settings › 16:9 Screen) everything inside is
 * laid out in a 16:9 area in the middle of the screen, with black bars at the sides of a wider screen
 * (or above and below a taller one), so the app sees a 16:9 screen.
 */
class AspectFrame(context: Context) : FrameLayout(context) {
    var force169 = false
        set(v) {
            if (field == v) return
            field = v
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        var px = 0
        var py = 0
        if (force169 && w > 0 && h > 0) {
            if (w * 9 > h * 16) px = (w - h * 16 / 9) / 2 else py = (h - w * 9 / 16) / 2
        }
        if (paddingLeft != px || paddingTop != py) setPadding(px, py, px, py)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
