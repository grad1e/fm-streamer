package com.example.fmstreamer

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File

/** The stock FM app's recordings, and the ones this app started (the only ones it deletes). */
class Recordings(private val context: Context) {
  private val prefs = context.getSharedPreferences("recordings", Context.MODE_PRIVATE)

  val dir = File(Environment.getExternalStorageDirectory(), "Documents/FM Recordings")

  fun all(): List<File> =
    dir.listFiles { f -> f.isFile && f.name.endsWith(".mp3") }
      ?.sortedByDescending { it.lastModified() }
      .orEmpty()

  fun newest(): File? = all().firstOrNull()

  /** FM20261123_134521.mp3 -> epoch millis, or null. */
  fun startedAt(f: File): Long? {
    val m = Regex("""FM(\d{8}_\d{6})""").find(f.name) ?: return null
    return runCatching {
      java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).parse(m.groupValues[1])?.time
    }.getOrNull()
  }

  private var own: Set<String>
    get() = prefs.getStringSet("own", emptySet()).orEmpty()
    set(v) = prefs.edit().putStringSet("own", v).apply()

  fun markOwn(f: File) {
    own = own + f.absolutePath
  }

  /** This app's recordings beyond the newest [keep]. Never includes other files. */
  fun oldOwn(keep: Int): List<File> {
    val mine = own
    own = mine.filter { File(it).exists() }.toSet()
    return all().filter { it.absolutePath in mine }.drop(keep)
  }

  /**
   * Deletes [files]. With All files access it deletes directly; otherwise it asks Android's
   * media store, whose "Allow FM Streamer to delete…?" dialog the accessibility service confirms.
   */
  fun delete(files: List<File>): List<File> {
    if (files.isEmpty()) return emptyList()
    if (Environment.isExternalStorageManager()) return files.filter { it.delete() }
    if (Build.VERSION.SDK_INT < 30) return emptyList()
    val fm = FmControlService.instance ?: return emptyList()

    val uris = mediaUris(files)
    if (uris.isEmpty()) {
      Log.w(TAG, "recordings not in media store: ${files.map { it.name }}")
      return emptyList()
    }
    val request = MediaStore.createDeleteRequest(context.contentResolver, uris)
    val opts = if (Build.VERSION.SDK_INT >= 34) {
      @Suppress("DEPRECATION")
      ActivityOptions.makeBasic()
        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        .toBundle()
    } else null
    runCatching { request.send(context, 0, null, null, null, null, opts) }
      .onFailure { Log.w(TAG, "delete request failed", it); return emptyList() }
    fm.allowOwnDeleteRequest()
    Thread.sleep(2_000)
    return files.filter { !it.exists() }
  }

  private fun mediaUris(files: List<File>): List<Uri> {
    val base = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    val paths = files.map { it.absolutePath }
    val sel = "${MediaStore.MediaColumns.DATA} IN (${paths.joinToString { "?" }})"
    return context.contentResolver.query(base, arrayOf(MediaStore.MediaColumns._ID), sel, paths.toTypedArray(), null)
      ?.use { c -> buildList { while (c.moveToNext()) add(ContentUris.withAppendedId(base, c.getLong(0))) } }
      .orEmpty()
  }

  private companion object {
    const val TAG = "FmRecordings"
  }
}
