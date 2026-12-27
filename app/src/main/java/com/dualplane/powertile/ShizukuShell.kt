package com.dualplane.powertile

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

object ShizukuShell {
    const val REQ_CODE = 6701

    fun isBinderAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun hasPermission(): Boolean = try {
        isBinderAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun requestPermission(): Boolean = try {
        if (isBinderAlive() && !hasPermission()) {
            Shizuku.requestPermission(REQ_CODE)
            true
        } else {
            false
        }
    } catch (_: Throwable) {
        false
    }

    fun exec(cmd: String, timeoutMs: Long = 3500L): Pair<Int, String> {
        if (!hasPermission()) return -1 to "shizuku_no_permission"
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val proc = method.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
            val out = StringBuilder()
            val readerThread = Thread {
                try {
                    BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                        var line: String?
                        while (br.readLine().also { line = it } != null) {
                            out.append(line).append('\n')
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            readerThread.start()
            val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
            }
            readerThread.join(400)
            val code = if (finished) proc.exitValue() else -2
            code to out.toString().trim()
        } catch (t: Throwable) {
            -3 to (t.message ?: t.javaClass.simpleName)
        }
    }
}
