package app.kitna.data

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import app.kitna.R
import kotlin.math.roundToInt

/** The status bar uses an alpha mask; the expanded template can show the original full-color mark. */
internal object NotificationBranding {
    fun apply(context: Context, builder: Notification.Builder, includeLargeIcon: Boolean = true): Notification.Builder {
        builder.setSmallIcon(R.drawable.ic_notification)
        if (includeLargeIcon) largeIcon(context)?.let { builder.setLargeIcon(it) }
        return builder
    }

    private fun largeIcon(context: Context): Bitmap? = try {
        val app = context.applicationContext
        app.getDrawable(R.mipmap.ic_launcher)?.mutate()?.let { renderLargeIcon(it, app.resources.displayMetrics.density) }
    } catch (_: RuntimeException) {
        // Branding is optional. A resource/provider failure must not suppress a real notification.
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    internal fun renderLargeIcon(drawable: Drawable, density: Float): Bitmap? {
        var bitmap: Bitmap? = null
        return try {
            val safeDensity = density.takeIf { it.isFinite() && it > 0 } ?: 1f
            val pixels = (64f * safeDensity.coerceAtMost(4f)).roundToInt().coerceIn(64, 256)
            bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
            drawable.setBounds(0, 0, pixels, pixels)
            drawable.draw(Canvas(bitmap))
            bitmap
        } catch (_: RuntimeException) {
            bitmap?.recycle(); null
        } catch (_: OutOfMemoryError) {
            bitmap?.recycle(); null
        }
    }
}
