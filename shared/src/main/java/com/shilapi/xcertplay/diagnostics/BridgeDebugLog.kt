package com.shilapi.xcertplay.diagnostics

import android.content.Context
import java.io.File
import java.io.FileWriter

/**
 * Shared external-files helper for optional bridge debug logs and marker files.
 * Never hardcodes an applicationId path so com.tencent.mm and jp.pioneer.ceam.test both resolve
 * to their own app-scoped external files directory.
 */
object BridgeDebugLog {
    @Volatile
    private var baseDir: File? = null

    fun init(context: Context) {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        baseDir = dir
    }

    fun file(name: String): File? = baseDir?.let { File(it, name) }

    fun append(line: String) {
        val target = file("bridge_debug.log") ?: return
        runCatching {
            target.parentFile?.mkdirs()
            FileWriter(target, true).use { writer ->
                writer.append(System.currentTimeMillis().toString())
                    .append(' ')
                    .append(line)
                    .append('\n')
            }
        }
    }
}
