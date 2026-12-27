package com.simtv.app

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.view.Display

/**
 * 设备能力检测：只有同时满足「显示输出支持 4K 模式」且「存在 4K 视频解码器」的，
 * 才认为设备支持 4K 清晰度档位。任何一步异常都按不支持处理，避免误开放 4K 导致播放失败。
 */
object DeviceCapabilities {
    private const val MIN_WIDTH_4K = 3840
    private const val MIN_HEIGHT_4K = 2160

    private val VIDEO_MIMES = listOf(
        "video/hevc",
        "video/avc",
        "video/av01",
        "video/x-vnd.on2.vp9"
    )

    fun supports4k(context: Context): Boolean = try {
        displaySupports4k(context) && decoderSupports4k()
    } catch (_: Exception) {
        false
    }

    private fun displaySupports4k(context: Context): Boolean {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return false
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return false
        return display.supportedModes.any {
            it.physicalWidth >= MIN_WIDTH_4K && it.physicalHeight >= MIN_HEIGHT_4K
        }
    }

    private fun decoderSupports4k(): Boolean {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        for (info in list.codecInfos) {
            if (info.isEncoder) continue
            val types = info.supportedTypes
            for (mime in VIDEO_MIMES) {
                if (mime !in types) continue
                val caps = try {
                    info.getCapabilitiesForType(mime).videoCapabilities
                } catch (_: Exception) {
                    null
                } ?: continue
                val supported = try {
                    caps.isSizeSupported(MIN_WIDTH_4K, MIN_HEIGHT_4K)
                } catch (_: Exception) {
                    false
                }
                if (supported) return true
            }
        }
        return false
    }
}
