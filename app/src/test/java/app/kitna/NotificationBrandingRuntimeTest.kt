package app.kitna

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import androidx.test.core.app.ApplicationProvider
import app.kitna.core.*
import app.kitna.data.ActivityNotifications
import app.kitna.data.NotificationBranding
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotificationBrandingRuntimeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun render(drawable: Drawable, size: Int): Bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(it))
    }

    @Test fun smallKitnaMarkIsAVisibleWhiteAlphaMaskWithoutALauncherBackground() {
        val drawable = requireNotNull(context.getDrawable(R.drawable.ic_notification))
        val bitmap = render(drawable, 72)
        try {
            var ink = 0
            for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if (Color.alpha(pixel) > 0) {
                    ink++
                    assertTrue(Color.red(pixel) >= 250 && Color.green(pixel) >= 250 && Color.blue(pixel) >= 250)
                }
            }
            assertTrue("Status-bar mark must have enough ink without becoming a filled square", ink in 100 until (72 * 72 / 2))
            listOf(0 to 0, 71 to 0, 0 to 71, 71 to 71).forEach { (x, y) -> assertEquals(0, Color.alpha(bitmap.getPixel(x, y))) }
        } finally { bitmap.recycle() }
    }

    @Test @Config(sdk = [26]) fun requiredSmallAndOptionalColorIconsResolveOnMinimumAndroidVersion() {
        val notification = NotificationBranding.apply(context, Notification.Builder(context, "brand-test").setContentTitle("Kitna")).build()
        assertEquals(R.drawable.ic_notification, notification.smallIcon.resId)
        assertNotNull(context.getDrawable(R.mipmap.ic_launcher))
        val large = requireNotNull(notification.getLargeIcon())
        val bitmap = render(requireNotNull(large.loadDrawable(context)), 96)
        try {
            var hasBrandColor = false
            var hasLightMark = false
            for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if (Color.alpha(pixel) == 0) continue
                if (Color.red(pixel) != Color.green(pixel) || Color.green(pixel) != Color.blue(pixel)) hasBrandColor = true
                if (Color.red(pixel) > 220 && Color.green(pixel) > 220 && Color.blue(pixel) > 220) hasLightMark = true
            }
            assertTrue("Use the actual colored Kitna launcher artwork", hasBrandColor && hasLightMark)
        } finally { bitmap.recycle() }
    }

    @Test fun privacyVersionCanUseOnlyTheRequiredMarkAndRetainItsOwnText() {
        val builder = Notification.Builder(context, "brand-test").setContentTitle("Kitna").setContentText("You have new activity")
        val result = NotificationBranding.apply(context, builder, includeLargeIcon = false)
        assertSame(builder, result)
        val notification = result.build()
        assertEquals(R.drawable.ic_notification, notification.smallIcon.resId)
        assertNull(notification.getLargeIcon())
        assertEquals("Kitna", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("You have new activity", notification.extras.getString(Notification.EXTRA_TEXT))
    }

    @Test fun colorRendererBoundsAllocationAndFallsBackWhenDrawableFails() {
        listOf(Float.NaN to 64, 0f to 64, 1f to 64, 3f to 192, 1000f to 256).forEach { (density, expectedSize) ->
            val bitmap = requireNotNull(NotificationBranding.renderLargeIcon(ColorDrawable(Color.GREEN), density))
            try { assertEquals(expectedSize, bitmap.width); assertEquals(expectedSize, bitmap.height) } finally { bitmap.recycle() }
        }
        val failing = object : Drawable() {
            override fun draw(canvas: Canvas) { throw IllegalStateException("Artwork could not be rendered") }
            override fun setAlpha(alpha: Int) = Unit
            override fun setColorFilter(colorFilter: ColorFilter?) = Unit
            @Deprecated("Required Drawable contract") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
        assertNull(NotificationBranding.renderLargeIcon(failing, 1f))
    }

    @Test fun deliveredActivityNotificationUsesKitnaSmallAndColorMarks() {
        val manager = context.getSystemService(NotificationManager::class.java)
        context.getSharedPreferences("activity_notifications", Context.MODE_PRIVATE).edit().clear().commit()
        manager.cancelAll()
        val notifier = ActivityNotifications(context)
        notifier.setEnabled(true); notifier.setActiveAccount("owner")
        val baseline = SharedSnapshot(RemoteGroup("group", "Trip"), emptyList(), myParticipantId = "self")
        notifier.onAcceptedSnapshot("owner", "local", baseline)
        notifier.onAcceptedSnapshot("owner", "local", baseline.copy(activity = listOf(RemoteActivity("new", "Added dinner", 100, "friend"))))
        val delivered = manager.activeNotifications.single().notification
        assertEquals(R.drawable.ic_notification, delivered.smallIcon.resId)
        assertNotNull(delivered.getLargeIcon())
        assertEquals(R.drawable.ic_notification, delivered.publicVersion.smallIcon.resId)
    }
}
