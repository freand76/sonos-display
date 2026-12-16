package se.sonosdisplay

import java.io.IOException

/** Restarts the frame through su, without the confirmation of the power button's menu. */
object Reboot {
    /** True when su runs commands as root for this app. Blocking. */
    fun canRoot(): Boolean = su("true")

    /** Restarts the frame; returns only when that failed, with false. Blocking. */
    fun now(): Boolean = su("reboot")

    /** Runs [command] as root; true when it ended well. A reboot that works never returns. */
    private fun su(command: String): Boolean = try {
        ProcessBuilder("su", "-c", command).redirectErrorStream(true).start().waitFor() == 0
    } catch (e: IOException) {
        false
    } catch (e: InterruptedException) {
        false
    }
}
