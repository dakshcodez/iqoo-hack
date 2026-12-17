package com.gharparakh.vision

/**
 * Plain ARGB image (same layout as android.graphics.Bitmap.getPixels), so image logic can be
 * unit-tested on the JVM without Android.
 */
class ArgbImage(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(pixels.size == width * height)
    }

    fun luma(x: Int, y: Int): Float = luma(pixels[y * width + x])

    companion object {
        fun r(p: Int) = (p shr 16) and 0xff
        fun g(p: Int) = (p shr 8) and 0xff
        fun b(p: Int) = p and 0xff
        fun argb(r: Int, g: Int, b: Int) = (0xff shl 24) or (r shl 16) or (g shl 8) or b

        /** BT.601 luma in 0..255. */
        fun luma(p: Int): Float = 0.299f * r(p) + 0.587f * g(p) + 0.114f * b(p)
    }
}

/**
 * Sharpness check used to skip blurred frames (ARCHITECTURE.md 5.3): variance of the 4-neighbour
 * Laplacian of luma, sampled every [stride] pixels. The skip threshold is UNVERIFIED and is set
 * from measurements on the iQOO Z10 camera.
 */
object BlurMeter {
    fun laplacianVariance(img: ArgbImage, stride: Int = 2): Double {
        var n = 0
        var sum = 0.0
        var sumSq = 0.0
        var y = 1
        while (y < img.height - 1) {
            var x = 1
            while (x < img.width - 1) {
                val lap = img.luma(x - 1, y) + img.luma(x + 1, y) + img.luma(x, y - 1) + img.luma(x, y + 1) - 4 * img.luma(x, y)
                sum += lap
                sumSq += lap.toDouble() * lap
                n++
                x += stride
            }
            y += stride
        }
        if (n == 0) return 0.0
        val mean = sum / n
        return sumSq / n - mean * mean
    }

    /** Mean luma, for the "turn on the torch" hint. */
    fun meanLuma(img: ArgbImage, stride: Int = 4): Double {
        var n = 0
        var s = 0.0
        var y = 0
        while (y < img.height) {
            var x = 0
            while (x < img.width) { s += img.luma(x, y); n++; x += stride }
            y += stride
        }
        return if (n == 0) 0.0 else s / n
    }
}
