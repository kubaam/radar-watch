package com.ambry.radarwatch.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.Display
import com.ambry.radarwatch.R
import com.ambry.radarwatch.core.SweepPlan
import com.ambry.radarwatch.ui.MainActivity
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Optional extras for rooted phones. Every call blocks and is safe to make without root. */
object RootOps {
    private const val TAG = "RadarWatch"
    private const val SCRIPT = "/data/adb/service.d/radar-watch.sh"
    private const val MONITOR = "/data/adb/radar-watch/monitor.sh"
    private const val MONITOR_SECOND = "/data/adb/radar-watch/monitor2.sh"
    private const val STATE_DIR = "/data/adb/radar-watch"
    private const val ASK_TIMEOUT_MS = 30_000L
    private const val ASK_PAUSE_MS = 20L
    /** Start of an awk rule that remembers in d the display of the tasks listed below. */
    private const val STACK_DISPLAY = "/^RootTask|^Stack/ { d = \$0; sub(/.*displayId=/, \"\", d); sub(/ .*/, \"\", d)"
    private const val HIDDEN_DISPLAY = "com.ambry.radarwatch.service.HiddenDisplay"
    private val SAFE_PATH = Regex("[A-Za-z0-9_.~=/+-]+")
    private val SAFE_COMPONENT = Regex("[A-Za-z0-9_.$]+/[A-Za-z0-9_.$]+")

    /**
     * Grants permissions, exempts the app from battery limits and installs a boot watchdog that
     * revives the service when Android kills it.
     */
    fun enable(context: Context): Boolean {
        val pkg = context.packageName
        val watchdog = context.resources.openRawResource(R.raw.watchdog).bufferedReader().use { it.readText() }
        val monitor = context.resources.openRawResource(R.raw.monitor).bufferedReader().use { it.readText() }
        val second = context.resources.openRawResource(R.raw.monitor2).bufferedReader().use { it.readText() }
        val grants = PERMISSIONS.joinToString("\n") { "pm grant $pkg android.permission.$it" }
        return run(
            """
            [ "$(id -u)" = 0 ] || exit 1
            $grants
            cmd deviceidle whitelist +$pkg
            cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow
            mkdir -p $STATE_DIR
            """.trimIndent() + "\ncat > $SCRIPT <<'RADAR_WATCH_EOF'\n$watchdog\nRADAR_WATCH_EOF\n" +
                "cat > $MONITOR <<'RADAR_WATCH_EOF'\n$monitor\nRADAR_WATCH_EOF\n" +
                "cat > $MONITOR_SECOND <<'RADAR_WATCH_EOF'\n$second\nRADAR_WATCH_EOF\n" +
                """
                chmod 700 $SCRIPT
                touch $STATE_DIR/enabled
                [ -f $STATE_DIR/pid ] && kill "$(cat $STATE_DIR/pid)" 2>/dev/null
                setsid sh $SCRIPT </dev/null >/dev/null 2>&1 &
                exit 0
                """.trimIndent(),
        )
    }

    /** Undoes [enable]; granted permissions stay, the user can revoke them in system settings. */
    fun disable(context: Context): Boolean = run(
        """
        [ -f $STATE_DIR/pid ] && kill "$(cat $STATE_DIR/pid)" 2>/dev/null
        cmd deviceidle whitelist -${context.packageName}
        [ -f $STATE_DIR/monitor ] && sh $MONITOR restore
        rm -rf $STATE_DIR $SCRIPT
        exit 0
        """.trimIndent(),
    )

    fun allowAppReports(context: Context, allow: Boolean): Boolean = run(
        "cmd notification ${if (allow) "allow_listener" else "disallow_listener"} " +
            ComponentName(context, AppReportListener::class.java).flattenToString(),
    )

    /** Keeps the accessibility services of other apps as they are. */
    fun allowScreenReports(context: Context, allow: Boolean): Boolean {
        val own = ComponentName(context, ScreenReportReader::class.java).flattenToString()
        return run(
            """
            [ "$(id -u)" = 0 ] || exit 1
            all=$(settings get secure enabled_accessibility_services) || exit 1
            [ "${'$'}all" = null ] && all=
            others=$(echo "${'$'}all" | tr ':' '\n' | grep -vxF '$own' | grep . | tr '\n' ':')
            settings put secure enabled_accessibility_services "${'$'}{others}${if (allow) own else ""}"
            ${if (allow) "settings put secure accessibility_enabled 1" else ""}
            """.trimIndent(),
        )
    }

