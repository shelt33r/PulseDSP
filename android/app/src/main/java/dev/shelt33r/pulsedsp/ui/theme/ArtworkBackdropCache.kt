package dev.shelt33r.pulsedsp.ui.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Immutable
data class BackdropResult(
    val bitmap: Bitmap,
    val accentColor: Color
)

/**
 * Generates and caches a low-resolution static blurred artwork bitmap with dark grading
 * once per track on Dispatchers.Default, avoiding any continuous GPU blur shaders.
 */
object ArtworkBackdropCache {
    private val cache = object : LruCache<String, BackdropResult>(16) {}

    fun clear() {
        cache.evictAll()
    }

    fun quantizeRadius(blurIntensity: Float): Int {
        val raw = (blurIntensity.coerceIn(0f, 1f) * 30f).roundToInt()
        return ((raw / 2) * 2).coerceIn(0, 30)
    }

    fun getCached(key: String, blurIntensity: Float = 0.67f): BackdropResult? {
        val radius = quantizeRadius(blurIntensity)
        val cacheKey = "${key}_r$radius"
        return cache.get(cacheKey)?.takeIf { !it.bitmap.isRecycled }
    }

    suspend fun getOrCreate(
        key: String,
        source: Bitmap?,
        blurIntensity: Float = 0.67f
    ): BackdropResult? {
        val radius = quantizeRadius(blurIntensity)
        val cacheKey = "${key}_r$radius"
        cache.get(cacheKey)?.let { return it }
        if (source == null || source.isRecycled) return null

        return withContext(Dispatchers.Default) {
            cache.get(cacheKey)?.let { return@withContext it }
            if (source.isRecycled) return@withContext null
            try {
                val blurred = renderBlurredBackdrop(source, radius)
                val accent = extractAccentColor(blurred)
                val result = BackdropResult(blurred, accent)
                cache.put(cacheKey, result)
                result
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun extractAccentColor(blurred: Bitmap): Color {
        return try {
            val w = blurred.width
            val h = blurred.height
            if (w <= 0 || h <= 0) return PulseTheme.Accent

            val pix = IntArray(w * h)
            blurred.getPixels(pix, 0, w, 0, 0, w, h)

            val cx = w * 0.5f
            val cy = h * 0.5f
            val maxDist = kotlin.math.sqrt(cx * cx + cy * cy).coerceAtLeast(1f)

            var rSum = 0.0
            var gSum = 0.0
            var bSum = 0.0
            var wSum = 0.0

            val step = 4
            var y = 0
            while (y < h) {
                var x = 0
                while (x < w) {
                    val p = pix[y * w + x]
                    val dx = x - cx
                    val dy = y - cy
                    val distRatio = kotlin.math.sqrt(dx * dx + dy * dy) / maxDist
                    // Center-weighted sampling avoids dark corners skewing the hue.
                    val weight = (1.0 - 0.55 * distRatio).coerceAtLeast(0.25)
                    rSum += ((p shr 16) and 0xFF) * weight
                    gSum += ((p shr 8) and 0xFF) * weight
                    bSum += (p and 0xFF) * weight
                    wSum += weight
                    x += step
                }
                y += step
            }

            if (wSum <= 0.0) return PulseTheme.Accent
            val avgR = (rSum / wSum).toInt().coerceIn(0, 255)
            val avgG = (gSum / wSum).toInt().coerceIn(0, 255)
            val avgB = (bSum / wSum).toInt().coerceIn(0, 255)

            val hsv = FloatArray(3)
            android.graphics.Color.RGBToHSV(avgR, avgG, avgB, hsv)
            val isNeutral = hsv[1] < 0.14f
            if (isNeutral) {
                Color.hsv(0f, 0f, 0.85f)
            } else {
                Color.hsv(hsv[0], hsv[1].coerceIn(0.35f, 0.90f), maxOf(hsv[2], 0.85f))
            }
        } catch (_: Throwable) {
            PulseTheme.Accent
        }
    }

    private fun renderBlurredBackdrop(source: Bitmap, radius: Int): Bitmap {
        val targetSize = 160
        // Crop ~12.5% from each edge before scaling/blurring (matches insetBy(dx: 20, dy: 20) on 160x160)
        // so album borders or white frames do not bleed into the backdrop.
        val insetX = (source.width * 0.125f).toInt()
        val insetY = (source.height * 0.125f).toInt()
        val cropW = source.width - insetX * 2
        val cropH = source.height - insetY * 2
        val cropped = if (cropW > 8 && cropH > 8) {
            Bitmap.createBitmap(source, insetX, insetY, cropW, cropH)
        } else {
            source
        }
        val scaled = try {
            Bitmap.createScaledBitmap(cropped, targetSize, targetSize, true)
        } finally {
            if (cropped !== source) {
                cropped.recycle()
            }
        }
        val working = try {
            scaled.copy(Bitmap.Config.ARGB_8888, true)
        } finally {
            if (scaled !== source && scaled !== cropped) {
                scaled.recycle()
            }
        }

        // StackBlur clamps sampling coordinates at bitmap edges (TileMode.CLAMP behavior).
        val output = try {
            if (radius > 0) {
                stackBlurInPlace(working, radius)
            }

            // Color grading: saturation = 1.22, contrast = 1.04, brightness = -0.04.
            val result = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.RGB_565)
            val canvas = Canvas(result)
            val cm = ColorMatrix().apply {
                setSaturation(1.22f)
                val c = 1.04f
                val t = (1f - c) * 127.5f + (-0.04f * 255f)
                val grade = ColorMatrix(
                    floatArrayOf(
                        c, 0f, 0f, 0f, t,
                        0f, c, 0f, 0f, t,
                        0f, 0f, c, 0f, t,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                postConcat(grade)
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(cm)
            }
            canvas.drawBitmap(working, 0f, 0f, paint)
            result
        } finally {
            working.recycle()
        }
        return output
    }

    // Fast O(W*H) StackBlur on small 160x160 bitmap
    private fun stackBlurInPlace(bitmap: Bitmap, radius: Int) {
        if (radius < 1) return
        val w = bitmap.width
        val h = bitmap.height
        val pix = IntArray(w * h)
        bitmap.getPixels(pix, 0, w, 0, 0, w, h)

        val wm = w - 1
        val hm = h - 1
        val wh = w * h
        val div = radius + radius + 1

        val r = IntArray(wh)
        val g = IntArray(wh)
        val b = IntArray(wh)
        var rsum: Int
        var gsum: Int
        var bsum: Int
        var x: Int
        var y: Int
        var i: Int
        var p: Int
        var yp: Int
        var yi: Int
        var yw: Int
        val vmin = IntArray(maxOf(w, h))

        var divsum = (div + 1) shr 1
        divsum *= divsum
        val dv = IntArray(256 * divsum)
        i = 0
        while (i < 256 * divsum) {
            dv[i] = i / divsum
            i++
        }

        yi = 0
        yw = 0
        val stack = Array(div) { IntArray(3) }
        var stackpointer: Int
        var stackstart: Int
        var sir: IntArray
        var rbs: Int
        val r1 = radius + 1
        var routsum: Int
        var goutsum: Int
        var boutsum: Int
        var rinsum: Int
        var ginsum: Int
        var binsum: Int

        y = 0
        while (y < h) {
            rinsum = 0; ginsum = 0; binsum = 0
            routsum = 0; goutsum = 0; boutsum = 0
            rsum = 0; gsum = 0; bsum = 0
            i = -radius
            while (i <= radius) {
                p = pix[yi + minOf(wm, maxOf(i, 0))]
                sir = stack[i + radius]
                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff
                rbs = r1 - kotlin.math.abs(i)
                rsum += sir[0] * rbs
                gsum += sir[1] * rbs
                bsum += sir[2] * rbs
                if (i > 0) {
                    rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
                } else {
                    routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
                }
                i++
            }
            stackpointer = radius
            x = 0
            while (x < w) {
                r[yi] = dv[rsum]
                g[yi] = dv[gsum]
                b[yi] = dv[bsum]
                rsum -= routsum; gsum -= goutsum; bsum -= boutsum
                stackstart = stackpointer - radius + div
                sir = stack[stackstart % div]
                routsum -= sir[0]; goutsum -= sir[1]; boutsum -= sir[2]
                if (y == 0) vmin[x] = minOf(x + radius + 1, wm)
                p = pix[yw + vmin[x]]
                sir[0] = (p and 0xff0000) shr 16
                sir[1] = (p and 0x00ff00) shr 8
                sir[2] = p and 0x0000ff
                rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
                rsum += rinsum; gsum += ginsum; bsum += binsum
                stackpointer = (stackpointer + 1) % div
                sir = stack[stackpointer % div]
                routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
                rinsum -= sir[0]; ginsum -= sir[1]; binsum -= sir[2]
                yi++
                x++
            }
            yw += w
            y++
        }

        x = 0
        while (x < w) {
            rinsum = 0; ginsum = 0; binsum = 0
            routsum = 0; goutsum = 0; boutsum = 0
            rsum = 0; gsum = 0; bsum = 0
            yp = -radius * w
            i = -radius
            while (i <= radius) {
                yi = maxOf(0, yp) + x
                sir = stack[i + radius]
                sir[0] = r[yi]; sir[1] = g[yi]; sir[2] = b[yi]
                rbs = r1 - kotlin.math.abs(i)
                rsum += r[yi] * rbs; gsum += g[yi] * rbs; bsum += b[yi] * rbs
                if (i > 0) {
                    rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
                } else {
                    routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
                }
                if (i < hm) yp += w
                i++
            }
            yi = x
            stackpointer = radius
            y = 0
            while (y < h) {
                pix[yi] = (-0x1000000 and pix[yi]) or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]
                rsum -= routsum; gsum -= goutsum; bsum -= boutsum
                stackstart = stackpointer - radius + div
                sir = stack[stackstart % div]
                routsum -= sir[0]; goutsum -= sir[1]; boutsum -= sir[2]
                if (x == 0) vmin[y] = minOf(y + r1, hm) * w
                p = x + vmin[y]
                sir[0] = r[p]; sir[1] = g[p]; sir[2] = b[p]
                rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
                rsum += rinsum; gsum += ginsum; bsum += binsum
                stackpointer = (stackpointer + 1) % div
                sir = stack[stackpointer]
                routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
                rinsum -= sir[0]; ginsum -= sir[1]; binsum -= sir[2]
                yi += w
                y++
            }
            x++
        }

        bitmap.setPixels(pix, 0, w, 0, 0, w, h)
    }
}
