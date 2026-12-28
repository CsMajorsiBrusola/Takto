package com.takto.app

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.appcompat.widget.AppCompatSeekBar

internal class TaktoPortraitSeekBar(context: Context, attrs: AttributeSet?) : AppCompatSeekBar(context, attrs) {
    var onSeekTouchReset: (() -> Unit)? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
            onSeekTouchReset?.invoke()
        } else if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            // SeekBar may call onStopTrackingTouch while dispatching a cancellation.
            onSeekTouchReset?.invoke()
        }
        return super.dispatchTouchEvent(event)
    }
}
