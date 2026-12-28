package com.ambry.radarwatch.service

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** What the app heard and did, one file a day. The linked phone downloads the files, see [FileReceiver]. */
object DebugLog {
    private const val TAG = "RadarWatch"
    private const val MAX_FILE_BYTES = 3L * 1024 * 1024
    private const val KEEP_FILES = 7
    private const val TAIL_BYTES = 48 * 1024
    private val NAME = Regex("log_\\d{8}\\.txt")

    private val writer = Executors.newSingleThreadExecutor()
    @Volatile private var dir: File? = null

    fun isLog(name: String): Boolean = NAME.matches(name)

    /** Also readable before the first unlock, when the car turns the phone on. */
    fun ownDir(context: Context): File = File(context.createDeviceProtectedStorageContext().noBackupFilesDir, "logs")

    /** Files from the dash phone, on the phone that controls it. */
    fun receivedDir(context: Context): File = File(context.createDeviceProtectedStorageContext().noBackupFilesDir, "logs_dash")

    @Synchronized
    fun open(context: Context) {
        if (dir != null) return
        dir = ownDir(context).apply { mkdirs() }
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            write(Date(), "CRASH in ${thread.name}: ${Log.getStackTraceString(error)}")
            next?.uncaughtException(thread, error)
        }
        add("Started, version ${AppUpdater.installedVersion(context)}, Android ${android.os.Build.VERSION.RELEASE}, ${android.os.Build.MODEL}")
    }

    fun add(text: String) {
        val at = Date()
        writer.execute { write(at, text) }
    }

    /** Waits until everything added so far is in the file. */
    fun flush() = writer.submit {}.get()

    @Synchronized
    private fun write(at: Date, text: String) {
        val folder = dir ?: return
        try {
            val file = File(folder, "log_${SimpleDateFormat("yyyyMMdd", Locale.US).format(at)}.txt")
            if (!file.exists()) prune(folder, KEEP_FILES - 1)
            if (file.length() < MAX_FILE_BYTES) file.appendText("${SimpleDateFormat("HH:mm:ss", Locale.US).format(at)} $text\n")
        } catch (e: IOException) {
            Log.w(TAG, "The debug log was not written: ${e.message}")
        }
    }

    fun files(folder: File): List<File> = folder.listFiles().orEmpty().filter { isLog(it.name) }.sortedBy { it.name }

    fun prune(folder: File, keep: Int = KEEP_FILES) = files(folder).dropLast(keep).forEach { it.delete() }

    /** The last lines of the newest file, the newest first. */
    fun tail(folder: File, lines: Int): List<String> {
        val file = files(folder).lastOrNull() ?: return emptyList()
        return try {
            val bytes = readPart(file, maxOf(0, file.length() - TAIL_BYTES), TAIL_BYTES)
            String(bytes).lines().filter { it.isNotBlank() }.takeLast(lines).reversed()
        } catch (e: IOException) {
            Log.w(TAG, "The debug log cannot be read: ${e.message}")
            emptyList()
        }
    }
}

/** Up to [max] bytes of [file] from [at], fewer at its end. */
internal fun readPart(file: File, at: Long, max: Int): ByteArray = RandomAccessFile(file, "r").use {
    val size = (it.length() - at).coerceIn(0, max.toLong()).toInt()
    it.seek(at)
    ByteArray(size).also(it::readFully)
}
