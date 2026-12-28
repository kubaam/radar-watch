package com.ambry.radarwatch.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.system.Os

/**
 * Not a part of the app that runs in it: [RootOps.startHiddenDisplay] starts it as a process of its own under the system
 * account. Android lets an app open its next screen only on a display that it trusts, and an app cannot make such one.
 * On any other, Waze jumps to the driver's screen whenever it starts. The display goes away together with the process.
 */
object HiddenDisplay {
    private const val SYSTEM_UID = 1000

    /** Neither is in the SDK. */
    private const val DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
    private const val TRUSTED = 1 shl 10
    private const val FLAGS = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
        DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DESTROY_CONTENT_ON_REMOVAL or TRUSTED

    /** Nobody else would hold it. */
    private var display: VirtualDisplay? = null

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "WrongConstant") // There is no public way to a context without an app.
    @JvmStatic
    fun main(args: Array<String>) {
        Os::class.java.getMethod("setuid", Int::class.javaPrimitiveType).invoke(null, SYSTEM_UID)
        @Suppress("DEPRECATION") // Meant for the system only, and this runs as the system.
        Looper.prepareMainLooper()
        val threads = Class.forName("android.app.ActivityThread")
        val context = threads.getMethod("getSystemContext").invoke(threads.getMethod("systemMain").invoke(null)) as Context
        val pictures = drain(HiddenWaze.WIDTH, HiddenWaze.HEIGHT)
        display = context.getSystemService(DisplayManager::class.java)
            .createVirtualDisplay(args[0], HiddenWaze.WIDTH, HiddenWaze.HEIGHT, HiddenWaze.DENSITY, pictures.surface, FLAGS)
        Looper.loop()
    }

    /** Nobody looks at the pictures, but Waze would stop drawing if they were not taken away. */
    fun drain(width: Int, height: Int): ImageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).apply {
        setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, Handler(Looper.getMainLooper()))
    }
}
