package com.example.fmstreamer

import android.util.Log
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import kotlin.concurrent.thread

/** A point in a recording: where a station change took effect. */
data class StreamMark(val id: Long, val file: File, val offset: Long)

/**
 * Minimal HTTP server:
 *   GET  /          the listening page
 *   GET  /stream    live MP3, following the newest recording
 *   GET  /status    JSON state (station, song, station list)
 *   POST /tune?f=93.5, /next, /prev, /refresh-stations, /restart, /radio/on, /radio/off
 */
class HttpServer(
  private val port: Int,
  private val recordings: Recordings,
  private val api: (method: String, path: String, query: Map<String, String>) -> String?,
  private val marks: (Long) -> StreamMark? = { null },
  private val onListen: () -> Unit = {},
  private val onLeave: () -> Unit = {},
  /** In direct FM mode: the live AAC audio; null in FM-app (recording) mode. */
  private val live: () -> Broadcaster? = { null },
) {
  @Volatile private var server: ServerSocket? = null

  /** Number of browsers/players currently connected to /stream. */
  val listeners = java.util.concurrent.atomic.AtomicInteger()

  fun start() {
    val s = ServerSocket(port)
    server = s
    thread(name = "http-accept", isDaemon = true) {
      while (!s.isClosed) {
        val c = runCatching { s.accept() }.getOrNull() ?: break
        thread(name = "http-client", isDaemon = true) { handle(c) }
      }
    }
    Log.i(TAG, "listening on $port")
  }

  fun stop() {
    runCatching { server?.close() }
  }

  private fun handle(c: Socket): Unit = c.use {
    try {
      val reader = c.getInputStream().bufferedReader()
      val requestLine = reader.readLine() ?: return@use
      while (reader.readLine()?.isNotEmpty() == true) Unit // skip headers
      val parts = requestLine.split(" ")
      val method = parts.getOrElse(0) { "GET" }
      val raw = parts.getOrElse(1) { "/" }
      val path = raw.substringBefore('?')
      val query = raw.substringAfter('?', "").split('&').filter { '=' in it }.associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
      }
      val out = c.getOutputStream()
      when (path) {
        "/stream" -> {
          val b = live()
          if (b != null) liveStream(out, b, query["mark"]?.toLongOrNull())
          else stream(out, query["mark"]?.toLongOrNull()?.let(marks))
        }
        "/", "/index.html" -> respond(out, "text/html; charset=utf-8", PAGE)
        "/manifest.json" -> respond(out, "application/manifest+json", MANIFEST)
        "/icon.svg" -> respond(out, "image/svg+xml", ICON)
        else -> api(method, path, query)?.let { respond(out, "application/json", it) }
          ?: respond(out, "text/plain", "not found", "404 Not Found")
      }
    } catch (_: SocketException) {
      // listener went away
    } catch (e: Exception) {
      Log.w(TAG, "request failed", e)
    }
  }

  private fun respond(out: OutputStream, type: String, body: String, code: String = "200 OK") {
    val bytes = body.toByteArray()
    out.write(
      ("HTTP/1.0 $code\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\n" +
        "Cache-Control: no-cache\r\nConnection: close\r\n\r\n").toByteArray()
    )
    out.write(bytes)
    out.flush()
  }

  /** Sends the newest recording as it grows; switches when a new recording starts. */
  private fun stream(out: OutputStream, mark: StreamMark? = null) {
    out.write("HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\nCache-Control: no-cache\r\n\r\n".toByteArray())
    val buf = ByteArray(8192)
    var current: File? = null
    var raf: RandomAccessFile? = null
    var lastScan = 0L
    listeners.incrementAndGet()
    onListen()
    try {
      while (true) {
        val now = System.currentTimeMillis()
        if (now - lastScan > 2000) {
          lastScan = now
          val latest = recordings.newest()
          if (latest != null && latest != current) {
            val first = current == null
            raf?.close()
            current = latest
            raf = RandomAccessFile(latest, "r").also {
              // first file: start ~10 s back (at 224 kbps) so the player's buffer fills at once and
              // sound starts right away instead of waiting for real-time data; later files: from the start
              // after a station change (mark): start exactly where the new station begins
              if (first) it.seek(
                if (mark != null && mark.file == latest) minOf(mark.offset, it.length())
                else maxOf(0L, it.length() - START_BACK_BYTES)
              )
            }
            Log.i(TAG, "streaming ${latest.name}")
          }
        }
        if (live() != null) break // switched to direct mode: end, the page reconnects
        val n = raf?.read(buf) ?: -1
        if (n > 0) out.write(buf, 0, n) else Thread.sleep(200)
      }
    } finally {
      listeners.decrementAndGet()
      raf?.close()
      onLeave()
    }
  }

  /**
   * Direct mode: sends AAC frames as they're encoded. A new listener first gets a short burst of
   * recent audio so playback starts at once; after a station change ([mark]) it starts exactly
   * where the new station begins.
   */
  private fun liveStream(out: OutputStream, b: Broadcaster, mark: Long?) {
    out.write("HTTP/1.0 200 OK\r\nContent-Type: audio/aac\r\nCache-Control: no-cache\r\n\r\n".toByteArray())
    listeners.incrementAndGet()
    onListen()
    try {
      var n = mark?.takeIf { it <= b.next + Broadcaster.FRAMES_PER_SECOND } ?: (b.next - BURST_FRAMES)
      while (live() === b) { // mode switched: end, the page reconnects to the new source
        val (got, frame) = b.get(n, 5_000) ?: continue // radio off: wait for audio to come back
        out.write(frame)
        n = got + 1
      }
    } finally {
      listeners.decrementAndGet()
      onLeave()
    }
  }

  companion object {
    const val TAG = "FmHttp"
    /** Recent audio sent to a new listener so its player starts straight away (~2 s). */
    const val BURST_FRAMES = 2 * Broadcaster.FRAMES_PER_SECOND
    const val START_BACK_BYTES = 280_000L // ~10 s of 224 kbps MP3

    val ICON = """
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96"><rect width="96" height="96" rx="22" fill="#0f766e"/>
<rect x="18" y="34" width="60" height="42" rx="8" fill="#fff"/><circle cx="36" cy="55" r="10" fill="#0f766e"/>
<rect x="54" y="46" width="16" height="4" rx="2" fill="#0f766e"/><rect x="54" y="56" width="16" height="4" rx="2" fill="#0f766e"/>
<path d="M30 34 L66 18" stroke="#fff" stroke-width="4" stroke-linecap="round"/></svg>
""".trim()

    val MANIFEST = """
{"name":"Radio","short_name":"Radio","start_url":"/","display":"standalone",
 "background_color":"#f6f4ef","theme_color":"#0f766e",
 "icons":[{"src":"/icon.svg","sizes":"any","type":"image/svg+xml"}]}
""".trim()

    val PAGE = """
<!doctype html>
<html lang="en"><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="theme-color" content="#0f766e">
<link rel="manifest" href="/manifest.json">
<link rel="icon" href="/icon.svg">
<link rel="apple-touch-icon" href="/icon.svg">
<title>Radio</title>
<style>
:root{--bg:#f6f4ef;--card:#fff;--ink:#1c1917;--muted:#6b6560;--brand:#0f766e;--brand-ink:#fff;--soft:#e7f3f1;--line:#e6e1d8;--bad:#b42318}
@media (prefers-color-scheme:dark){:root{--bg:#141412;--card:#1f1f1c;--ink:#f5f3ee;--muted:#a8a29e;--brand:#2dd4bf;--brand-ink:#08201d;--soft:#173532;--line:#2e2d29;--bad:#f87171}}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
body{margin:0;background:var(--bg);color:var(--ink);font:18px/1.4 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
main{max-width:480px;margin:0 auto;padding:20px 16px 40px}
h1{font-size:22px;margin:0 0 14px;display:flex;align-items:center;gap:10px}
h1 img{width:32px;height:32px}
.now{background:var(--card);border:1px solid var(--line);border-radius:24px;padding:24px 16px;text-align:center}
.label{font-size:15px;color:var(--muted)}
.station{font-size:34px;font-weight:700;margin:4px 0 0;letter-spacing:.5px;min-height:1.2em}
.freq{font-size:18px;color:var(--muted)}
.song{font-size:16px;color:var(--muted);margin-top:6px;min-height:1.4em}
.controls{display:flex;align-items:center;justify-content:center;gap:22px;margin-top:20px}
.round{border:0;border-radius:50%;display:grid;place-items:center;cursor:pointer}
.play{width:112px;height:112px;background:var(--brand);color:var(--brand-ink);box-shadow:0 6px 18px rgba(15,118,110,.35)}
.play svg{width:52px;height:52px}
.step{width:64px;height:64px;background:var(--soft);color:var(--ink)}
.step svg{width:30px;height:30px}
.round:active{transform:scale(.96)}
.round:disabled{opacity:.4}
.hint{margin-top:12px;font-size:17px;font-weight:600;color:var(--brand);min-height:1.4em}
.hint.bad{color:var(--bad)}
h2{font-size:18px;margin:26px 4px 10px}
.grid{display:grid;grid-template-columns:1fr 1fr;gap:10px}
.st{background:var(--card);border:2px solid var(--line);border-radius:18px;padding:14px 12px;text-align:left;color:var(--ink);font:inherit;cursor:pointer;min-height:76px}
.st b{display:block;font-size:19px}
.st span{font-size:15px;color:var(--muted)}
.st.on{border-color:var(--brand);background:var(--soft)}
.st.on span::after{content:" · playing";color:var(--brand);font-weight:600}
.st:disabled{opacity:.5}
.empty{color:var(--muted);font-size:16px;padding:8px 4px}
.help{margin-top:28px;text-align:center}
.link{background:none;border:0;color:var(--muted);font:inherit;font-size:15px;text-decoration:underline;cursor:pointer;padding:10px}
.spin{display:inline-block;width:16px;height:16px;border:3px solid currentColor;border-right-color:transparent;border-radius:50%;animation:r .8s linear infinite;vertical-align:-2px;margin-right:6px}
@keyframes r{to{transform:rotate(1turn)}}
/* stations and prev/next only while listening */
body:not(.listening) #stations{display:none}
body:not(.listening) .step{visibility:hidden}
</style></head>
<body><main>
<h1><img src="/icon.svg" alt="">Radio</h1>

<section class="now" aria-live="polite">
  <div class="label">Now on the radio</div>
  <div class="station" id="station">…</div>
  <div class="freq" id="freq"></div>
  <div class="song" id="song"></div>
  <div class="controls">
    <button class="round step" id="prev" aria-label="Previous station"><svg viewBox="0 0 24 24"><path fill="currentColor" d="M15.4 5.4 14 4l-8 8 8 8 1.4-1.4L8.8 12z"/></svg></button>
    <button class="round play" id="play" aria-label="Play"><svg viewBox="0 0 24 24" id="playIcon"><path fill="currentColor" d="M8 5v14l11-7z"/></svg></button>
    <button class="round step" id="next" aria-label="Next station"><svg viewBox="0 0 24 24"><path fill="currentColor" d="M8.6 18.6 10 20l8-8-8-8-1.4 1.4 6.6 6.6z"/></svg></button>
  </div>
  <div class="hint" id="hint">Tap the big button to listen</div>
</section>

<section id="stations">
<h2>Choose a station</h2>
<div class="grid" id="list"><div class="empty">Loading stations…</div></div>
</section>

<div class="help"><button class="link" id="fix">Sound not working? Tap here</button></div>
</main>
<script>
const ${'$'} = id => document.getElementById(id);
const PLAY = '<path fill="currentColor" d="M8 5v14l11-7z"/>';
const STOP = '<path fill="currentColor" d="M6 6h12v12H6z"/>';
// Two players are used during a station change: the old one keeps playing until the new one
// actually makes sound, then they swap. Event handlers only act for the current player.
function makePlayer() {
  const a = new Audio();
  a.preload = 'none';
  a.addEventListener('playing', () => { if (a === audio && want && !changing && !antennaWarned) hint('Playing'); });
  a.addEventListener('error', () => { if (a === audio && want && !changing) { hint('Reconnecting…', false, true); setTimeout(connect, 3000); } });
  a.addEventListener('ended', () => { if (a === audio && want && !changing) setTimeout(connect, 1000); });
  return a;
}
function stopPlayer(a) { a.pause(); a.removeAttribute('src'); a.load(); }
function waitPlaying(a, ms) {
  return new Promise(res => {
    const t = setTimeout(() => { a.removeEventListener('playing', ok); res(false); }, ms);
    function ok() { clearTimeout(t); res(true); }
    a.addEventListener('playing', ok, { once: true });
  });
}
let audio = makePlayer();
let want = false, status = null, changing = null, lastTime = 0, stuckSince = 0, antennaWarned = false;

function hint(text, bad, spin) {
  const h = ${'$'}('hint');
  h.className = 'hint' + (bad ? ' bad' : '');
  h.innerHTML = (spin ? '<span class="spin"></span>' : '') + text;
}
function nameOf(s) { return s && s.name ? s.name : 'Station'; }

function connect() {
  audio.src = '/stream?t=' + Date.now();
  audio.play().catch(() => {});
  lastTime = 0; stuckSince = Date.now();
}
function setPlaying(on) {
  want = on;
  document.body.classList.toggle('listening', on);
  ${'$'}('playIcon').innerHTML = on ? STOP : PLAY;
  ${'$'}('play').setAttribute('aria-label', on ? 'Stop' : 'Play');
  if (on) { connect(); hint('Connecting…', false, true); }
  else { audio.pause(); audio.removeAttribute('src'); audio.load(); hint('Tap the big button to listen'); }
}
${'$'}('play').onclick = async () => {
  const btn = ${'$'}('play');
  if (want) {
    // Stop: stop here, and switch the radio off too unless someone else is listening
    setPlaying(false);
    btn.disabled = true;
    hint('Turning the radio off…', false, true);
    const r = await postJson('/radio/off');
    btn.disabled = false;
    await refresh();
    if (r && r.others) hint('Stopped here. Someone else is still listening, so the radio stays on.');
    else if (r && r.ok) hint('The radio is off. Tap the big button to turn it on.');
    else hint('Stopped here.');
  } else {
    if (status && status.radioWanted === false) {
      btn.disabled = true;
      hint('Turning the radio on…', false, true);
      await postJson('/radio/on');
      btn.disabled = false;
    }
    setPlaying(true);
  }
};
// if the sound freezes for 12 seconds, reconnect
setInterval(() => {
  if (!want) return;
  if (audio.currentTime > lastTime) { lastTime = audio.currentTime; stuckSince = Date.now(); return; }
  if (Date.now() - stuckSince > 12000) {
    if (status && status.radioWanted === false) { refresh(); return; }
    hint('Reconnecting…', false, true); connect();
  }
}, 2000);

async function postJson(path) {
  try { const r = await fetch(path, { method: 'POST' }); return await r.json(); } catch (e) { return null; }
}
async function post(path) { const j = await postJson(path); return !!(j && j.ok); }
async function change(path, label) {
  if (changing) return;
  changing = label;
  render();
  hint('Changing to ' + label + '…', false, true);
  const r = await postJson(path);
  if (!r || !r.ok) {
    changing = null; render();
    hint('Could not change the station. Please try again.', true);
    return;
  }
  if (want) {
    // Load the new station from the exact point it started; keep the old one playing until
    // the new sound begins, so the screen and the sound change together.
    const next = makePlayer();
    next.src = '/stream?t=' + Date.now() + (r.mark ? '&mark=' + r.mark : '');
    next.play().catch(() => {});
    await waitPlaying(next, 20000);
    const old = audio;
    audio = next;
    stopPlayer(old);
    lastTime = 0; stuckSince = Date.now();
  }
  changing = null;
  await refresh();
  hint(want ? 'Playing' : 'Tap the big button to listen');
}
${'$'}('next').onclick = () => change('/next', 'the next station');
${'$'}('prev').onclick = () => change('/prev', 'the previous station');
${'$'}('fix').onclick = async () => {
  hint('Fixing the sound…', false, true);
  if (status && !status.live) await post('/restart');
  if (!want) setPlaying(true); else connect();
};

function render() {
  const s = status;
  if (!s) return;
  const cur = s.stations.find(x => x.f === s.frequency);
  ${'$'}('station').textContent = s.station || (s.frequency ? 'FM ' + s.frequency : '…');
  ${'$'}('freq').textContent = s.frequency ? s.frequency + ' FM' : '';
  ${'$'}('song').textContent = s.song || '';
  document.title = (s.station || 'Radio') + (s.frequency ? ' · ' + s.frequency : '');
  const list = ${'$'}('list');
  if (!s.stations.length) { list.innerHTML = '<div class="empty">Stations will appear here shortly.</div>'; }
  else {
    list.innerHTML = '';
    s.stations.forEach(st => {
      const b = document.createElement('button');
      b.className = 'st' + (st.f === s.frequency ? ' on' : '');
      b.disabled = !!changing;
      b.innerHTML = '<b></b><span></span>';
      b.querySelector('b').textContent = st.name || ('FM ' + st.f);
      b.querySelector('span').textContent = st.f + ' FM';
      b.onclick = () => { if (st.f !== s.frequency) change('/tune?f=' + encodeURIComponent(st.f), st.name || ('FM ' + st.f)); };
      list.appendChild(b);
    });
  }
  ['prev', 'next'].forEach(id => ${'$'}(id).disabled = !!changing || !s.stations.length);
  if ('mediaSession' in navigator) {
    navigator.mediaSession.metadata = new MediaMetadata({ title: s.station || ('FM ' + (s.frequency || '')), artist: s.song || 'Radio', artwork: [{ src: '/icon.svg', sizes: '96x96', type: 'image/svg+xml' }] });
  }
}
async function refresh() {
  try {
    status = await (await fetch('/status', { cache: 'no-store' })).json();
    render();
    if (!changing && !status.ok) hint('The radio phone needs attention.', true);
    else if (!changing && status.antenna === false) {
      antennaWarned = true;
      hint('The radio phone\'s earphones (its antenna) are unplugged. Please plug them back in.', true);
    } else if (antennaWarned && !changing) {
      // earphones are back: the phone restarts the radio; reconnect to pick up the sound
      antennaWarned = false;
      if (want) { hint('Reconnecting…', false, true); setTimeout(connect, 6000); }
      else hint('Tap the big button to listen');
    }
    else if (!changing && want && status.radioWanted === false) {
      // the radio was turned off elsewhere (on the phone): stop here too, like the Stop button
      setPlaying(false);
      hint('The radio was turned off. Tap the big button to turn it on.');
    }
    else if (!changing && !want && status.radioWanted === false) hint('The radio is off. Tap the big button to turn it on.');
  } catch (e) {
    if (!changing) hint('Cannot reach the radio. Check your internet.', true);
  }
}
if ('mediaSession' in navigator) {
  navigator.mediaSession.setActionHandler('play', () => setPlaying(true));
  navigator.mediaSession.setActionHandler('pause', () => setPlaying(false));
  navigator.mediaSession.setActionHandler('stop', () => setPlaying(false));
  navigator.mediaSession.setActionHandler('nexttrack', () => { if (want) ${'$'}('next').onclick(); });
  navigator.mediaSession.setActionHandler('previoustrack', () => { if (want) ${'$'}('prev').onclick(); });
}
refresh();
setInterval(() => { if (!changing) refresh(); }, 5000);
</script>
</body></html>
""".trimIndent()
  }
}
