package com.example.fmstreamer

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.Closeable

/**
 * Runs [block], closing [resource] as soon as the caller is cancelled. Blocking socket and pipe
 * calls ignore coroutine cancellation (and thread interrupts); closing what they wait on is the
 * only way to unblock them, and it has to happen at cancel time, not after the block returns.
 */
suspend fun <T> closeOnCancel(resource: Closeable, block: suspend () -> T): T = coroutineScope {
  val closer = launch {
    try {
      awaitCancellation()
    } finally {
      runCatching { resource.close() }
    }
  }
  try {
    block()
  } finally {
    closer.cancel()
  }
}
