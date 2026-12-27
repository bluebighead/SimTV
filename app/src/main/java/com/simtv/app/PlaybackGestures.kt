package com.simtv.app

import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 手机版播放页触控手势：
 *  - 长按：打开频道列表
 *  - 双击：选择清晰度
 *  - 单击：显示频道信息
 *  - 左侧 1/3 上下滑：屏幕亮度
 *  - 右侧 1/3 上下滑：音量
 *  - 中间 1/3 上下滑：快捷换台（上滑下一台，下滑上一台）
 */
class PlaybackGestures(
    context: Context,
    private val listener: Listener
) : View.OnTouchListener {

    interface Listener {
        fun isGestureEnabled(): Boolean
        fun onSingleTap()
        fun onDoubleTap()
        fun onLongPress()
        fun currentBrightness(): Float
        fun onBrightnessDrag(base: Float, delta: Float)
        fun currentVolumePercent(): Int
        fun onVolumeDrag(basePercent: Int, deltaPercent: Int)
        fun onChannelStep(step: Int)
    }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val channelStepPx =
        (context.resources.displayMetrics.heightPixels * 0.16f).coerceAtLeast(72f * context.resources.displayMetrics.density)

    private var downX = 0f
    private var downY = 0f
    private var mode = MODE_NONE
    private var locked = false
    private var dragged = false
    private var baseBrightness = 0f
    private var baseVolume = 0
    private var channelAnchorY = 0f

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (!locked && !dragged && listener.isGestureEnabled()) listener.onSingleTap()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (!locked && !dragged && listener.isGestureEnabled()) listener.onDoubleTap()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (!locked && listener.isGestureEnabled()) {
                locked = true
                listener.onLongPress()
            }
        }
    })

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!listener.isGestureEnabled()) return false
                locked = false
                dragged = false
                mode = MODE_NONE
                downX = event.x
                downY = event.y
                detector.onTouchEvent(event)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (locked) return true
                detector.onTouchEvent(event)
                if (locked) return true
                val dx = event.x - downX
                val dy = event.y - downY
                if (mode == MODE_NONE) {
                    if (abs(dy) <= slop || abs(dy) < abs(dx)) return true
                    dragged = true
                    mode = when (zoneFor(downX, v.width.coerceAtLeast(1))) {
                        ZONE_LEFT -> MODE_BRIGHTNESS
                        ZONE_RIGHT -> MODE_VOLUME
                        else -> MODE_CHANNEL
                    }
                    when (mode) {
                        MODE_BRIGHTNESS -> baseBrightness = listener.currentBrightness()
                        MODE_VOLUME -> baseVolume = listener.currentVolumePercent()
                        MODE_CHANNEL -> channelAnchorY = downY
                    }
                }
                val h = v.height.coerceAtLeast(1)
                when (mode) {
                    MODE_BRIGHTNESS -> listener.onBrightnessDrag(baseBrightness, -dy / h)
                    MODE_VOLUME -> listener.onVolumeDrag(baseVolume, (-dy / h * 100).roundToInt())
                    MODE_CHANNEL -> {
                        val step = channelStepPx.coerceAtLeast(1f)
                        var guard = 0
                        while (event.y - channelAnchorY <= -step && guard++ < 4) {
                            channelAnchorY -= step
                            listener.onChannelStep(+1)
                        }
                        while (event.y - channelAnchorY >= step && guard++ < 4) {
                            channelAnchorY += step
                            listener.onChannelStep(-1)
                        }
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (listener.isGestureEnabled()) detector.onTouchEvent(event)
                mode = MODE_NONE
                locked = false
                return true
            }
        }
        return false
    }

    companion object {
        const val ZONE_LEFT = 0
        const val ZONE_MIDDLE = 1
        const val ZONE_RIGHT = 2

        private const val MODE_NONE = 0
        private const val MODE_BRIGHTNESS = 1
        private const val MODE_VOLUME = 2
        private const val MODE_CHANNEL = 3

        fun zoneFor(x: Float, width: Int): Int {
            val w = width.coerceAtLeast(1)
            return when {
                x < w / 3f -> ZONE_LEFT
                x > w * 2f / 3f -> ZONE_RIGHT
                else -> ZONE_MIDDLE
            }
        }
    }
}
