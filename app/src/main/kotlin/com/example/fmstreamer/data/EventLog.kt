package com.example.fmstreamer.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.time.LocalDateTime

/** What happened, for the app's Log card: a small text file that survives restarts. */
class EventLog(context: Context) {
  private val file = File(context.filesDir, "watchdog.log")

  private val _recent = MutableStateFlow(readTail())

  /** The latest lines, newest last. */
  val recent: StateFlow<List<String>> = _recent.asStateFlow()

  @Synchronized fun add(message: String) {
    Log.i(TAG, message)
    file.appendText("${LocalDateTime.now().withNano(0)} $message\n")
    if (file.length() > MAX_BYTES) file.writeText(file.readLines().takeLast(500).joinToString("\n", postfix = "\n"))
    _recent.value = (_recent.value + "${LocalDateTime.now().withNano(0)} $message").takeLast(SHOWN)
  }

  private fun readTail(): List<String> =
    if (file.exists()) file.readLines().takeLast(SHOWN) else emptyList()

  private companion object {
    const val TAG = "FmStream"
    const val MAX_BYTES = 200_000
    const val SHOWN = 15
  }
}
