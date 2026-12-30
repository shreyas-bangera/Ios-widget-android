package com.ioswidgets.calendar

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
class LookTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Test fun `titles give events their icons`() {
        val expected = mapOf(
            "New Year’s Eve" to Kind.FIREWORKS, "Diwali/Deepavali" to Kind.FIREWORKS, "Christmas" to Kind.TREE, "Asha's Birthday" to Kind.CAKE,
            "Gym" to Kind.GYM, "Team lunch" to Kind.FOOD, "Dinner" to Kind.FOOD, "Rent due" to Kind.MONEY, "Weekly stand-up" to Kind.PEOPLE,
            "Work trip" to Kind.PLANE, "Call Mum" to Kind.PHONE, "Blood test" to Kind.HEALTH, "Republic Day" to Kind.FLAG,
            // Only whole words count.
            "Category review" to Kind.WORK, "Steam" to Kind.EVENT, "Something else" to Kind.EVENT, "" to Kind.EVENT,
        )
        for ((title, kind) in expected) assertEquals(title, kind, Kind.of(title))
    }

    @Test fun `looks are kept, copied and forgotten`() {
        val looks = Looks(app)
        assertEquals(Look(), looks.of(1))
        for (cover in listOf(Cover.None, Cover.Tinted, Cover.Picture(Scene.CITY), Cover.Photo("a.jpg"), Cover.Auto)) {
            for (kind in listOf(null, Kind.GYM)) {
                looks.set(1, Look(kind, cover))
                assertEquals(Look(kind, cover), Looks(app).of(1))
            }
        }
        looks.copy(1, 2)
        assertEquals(looks.of(1), looks.of(2))
        looks.forget(1)
        assertEquals(Look(), looks.of(1))
        assertEquals(Cover.Picture(Scene.FIREWORKS), Look().coverFor(Kind.FIREWORKS))
        assertEquals("The icon chosen decides the picture", Cover.Tinted, Look(Kind.GYM).coverFor(Kind.FIREWORKS))
    }

    @Test @Config(sdk = [26]) fun `a photo is kept small on Android 8`() = photo()

    @Test @Config(sdk = [34]) fun `a photo is kept small`() = photo()

    private fun photo() {
        val source = File(app.cacheDir, "big.png").apply {
            outputStream().use { Bitmap.createBitmap(3000, 2400, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val looks = Looks(app)
        val photo = looks.keep(Uri.fromFile(source))
        val kept = looks.file(photo)
        assertTrue(kept.length() > 0)
        val size = android.graphics.BitmapFactory.decodeFile(kept.path)
        assertTrue("${size.width}", size.width < 3000)
        looks.set(5, Look(cover = photo))
        kept.setLastModified(0)
        looks.set(6, Look(Kind.GYM))
        assertTrue("In use", kept.exists())
        looks.forget(5)
        assertFalse("No longer used", kept.exists())
    }
}
