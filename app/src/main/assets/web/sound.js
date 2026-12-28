// Volume levelling and the VU meters, made in the browser. Nothing here touches the radio.
//
// The sound goes through Web Audio only while one of the two is on; otherwise the player plays
// straight to the speaker as if this file weren't here. If Web Audio can't run or gives only
// silence, onFail() asks the page for a fresh, plain player: hearing the radio comes first.
//
//   player -> hold 0.2 s -> gain -> straight, or through the limiter -> meters -> speaker
//         \-> K-weighting -> loudness (measured before the hold, so a jump is seen before it plays)
//
// Levelling follows the listener app's Leveller.kt. It uses only built-in nodes: an AudioWorklet
// needs https, and on the home Wi-Fi the page is plain http.
const LEVELS = {
  off: { strength: 0, boost: 0, cut: 0, words: 'Plays each station exactly as it is sent.' },
  light: { strength: 0.4, boost: 5, cut: 8, words: 'Softens sudden loud parts. Music keeps most of its ups and downs.' },
  medium: { strength: 0.7, boost: 9, cut: 14, words: 'Brings quiet talk up and loud ads down. Good for everyday listening.' },
  heavy: { strength: 0.95, boost: 14, cut: 20, words: 'Keeps everything at nearly the same loudness. Good at night or in a noisy room. Music can sound flatter.' },
};

