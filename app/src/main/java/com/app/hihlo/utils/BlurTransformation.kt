package com.app.hihlo.utils

import android.graphics.Bitmap
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation
import java.security.MessageDigest

/**
 * Glide transformation that blurs an image. The bitmap is downscaled before blurring so
 * the effect is cheap and strong enough on small avatars, and it works on every API level
 * the app supports (RenderEffect needs API 31, minSdk is 29).
 */
class BlurTransformation(
    private val radius: Int = 12,
    private val sampling: Int = 4
) : BitmapTransformation() {

    override fun transform(
        pool: BitmapPool,
        toTransform: Bitmap,
        outWidth: Int,
        outHeight: Int
    ): Bitmap {
        val scaledWidth = (toTransform.width / sampling).coerceAtLeast(1)
        val scaledHeight = (toTransform.height / sampling).coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(toTransform, scaledWidth, scaledHeight, true)
        val mutable = if (scaled.isMutable && scaled.config == Bitmap.Config.ARGB_8888) {
            scaled
        } else {
            scaled.copy(Bitmap.Config.ARGB_8888, true).also {
                if (scaled !== toTransform) scaled.recycle()
            }
        }
        return FastBlur.blur(mutable, radius, true) ?: mutable
    }

    override fun updateDiskCacheKey(messageDigest: MessageDigest) {
        messageDigest.update("$ID$radius:$sampling".toByteArray(CHARSET))
    }

    override fun equals(other: Any?): Boolean =
        other is BlurTransformation && other.radius == radius && other.sampling == sampling

    override fun hashCode(): Int = ID.hashCode() * 31 + radius * 7 + sampling

    private companion object {
        const val ID = "com.app.hihlo.utils.BlurTransformation:"
    }
}
