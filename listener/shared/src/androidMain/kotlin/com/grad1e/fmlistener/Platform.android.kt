package com.grad1e.fmlistener

import android.content.Context
import com.grad1e.fmlistener.data.Store

/** Saved strings in the app's private SharedPreferences. */
class PrefsStore(context: Context) : Store {
  private val prefs = context.getSharedPreferences("listener", Context.MODE_PRIVATE)

  override fun get(key: String): String? = prefs.getString(key, null)

  override fun set(key: String, value: String?) {
    prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
  }
}
