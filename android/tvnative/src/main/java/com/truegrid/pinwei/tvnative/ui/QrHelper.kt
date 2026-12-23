package com.truegrid.pinwei.tvnative.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * 二维码生成（阶段 B 扫码登录）：zxing core → Compose ImageBitmap。
 * 纯 CPU 编码，建议在小尺寸（如 360px）上做，避免 TV 低端机卡顿。
 * minSdk 21 兼容：只用 Bitmap.createBitmap + setPixels + asImageBitmap。
 */
object QrHelper {
    fun encode(text: String, size: Int = 360): ImageBitmap? {
        if (text.isBlank()) return null
        return try {
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 1,
            )
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
            val w = matrix.width
            val h = matrix.height
            val pixels = IntArray(w * h)
            val dark = Color.rgb(0x0D, 0x0F, 0x12)   // 品味深色底，保证对比度
            val light = Color.WHITE
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    pixels[row + x] = if (matrix[x, y]) dark else light
                }
            }
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
            bitmap.asImageBitmap()
        } catch (e: Exception) {
            null
        }
    }
}
