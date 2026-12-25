package com.smanager.karaokemic

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Последние события и ошибки для экрана «Диагностика». Хранятся только на телефоне. */
object ErrorLog {
    private const val LIMIT = 40
    private val lines = ArrayDeque<String>()
    private var app: Context? = null

    @Synchronized
    fun init(context: Context) {
        if (app != null) return
        app = context.applicationContext
        val saved = prefs()?.getString("log", null).orEmpty()
        if (saved.isNotEmpty()) lines.addAll(saved.split('\n'))
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            add("СБОЙ приложения: " + e.stackTraceToString().take(1500).replace('\n', ' '), now = true)
            previous?.uncaughtException(t, e)
        }
    }

    @Synchronized
    fun add(text: String, now: Boolean = false) {
        lines.addLast(SimpleDateFormat("dd.MM HH:mm:ss", Locale.ROOT).format(Date()) + " " + text)
        while (lines.size > LIMIT) lines.removeFirst()
        val e = prefs()?.edit()?.putString("log", lines.joinToString("\n")) ?: return
        if (now) e.commit() else e.apply()
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n").ifEmpty { "ошибок не было" }

    private fun prefs() = app?.getSharedPreferences("log", Context.MODE_PRIVATE)
}
