package com.trucklauncher

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Registro do próprio app (logs/app.log), junto com os registros do Xvfb, Wine e jogo. */
object AppLog {
    fun dir(context: Context) = File(context.filesDir, "logs").apply { mkdirs() }

    @Synchronized
    fun write(context: Context, message: String) {
        val time = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date())
        val file = File(dir(context), "app.log")
        if (file.length() > 512 * 1024) file.delete()
        file.appendText("[$time] $message\n")
    }
}