    /** Replaces this very app, so the process usually ends before the answer comes. */
    fun install(apk: File, timeoutSeconds: Long): Boolean =
        run("cat '${apk.path}' | pm install -r -S ${apk.length()}", timeoutSeconds)

    /** While capturing, the monitor script owns the Wi-Fi switch and turns it back on itself; its state file exists for exactly that long. */
    fun switchWifiOn(): Boolean = ask("[ -f $STATE_DIR/monitor ] || cmd wifi set-wifi-enabled enabled")

    fun switchBluetoothOn(): Boolean = run("svc bluetooth enable")

    /** Unlike a start from our own background process, this one lets the service use the camera. */
    fun startWatching(context: Context, action: String?): Boolean = run(
        "am start-foreground-service -n " + ComponentName(context, WatchService::class.java).flattenToString() +
            action?.let { " -a $it" }.orEmpty(),
    )

    /** Android does not let apps open themselves from the background. */
    fun openApp(context: Context): Boolean =
        run("am start -n " + ComponentName(context, MainActivity::class.java).flattenToString())

    /** Opens another app on a display of ours, which only root may do. A locked phone would keep it asleep. */
    fun openOnDisplay(activity: ComponentName, display: Int, unlock: Boolean): Boolean {
        val name = activity.flattenToString()
        // The other app chose the name of its activity, and this goes to a root shell.
        if (!SAFE_COMPONENT.matches(name)) return false
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        val start = "am start --display $display -f $flags -n '$name'"
        // An app that opens its next screen by itself is sent to the main display by Android, over the map of the driver.
        // It has to go back before it draws anything. An app that is slow to start may also fall asleep before it is
        // ready, the second start wakes it up.
        val back = "end=\$((SECONDS + 10))\nwhile [ \$SECONDS -lt \$end ]; do\n" +
            "id=\$(am stack list | awk '$STACK_DISPLAY; id = \$2; sub(/id=/, \"\", id) } " +
            "/ ${activity.packageName}\\/.*topActivity=/ { if (d == ${Display.DEFAULT_DISPLAY}) print id }')\n" +
            "[ -n \"\$id\" ] && am display move-stack \$id $display\nsleep 0.2\ndone"
        return ask((if (unlock) "wm dismiss-keyguard\n" else "") + "$start\n$back\n$start")
    }

    /** Starts [HiddenDisplay] from the [apk] of this app. It ends with the app at the latest. The [name] must need no quoting. */
    fun startHiddenDisplay(apk: String, name: String): Boolean {
        if (!SAFE_PATH.matches(apk)) return false
        return ask(
            "pkill -f $HIDDEN_DISPLAY\n(\n" +
                "CLASSPATH='$apk' app_process /system/bin $HIDDEN_DISPLAY '$name' &\n" +
                "while [ -d /proc/${android.os.Process.myPid()} ] && kill -0 \$!; do sleep 3; done\nkill \$!\n) &\ntrue",
        )
    }

    fun stopHiddenDisplay(): Boolean = ask("pkill -f $HIDDEN_DISPLAY")

    fun pressBack(display: Int): Boolean = ask("input -d $display keyevent 4")

    /** Takes the sound from another app, and with it the right to turn down the driver's music. */
    fun setMuted(name: String, muted: Boolean): Boolean {
        val mode = if (muted) "ignore" else "default"
        return ask("appops set $name PLAY_AUDIO $mode && appops set $name TAKE_AUDIO_FOCUS $mode")
    }

    /** Whether the app has something on the [display]. A task that was killed stays in the list, only without an activity. */
    fun isOpen(name: String, display: Int, visible: Boolean = false): Boolean = ask(
        "am stack list | awk '$STACK_DISPLAY } " +
            "/ $name\\/.*${if (visible) "visible=true.*" else ""}topActivity=/ { if (d == $display) found = 1 } END { exit !found }'",
    )

    fun stopApp(name: String): Boolean = ask("am force-stop $name")

    fun switchLocationOn(): Boolean = run("cmd location set-location-enabled true")

    /** Tells the watchdog whether the user wants the service running. */
    fun setWatched(watched: Boolean): Boolean = run(
        "[ -d $STATE_DIR ] || exit 0\n" + if (watched) "touch $STATE_DIR/enabled" else "rm -f $STATE_DIR/enabled",
    )

    /**
     * Root shell that scans Wi-Fi once for every line written to it. Android limits apps to four
     * scans in two minutes, root is exempt. The shell ends by itself when the app dies.
     * The line says what to scan: "full" for everything, "near" for the channels that reach farthest, or the
     * frequencies themselves, which keeps a connection to a hotspot alive. With " passive" at the end the phone only
     * listens, on each channel for longer than the pause between two beacons.
     */
    fun openWifiScanner(): Process? = try {
        ProcessBuilder("su", "-c", WIFI_SCANNER).start()
    } catch (e: IOException) {
        Log.i(TAG, "No root: ${e.message}")
        null
    }

