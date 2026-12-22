package com.ambry.radarwatch

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ambry.radarwatch.core.CameraKind
import com.ambry.radarwatch.core.GeoPoint
import com.ambry.radarwatch.core.SignText
import com.ambry.radarwatch.core.SpeedCamera
import com.ambry.radarwatch.data.CameraDb
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/** Checks the parts that need a real phone: on-device text recognition and SQLite. */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val db = CameraDb.get(InstrumentationRegistry.getInstrumentation().targetContext)

    // Mid-Atlantic, so the test never touches real cameras in the app's database.
    private val lat = 30.0
    private val lon = -40.0

    @After
    fun cleanUp() {
        db.replaceRegion(REGION, emptyList(), 0)
    }

    @Test
    fun readsSignInFullHdFrame() {
        assertTrue(recognise("MĚŘENÍ", "RYCHLOSTI", signWidth = 100))
        assertTrue(recognise("ÚSEKOVÉ", "MĚŘENÍ", signWidth = 100))
        assertFalse(recognise("PRAHA", "CENTRUM", signWidth = 100))
    }

    @Test
    fun storesReplacesAndHides() {
        val section = SpeedCamera("test", "1", CameraKind.SECTION, lat, lon, 80, 90, false, GeoPoint(lat, lon + 0.01))
        val spot = SpeedCamera("test", "2", CameraKind.SPOT, lat, lon + 0.001, null, null, true)
        db.replaceRegion(REGION, listOf(section, spot), 0)
        assertEquals(setOf(section, spot), db.near(lat, lon, 500.0).toSet())
        assertTrue(db.near(lat + 1, lon, 500.0).isEmpty())

        db.replaceRegion(REGION, listOf(section), 0)
        assertEquals(listOf(section), db.near(lat, lon, 500.0))

        val report = SpeedCamera("test", "3", CameraKind.REPORTED, lat, lon)
        db.replaceRegion(REGION, listOf(report), 0)
        db.hide(report)
        assertTrue(db.near(lat, lon, 500.0).isEmpty())
    }

    /** Draws a sign on a Full HD "road" frame and runs it through the same recogniser as the service. */
    private fun recognise(line1: String, line2: String, signWidth: Int): Boolean {
        val frame = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        canvas.drawColor(Color.rgb(120, 130, 135))
        val sign = RectF(1300f, 400f, 1300f + signWidth, 400f + signWidth * 0.5f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.rgb(27, 79, 156)
        canvas.drawRoundRect(sign, 8f, 8f, paint)
        paint.color = Color.WHITE
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = signWidth * 0.15f
        canvas.drawText(line1, sign.centerX(), sign.top + signWidth * 0.2f, paint)
        canvas.drawText(line2, sign.centerX(), sign.top + signWidth * 0.4f, paint)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val text = Tasks.await(recognizer.process(InputImage.fromBitmap(frame, 0)), 30, TimeUnit.SECONDS).text
            return SignText.isEnforcementSign(text)
        } finally {
            recognizer.close()
        }
    }

    private companion object {
        const val REGION = "device-test"
    }
}