function createSound({ canvas, onFail }) {
  const TARGET = -14; // loudness everything is pulled toward, in LUFS
  const HOLD = 0.2; // seconds
  const CHUNK = 0.05; // loudness is followed in steps of this many seconds
  const FAST = 1 - Math.exp(-CHUNK / 0.3), SLOW = 1 - Math.exp(-CHUNK / 1.5); // louder, quieter
  const SILENCE = 1e-5; // below about -50 LUFS it's noise or nothing: don't turn that up
  const PAUSE = 0.03, PAUSE_CHUNKS = 1.5 / CHUNK; // 15 dB down is a pause, unless it lasts 1.5 s
  const LIMIT = -3, RATIO = 20; // the limiter keeps a turned-up voice from distorting
  // browsers turn a compressor's output up by this much on their own; undone after it
  const MAKEUP = -0.6 * (LIMIT - LIMIT / RATIO);
  const SILENT_MS = 6000; // a player that gives only zeros for this long isn't getting through

  // iPhones and iPads (which call themselves Macs) can pause Web Audio when the screen locks
  const ua = navigator.userAgent;
  const apple = /iPhone|iPad|iPod/.test(ua) || (/Macintosh/.test(ua) && navigator.maxTouchPoints > 1);
  const supported = !!window.AudioContext && !apple;

  const saved = key => { try { return localStorage.getItem(key); } catch (e) { return null; } };
  const save = (key, v) => { try { localStorage.setItem(key, v); } catch (e) { /* private window */ } };
  let level = Object.hasOwn(LEVELS, saved('levelling') || '') ? saved('levelling') : 'off';
  // on from the start only on a computer: a phone keeps its plain player until someone asks
  let meters = saved('meters') ? saved('meters') === 'on' : !/Android/.test(ua) && matchMedia('(hover:hover) and (pointer:fine)').matches;

  let ctx = null, nodes = null, timer = 0, blocked = false, playing = false, wanted = false;
  let heardAny = false, silentSince = 0;
  const routed = new WeakSet();
  const active = () => supported && !blocked && (level !== 'off' || meters);
  const db = x => Math.pow(10, x / 20);

  function build() {
    ctx = new AudioContext({ latencyHint: 'playback' });
    const gainNode = v => { const g = ctx.createGain(); g.gain.value = v; return g; };
    const pair = (from, size) => {
      const split = ctx.createChannelSplitter(2);
      from.connect(split);
      return [0, 1].map(c => {
        const a = ctx.createAnalyser();
        a.fftSize = size;
        split.connect(a, c);
        return { a, data: new Float32Array(size) };
      });
    };
    const input = gainNode(1);
    input.channelCount = 2; input.channelCountMode = 'explicit'; // one channel plays on both sides
    // K-weighting (ITU-R BS.1770): less bass, a little more treble, like the ear
    const shelf = ctx.createBiquadFilter(), bass = ctx.createBiquadFilter();
    shelf.type = 'highshelf'; shelf.frequency.value = 1682; shelf.gain.value = 4;
    bass.type = 'highpass'; bass.frequency.value = 38; bass.Q.value = -6;
    input.connect(shelf).connect(bass);
    const hold = ctx.createDelay(1), gain = gainNode(1), dry = gainNode(1), wet = gainNode(0), out = gainNode(1);
    hold.delayTime.value = HOLD;
    const limiter = ctx.createDynamicsCompressor();
    limiter.threshold.value = LIMIT; limiter.knee.value = 0; limiter.ratio.value = RATIO;
    limiter.attack.value = 0.002; limiter.release.value = 0.2;
    input.connect(hold).connect(gain);
    gain.connect(dry).connect(out);
    gain.connect(limiter).connect(wet).connect(out);
    out.connect(ctx.destination);
    nodes = { input, gain, dry, wet, loud: pair(bass, 32768), vu: pair(out, 2048) };
    ctx.onstatechange = () => { if (wanted && active() && ctx.state !== 'running') wake(); };
    applyLevel();
  }

  // Web Audio must be running before a player goes through it, or the listener hears nothing.
  function wake() {
    if (!ctx) build();
    if (ctx.state === 'running') return Promise.resolve(true);
    const ok = ctx.resume().then(() => ctx.state === 'running', () => false);
    return Promise.race([ok, new Promise(res => setTimeout(() => res(ctx.state === 'running'), 1500))])
      .then(up => { if (!up && wanted && hasPlayer) fail(); return up; });
  }
  let hasPlayer = false; // a player goes through Web Audio, so its sound depends on it
  function fail() {
    blocked = true;
    hasPlayer = false;
    clearInterval(timer); timer = 0;
    draw();
    onFail();
  }

  function route(a) {
    if (routed.has(a)) return;
    ctx.createMediaElementSource(a).connect(nodes.input);
    routed.add(a);
    hasPlayer = true;
    heardAny = false; silentSince = 0;
    if (!timer) { last = ctx.currentTime; timer = setInterval(follow, CHUNK * 1000); }
  }

  // ---- loudness ----
  let last = 0, fast = 0, slow = 0, heard = 0, quietFor = 0, gainDb = 0;
  function reset() { fast = slow = heard = quietFor = 0; }

  function measure(energy) {
    if (energy < SILENCE) return;
    if (heard && energy < slow * PAUSE) { if (++quietFor < PAUSE_CHUNKS) return; } else quietFor = 0;
    heard++;
    fast += (energy - fast) * Math.max(FAST, 1 / heard);
    slow += (energy - slow) * Math.max(SLOW, 1 / heard);
  }

  function follow() {
    if (!ctx || ctx.state !== 'running') return;
    const now = ctx.currentTime, dt = now - last;
    if (dt < CHUNK / 2) return;
    last = now;
    const [l, r] = nodes.loud;
    l.a.getFloatTimeDomainData(l.data); r.a.getFloatTimeDomainData(r.data);
    const size = l.data.length, chunk = Math.round(CHUNK * ctx.sampleRate);
    const chunks = Math.max(1, Math.min(Math.floor(size / chunk), Math.round(dt / CHUNK)));
    for (let i = size - chunks * chunk; i < size; i += chunk) {
      let sum = 0;
      for (let k = i; k < i + chunk; k++) sum += l.data[k] * l.data[k] + r.data[k] * r.data[k];
      if (sum > 0) heardAny = true;
      measure(sum / chunk);
    }
    if (!heardAny && playing) {
      silentSince = silentSince || Date.now();
      if (Date.now() - silentSince > SILENT_MS) { fail(); return; }
    }
    const m = LEVELS[level];
    let want = 0;
    if (level !== 'off') {
      const loudness = -0.691 + 10 * Math.log10(Math.max(fast, slow, 1e-9));
      want = heard ? Math.min(m.boost, Math.max(-m.cut, (TARGET - loudness) * m.strength)) : gainDb;
    }
    // a new station or player: go straight there while its first sound is still held
    if (heard && heard <= HOLD / CHUNK + 1) gainDb = want;
    else if (want < gainDb) gainDb += Math.max((want - gainDb) * (1 - Math.exp(-dt / 0.1)), -100 * dt);
    else gainDb = Math.min(want, gainDb + 3 * dt); // up slowly, so pauses don't pump up the hiss
    nodes.gain.gain.setTargetAtTime(db(gainDb), now, 0.02);
  }

  function applyLevel() {
    if (!ctx) return;
    const on = level !== 'off', t = ctx.currentTime;
    nodes.dry.gain.setTargetAtTime(on ? 0 : 1, t, 0.02);
    nodes.wet.gain.setTargetAtTime(on ? db(-MAKEUP) : 0, t, 0.02);
  }

  // ---- the meters: two needles on a -20 to +3 scale, 0 being 10 dB below the loudest possible ----
  const SCALE = [[-20, 0, '20'], [-10, 0.27, '10'], [-5, 0.5, '5'], [0, 0.76, '0'], [3, 1, '+3']];
  const ZERO_DB = -10, ZERO_AT = 0.76, HALF = 42 * Math.PI / 180;
  const calm = matchMedia('(prefers-reduced-motion: reduce)');
  const css = getComputedStyle(document.documentElement);
  const color = name => css.getPropertyValue('--' + name).trim();
  const needles = [0, 0];
  let frame = 0, lastFrame = 0;

  function at(v) {
    if (v <= SCALE[0][0]) return 0;
    for (let i = 1; i < SCALE.length; i++) {
      const [d0, p0] = SCALE[i - 1], [d1, p1] = SCALE[i];
      if (v <= d1) return p0 + (p1 - p0) * (v - d0) / (d1 - d0);
    }
    return 1;
  }
  function loudnessOf({ a, data }) {
    a.getFloatTimeDomainData(data);
    const n = Math.min(data.length, Math.round(ctx.sampleRate / 30));
    let sum = 0;
    for (let i = data.length - n; i < data.length; i++) sum += data[i] * data[i];
    return 10 * Math.log10(sum / n + 1e-9);
  }
  const moving = () => active() && meters && playing && hasPlayer && !calm.matches;
  function step(now) {
    frame = 0;
    if (!moving()) { needles.fill(0); paint(); return; }
    const dt = Math.min(0.1, (now - lastFrame) / 1000);
    lastFrame = now;
    needles.forEach((v, c) => { needles[c] += (at(loudnessOf(nodes.vu[c]) - ZERO_DB) - v) * Math.min(1, dt * 7); });
    paint();
    frame = requestAnimationFrame(step);
  }
  // starts the needles, or draws them at rest; safe to call at any time
  function draw() {
    canvas.hidden = !(active() && meters);
    if (!canvas.hidden && !frame) { lastFrame = performance.now(); frame = requestAnimationFrame(step); }
  }
  function paint() {
    const w = canvas.clientWidth, h = canvas.clientHeight;
    if (!w) return;
    const ratio = window.devicePixelRatio || 1;
    const pw = Math.round(w * ratio), ph = Math.round(h * ratio);
    if (canvas.width !== pw || canvas.height !== ph) { canvas.width = pw; canvas.height = ph; }
    // willReadFrequently keeps this canvas off the graphics chip: on Android a phone going to sleep
    // in the middle of a drawing blocked the whole page, and with it the sound, for 20 seconds
    const g = canvas.getContext('2d', { willReadFrequently: true });
    g.setTransform(ratio, 0, 0, ratio, 0, 0);
    g.clearRect(0, 0, w, h);
    const gap = 12, wide = (w - gap) / 2, radius = (wide / 2 - 24) / Math.sin(HALF), top = h * 0.32;
    const angle = t => -Math.PI / 2 - HALF + 2 * HALF * t;
    g.textAlign = 'center'; g.textBaseline = 'middle'; g.font = '600 14px "Barlow Condensed","Arial Narrow",sans-serif';
    for (let c = 0; c < 2; c++) {
      const left = c * (wide + gap), px = left + wide / 2, py = top + radius;
      const on = (a, r) => [px + Math.cos(a) * r, py + Math.sin(a) * r];
      const arc = (style, from, to, r, width) => { g.strokeStyle = style; g.lineWidth = width; g.beginPath(); g.arc(px, py, r, angle(from), angle(to)); g.stroke(); };
      const line = (style, a, b, width) => { g.strokeStyle = style; g.lineWidth = width; g.beginPath(); g.moveTo(...a); g.lineTo(...b); g.stroke(); };
      g.save();
      g.beginPath(); g.roundRect(left, 0, wide, h, 8); g.clip();
      g.fillStyle = color('tile'); g.fillRect(left, 0, wide, h);
      arc(color('muted'), 0, ZERO_AT, radius, 2);
      arc(color('bad'), ZERO_AT, 1, radius + 1.5, 5);
      for (const [d, p, text] of SCALE) {
        const a = angle(p), style = color(d >= 0 ? 'bad' : 'muted');
        line(style, on(a, radius), on(a, radius + 5), 1.5);
        g.fillStyle = style; g.fillText(text, ...on(a, radius + 13));
      }
      g.fillStyle = color('muted'); g.fillText(c ? 'R' : 'L', left + wide - 12, h - 12);
      line(color('brand'), [px, py], on(angle(needles[c]), radius - 3), 2.5);
      g.restore();
    }
  }
  if (supported) {
    new ResizeObserver(() => paint()).observe(canvas);
    calm.addEventListener('change', draw);
    if (document.fonts) document.fonts.ready.then(() => { if (!canvas.hidden) paint(); });
    draw();
  }

  return {
    supported,
    get level() { return level; },
    get meters() { return meters; },
    get active() { return active(); },
    /** The listener asked for sound (a tap, so the browser lets Web Audio start). */
    start() { wanted = true; if (active()) wake(); },
    /** The listener stopped: Web Audio rests, so it uses no battery. */
    stop() { wanted = false; if (ctx) ctx.suspend(); },
    /** Sends player [a] through levelling and meters, if one is on; until that is ready it plays plainly. */
    attach(a, current = () => true) {
      if (!active() || routed.has(a)) return;
      wake().then(up => { if (up && active() && wanted && current()) { route(a); draw(); } });
    },
    has: a => routed.has(a),
    /** Whether sound is coming out now. */
    playing(on) { playing = on; silentSince = 0; draw(); },
    /** Another station: forget how loud the last one was. */
    reset,
    setLevel(to) { level = to; save('levelling', to); applyLevel(); draw(); },
    setMeters(on) { meters = on; save('meters', on ? 'on' : 'off'); draw(); },
  };
}