    /**
     * Starts capturing all Wi-Fi frames that match [pattern]. The process prints READY or UNSUPPORTED
     * first, then matching frames. Closing its input ends it and brings normal Wi-Fi back.
     */
    fun openWifiMonitor(pattern: String): Process? = openMonitor(MONITOR, pattern)

    /** The same on a second Wi-Fi chip, which leaves normal Wi-Fi alone. Waits until there is one. */
    fun openSecondMonitor(pattern: String): Process? = openMonitor(MONITOR_SECOND, pattern)

    private fun openMonitor(script: String, pattern: String): Process? = try {
        ProcessBuilder("su", "-c", "sh $script '$pattern'").redirectErrorStream(true).start()
    } catch (e: IOException) {
        Log.i(TAG, "No root: ${e.message}")
        null
    }

    /**
     * A quick sweep takes a third of a second instead of four. Never while the chip captures. A chip without 5 GHz
     * refuses the whole list, then at least the farthest channels are scanned. Without a working iw only now and then
     * a request becomes an ordinary scan, less often on a hotspot, which suffers from it.
     */
    internal val WIFI_SCANNER = """
        near="${SweepPlan.FARTHEST.joinToString(" ")}"
        iw dev wlan0 info >/dev/null 2>&1 && sweeps=1
        n=0
        while read -r kind; do
            n=${'$'}((n+1))
            every=3
            passive=
            case "${'$'}kind" in *" passive") passive=passive; kind=${'$'}{kind% passive} ;; esac
            case "${'$'}kind" in
                near) list=${'$'}near ;;
                full) list= ;;
                *) list=${'$'}kind; every=5 ;;
            esac
            if [ -z "${'$'}list" ] || { [ -z "${'$'}sweeps" ] && [ ${'$'}((n%every)) = 0 ]; }; then
                cmd wifi start-scan >/dev/null
            elif [ -n "${'$'}sweeps" ] && [ "${'$'}(cat /sys/module/wlan/parameters/con_mode 2>/dev/null)" != 4 ]; then
                { iw dev wlan0 scan freq ${'$'}list flush ${'$'}passive || { [ "${'$'}list" != "${'$'}near" ] && iw dev wlan0 scan freq ${'$'}near flush ${'$'}passive; }; } |
                    grep -E '^BSS|signal:|SSID:'
            fi
        done 2>/dev/null
    """.trimIndent()

    private class Shell(val process: Process) {
        val answers = process.inputStream.bufferedReader()
    }

    private var shell: Shell? = null

    /**
     * Like [run], but in one shell that stays open, for what is asked every few seconds: root managers show a message
     * for every new one. It ends together with the app.
     */
    @Synchronized
    private fun ask(script: String): Boolean {
        try {
            val open = shell?.takeIf { it.process.isAlive } ?: Shell(ProcessBuilder("su").redirectErrorStream(true).start()).also { shell = it }
            open.process.outputStream.run {
                write("(\n$script\n) </dev/null >/dev/null 2>&1; echo \$?\n".toByteArray())
                flush()
            }
            val deadline = SystemClock.elapsedRealtime() + ASK_TIMEOUT_MS
            while (!open.answers.ready()) {
                if (SystemClock.elapsedRealtime() > deadline || !open.process.isAlive) throw IOException("No answer")
                Thread.sleep(ASK_PAUSE_MS)
            }
            return open.answers.readLine() == "0"
        } catch (e: IOException) {
            Log.i(TAG, "Root shell: ${e.message}")
            shell?.process?.destroyForcibly()
            shell = null
            return false
        }
    }

    private fun run(script: String, timeoutSeconds: Long = 30): Boolean {
        val process = try {
            ProcessBuilder("su").redirectErrorStream(true).redirectOutput(File("/dev/null")).start()
        } catch (e: IOException) {
            Log.i(TAG, "No root: ${e.message}")
            return false
        }
        try {
            process.outputStream.bufferedWriter().use { it.write(script + "\n") }
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                Log.w(TAG, "Root shell timed out")
                return false
            }
            return process.exitValue() == 0
        } catch (e: IOException) {
            Log.w(TAG, "Root shell failed", e)
            return false
        } finally {
            process.destroyForcibly()
        }
    }

    private val PERMISSIONS = listOf(
        "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION",
        "POST_NOTIFICATIONS", "BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "BLUETOOTH_ADVERTISE",
    )
}
