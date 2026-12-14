package io.github.mads256h.nfvid.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transformations
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import coil3.transform.Transformation
import kotlin.math.max
import kotlin.math.roundToInt
import okhttp3.HttpUrl

/**
 * A poster or still, cropped to fill this box. Coil alone scales the image
 * to the box while decoding, with bilinear filtering that skips pixels when
 * shrinking more than ~1.5x (jagged edges, moiré): here it decodes at twice
 * the size (at most) and [SmoothDownscale] halves that with exact 2x2 averages.
 */
@Composable
internal fun Artwork(url: HttpUrl, contentDescription: String?, modifier: Modifier = Modifier) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(modifier.onSizeChanged { size = it }) {
        if (size.width == 0 || size.height == 0) return@Box
        val context = LocalContext.current
        val request = remember(url, size) {
            ImageRequest.Builder(context)
                .data(url.toString())
                .size(size.width * 2, size.height * 2)
                .scale(Scale.FILL)
                // Never larger than the file.
                .precision(Precision.INEXACT)
                .transformations(SmoothDownscale(size.width, size.height))
                .crossfade(true)
                .build()
        }
        AsyncImage(
            model = request,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * Scales an image down to fill [width] x [height] (as `ContentScale.Crop`
 * does, which then only crops): halving steps average 2x2 pixels exactly,
 * the last step (less than 2x) is bilinear. A smaller image is left alone.
 */
private class SmoothDownscale(private val width: Int, private val height: Int) : Transformation() {
    override val cacheKey: String = "SmoothDownscale($width,$height)"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val scale = max(width.toFloat() / input.width, height.toFloat() / input.height)
        if (scale >= 1f) return input
        val targetWidth = (input.width * scale).roundToInt().coerceAtLeast(1)
        val targetHeight = (input.height * scale).roundToInt().coerceAtLeast(1)
        var bitmap = input
        while (bitmap.width / 2 >= targetWidth && bitmap.height / 2 >= targetHeight) {
            bitmap = Bitmap.createScaledBitmap(bitmap, bitmap.width / 2, bitmap.height / 2, true)
        }
        if (bitmap.width == targetWidth && bitmap.height == targetHeight) return bitmap
        return Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
    }
}
