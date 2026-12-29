// Volume levelling and the moving visuals, made in the browser. Nothing here touches the radio.
//
// The sound goes through Web Audio only while one of the two is on; otherwise the player plays
// straight to the speaker as if this file weren't here. If Web Audio can't run or gives only
// silence, onFail() asks the page for a fresh, plain player: hearing the radio comes first.
//
//   player -> hold 0.2 s -> gain -> straight, or through the limiter -> visuals -> speaker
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

const VISUALS = ['bars', 'needles', 'strips', 'off'];

function createSound({ canvas, box, full, player, onFail }) {
  const BANDS = 20; // LED bars, as many as in the app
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
  let level = Object.keys(LEVELS).includes(saved('levelling')) ? saved('levelling') : 'off';
  // on from the start only on a computer: a phone keeps its plain player until someone asks
  let visual = VISUALS.includes(saved('visual')) ? saved('visual')
    : !/Android/.test(ua) && matchMedia('(hover:hover) and (pointer:fine)').matches ? 'bars' : 'off';

  let ctx = null, nodes = null, timer = 0, blocked = false, playing = false, wanted = false;
  let heardAny = false, silentSince = 0;
  const routed = new WeakSet();
  const active = () => supported && !blocked && (level !== 'off' || visual !== 'off');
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
    const bars = ctx.createAnalyser(); // it mixes left and right by itself
    bars.fftSize = 2048; bars.smoothingTimeConstant = 0;
    out.connect(bars);
    nodes = { input, gain, dry, wet, loud: pair(bass, 32768), vu: pair(out, 2048), bars: { a: bars, data: new Float32Array(1024) } };
    // also with both switched off: the player may still go through here until the next one starts
    ctx.onstatechange = () => { if (wanted && (active() || routedNow()) && ctx.state !== 'running') wake(); };
    applyLevel();
  }

  // Web Audio must be running before a player goes through it, or the listener hears nothing.
  function wake() {
    if (!ctx) build();
    const mine = ctx;
    if (mine.state === 'running') return Promise.resolve(true);
    const ok = mine.resume().then(() => mine.state === 'running', () => false);
    return Promise.race([ok, new Promise(res => setTimeout(() => res(mine.state === 'running'), 1500))])
      .then(up => { if (mine !== ctx) return false; if (!up && wanted && routedNow()) fail(); return up; });
  }
  // the page's player goes through Web Audio, so its sound depends on it
  const routedNow = () => routed.has(player());
  // Back to a plain player, until the listener picks something in the sheet again (retry)
  function fail() {
    const old = ctx;
    blocked = true;
    ctx = nodes = null;
    clearInterval(timer); timer = 0;
    old.onstatechange = null;
    draw();
    onFail();
    old.close().catch(() => {});
  }
  function retry() { if (blocked) { blocked = false; heardAny = false; } }

  function route(a) {
    if (routed.has(a)) return;
    ctx.createMediaElementSource(a).connect(nodes.input);
    routed.add(a);
    silentSince = 0;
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
    // Only until the first sound: after that Web Audio works, and silence is the station's own
    if (!heardAny && playing && routedNow()) {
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

  // ---- the visuals: LED bars, needle meters and tape strips, as in the app's Visuals.kt ----
  // [dB, place on the scale, words]; 0 is 10 dB below the loudest possible
  const NEEDLES = [[-20, 0, '20'], [-10, 0.27, '10'], [-5, 0.5, '5'], [0, 0.76, '0'], [3, 1, '+3']];
  const STRIPS = [[-40, 0, '−40'], [-20, 0.25, '−20'], [-10, 0.48, '−10'], [-5, 0.68, '−5'], [0, 0.84, '0'], [3, 1, '+3 dB']];
  const ZERO_DB = -10, HALF = 42 * Math.PI / 180;
  const zeroOf = scale => scale.find(m => m[0] === 0)[1];
  const LOW = 50, HIGH = 15000, QUIET = -54, LOUD = -12; // what the bars cover, in Hz and dB
  const WINDOW = 12.9; // dB that make a browser's spectrum read like the app's
  const calm = matchMedia('(prefers-reduced-motion: reduce)');
  const css = getComputedStyle(document.documentElement);
  const color = name => css.getPropertyValue('--' + name).trim();
  const zeros = n => new Float32Array(n);
  const m = { bands: zeros(BANDS), bandPeaks: zeros(BANDS), bandHold: zeros(BANDS), needles: zeros(2), strips: zeros(2), stripPeaks: zeros(2), stripHold: zeros(2) };
  let frame = 0, lastFrame = 0, edges = null, previews = [], fullOn = false;

  function at(scale, v) {
    if (v <= scale[0][0]) return 0;
    for (let i = 1; i < scale.length; i++) {
      const [d0, p0] = scale[i - 1], [d1, p1] = scale[i];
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
  // how high each bar stands now, 0 to 1: bars are evenly spaced in pitch
  function spectrum() {
    const { a, data } = nodes.bars, size = a.fftSize;
    if (!edges) {
      const top = Math.min(HIGH, ctx.sampleRate * 0.45);
      const hz = Array.from({ length: BANDS + 1 }, (_, i) => LOW * Math.pow(top / LOW, i / BANDS));
      const bins = hz.map(f => Math.floor(f * size / ctx.sampleRate));
      for (let i = 1; i < bins.length; i++) bins[i] = Math.max(bins[i], bins[i - 1] + 1);
      // music has less energy the higher it goes; lift the treble so all bars move alike
      edges = { bins, tilt: hz.map(f => 3 * Math.log2(f / 1000)) };
    }
    a.getFloatFrequencyData(data);
    return m.bands.map((_, b) => {
      let power = 0;
      for (let k = edges.bins[b]; k < Math.min(edges.bins[b + 1], data.length); k++) power += Math.pow(10, data[k] / 10);
      const v = 10 * Math.log10(power + 1e-12) + WINDOW + edges.tilt[b];
      return Math.min(1, Math.max(0, (v - QUIET) / (LOUD - QUIET)));
    });
  }
  // rises at once, stays for [stay] seconds, then falls
  function hold(peaks, left, i, v, dt, stay, fall) {
    if (v >= peaks[i]) { peaks[i] = v; left[i] = stay; }
    else if ((left[i] -= dt) < 0) peaks[i] = Math.max(v, peaks[i] - dt * fall);
  }

  const moving = () => active() && visual !== 'off' && playing && routedNow() && !calm.matches;
  function step(now) {
    frame = 0;
    if (!moving()) { Object.values(m).forEach(a => a.fill(0)); paintAll(); return; }
    const dt = Math.min(0.1, (now - lastFrame) / 1000);
    lastFrame = now;
    spectrum().forEach((v, i) => {
      const b = m.bands[i];
      m.bands[i] = v > b ? b + (v - b) * Math.min(1, dt * 28) : Math.max(v, b - dt * 1.5);
      hold(m.bandPeaks, m.bandHold, i, m.bands[i], dt, 0.5, 0.32);
    });
    nodes.vu.forEach((side, c) => {
      const v = loudnessOf(side) - ZERO_DB;
      m.needles[c] += (at(NEEDLES, v) - m.needles[c]) * Math.min(1, dt * 7);
      m.strips[c] = Math.max(at(STRIPS, v), m.strips[c] - dt * 1.3);
      hold(m.stripPeaks, m.stripHold, c, m.strips[c], dt, 1.2, 0.5);
    });
    paintAll();
    frame = requestAnimationFrame(step);
  }
  // starts the visual, or draws it at rest; safe to call at any time
  function draw() {
    box.hidden = !(active() && visual !== 'off');
    if ((!box.hidden || previews.length) && !frame) { lastFrame = performance.now(); frame = requestAnimationFrame(step); }
  }
  function paintAll() {
    if (!box.hidden) { if (fullOn) paint(full, visual, 'full'); else paint(canvas, visual, 'board'); }
    previews.forEach(c => paint(c, c.dataset.visual, 'small'));
  }
  // [size]: 'board' under the station; 'small' in the sheet, without letters; 'full' screen, with
  // bigger lamps and letters, and upright when that is taller than wide
  function paint(cv, kind, size) {
    const w = cv.clientWidth, h = cv.clientHeight;
    if (!w) return;
    const ratio = Math.min(window.devicePixelRatio || 1, size === 'full' ? 2 : 4);
    const pw = Math.round(w * ratio), ph = Math.round(h * ratio);
    if (cv.width !== pw || cv.height !== ph) { cv.width = pw; cv.height = ph; }
    // willReadFrequently keeps these canvases off the graphics chip: on Android a phone going to
    // sleep in the middle of a drawing blocked the whole page, and with it the sound, for 20 seconds
    const g = cv.getContext('2d', { willReadFrequently: true });
    g.setTransform(ratio, 0, 0, ratio, 0, 0);
    g.clearRect(0, 0, w, h);
    g.textBaseline = 'middle';
    // stopped: lamps out; connecting or reduced motion: lit but still
    const look = !wanted ? 'off' : moving() ? 'live' : 'waiting';
    if (kind === 'strips' && size === 'full' && h > w) tallStrips(g, w, h, look);
    else PAINT[kind](g, w, h, size, look);
  }
  const FONT = px => '600 ' + px + 'px "Barlow Condensed","Arial Narrow",sans-serif';

  const lampsOf = (look, share, n) => look === 'off' ? 0 : look === 'live' ? Math.max(1, Math.round(share * n)) : 1;

  const PAINT = {
    bars(g, w, h, size, look) {
      const small = size === 'small', big = size === 'full';
      const n = small ? 8 : BANDS, gap = small ? 2 : 4, pitch = small ? 5 : big ? 11 : 6, space = big ? 3 : 2, thick = pitch - space;
      const wide = (w - gap * (n - 1)) / n, rows = Math.floor((h + space) / pitch);
      const on = color('brand'), unlit = color(look === 'off' ? 'rule' : 'brand-soft'), ink = color('ink');
      for (let i = 0; i < n; i++) {
        const b = small ? Math.round(i * (BANDS - 1) / (n - 1)) : i, x = i * (wide + gap);
        const lit = lampsOf(look, m.bands[b], rows);
        for (let r = 0; r < rows; r++) { g.fillStyle = r < lit ? on : unlit; g.fillRect(x, h - r * pitch - thick, wide, thick); }
        const p = Math.min(Math.max(lit, rows - 1), Math.max(lit, Math.round(m.bandPeaks[b] * rows)));
        if (look === 'live' && p < rows) { g.fillStyle = ink; g.beginPath(); g.arc(x + wide / 2, h - p * pitch - thick / 2, small ? 1 : 2, 0, 7); g.fill(); }
      }
    },
    needles(g, w, h, size, look) {
      const gap = 12;
      if (size === 'small') meter(g, 0, look, 0, 0, w, h, size);
      else if (size === 'full' && h > w * 0.85) { // one above the other, in the middle
        const tall = Math.min((h - gap) / 2, w * 0.75), top = (h - tall * 2 - gap) / 2;
        [0, 1].forEach(c => meter(g, c, look, 0, top + c * (tall + gap), w, tall, size));
      } else {
        const wide = (w - gap) / 2, tall = size === 'full' ? Math.min(h, wide * 0.75) : h;
        [0, 1].forEach(c => meter(g, c, look, c * (wide + gap), (h - tall) / 2, wide, tall, size));
      }
    },
    strips(g, w, h, size, look) {
      const small = size === 'small', big = size === 'full';
      const left = small ? 0 : big ? 28 : 20, n = small ? 12 : 32, gap = 2, wide = (w - left - gap * (n - 1)) / n;
      const tall = (h - (small ? 6 : big ? 34 : h < 70 ? 16 : 20)) / 2, off = look === 'off';
      for (let c = 0; c < 2; c++) {
        const y = c ? h - tall : 0, lamp = stripLamps(c, n, look);
        if (!small) { g.textAlign = 'left'; g.font = FONT(big ? 20 : 16); g.fillStyle = color(off ? 'dim' : 'muted'); g.fillText(c ? 'R' : 'L', 0, y + tall / 2); }
        for (let i = 0; i < n; i++) { g.fillStyle = lamp(i); g.fillRect(left + i * (wide + gap), y, wide, tall); }
      }
      if (small) return;
      g.font = FONT(big ? 18 : 12);
      for (const [d, p, text] of STRIPS) {
        g.textAlign = p === 0 ? 'left' : p === 1 ? 'right' : 'center'; // the end words line up with the strip
        g.fillStyle = color(off ? 'dim' : d >= 0 ? 'bad' : 'muted');
        g.fillText(text, left + (w - left) * p, h / 2);
      }
    },
  };
  // one needle meter in the box at [x], [y]: the left speaker's for [c] 0, the right one's for 1
  function meter(g, c, look, x, y, w, h, size) {
    const small = size === 'small', big = size === 'full', off = look === 'off', short = h < 70;
    const grow = big ? Math.min(2.2, Math.max(1, w / 200)) : 1; // lines and letters grow with it
    const half = short && !small ? 36 * Math.PI / 180 : HALF;
    const radius = (w / 2 - (small ? 6 : big ? 30 : 24) * grow) / Math.sin(half), zero = zeroOf(NEEDLES);
    const px = x + w / 2, py = y + (small ? 9 : short ? 20 : h * 0.32) + radius;
    const angle = t => -Math.PI / 2 - half + 2 * half * t;
    const on = (a, r) => [px + Math.cos(a) * r, py + Math.sin(a) * r];
    const arc = (style, from, to, r, width) => { g.strokeStyle = style; g.lineWidth = width * grow; g.beginPath(); g.arc(px, py, r, angle(from), angle(to)); g.stroke(); };
    const line = (style, a, b, width) => { g.strokeStyle = style; g.lineWidth = width * grow; g.beginPath(); g.moveTo(...a); g.lineTo(...b); g.stroke(); };
    g.save();
    g.beginPath(); g.roundRect(x, y, w, h, small ? 3 : 8); g.clip();
    g.fillStyle = color('tile'); g.fillRect(x, y, w, h);
    arc(color(off ? 'dim' : 'muted'), 0, zero, radius, small ? 1.5 : 2);
    if (off) arc(color('dim'), zero, 1, radius, 2);
    else arc(color('bad'), zero, 1, radius + (small ? 0.5 : 1.5) * grow, small ? 2.5 : 5);
    if (!small) {
      g.textAlign = 'center'; g.font = FONT((h > 100 ? 14 : 12) * grow);
      for (const [d, p, text] of NEEDLES) {
        const a = angle(p), style = color(off ? 'dim' : d >= 0 ? 'bad' : 'muted');
        line(style, on(a, radius), on(a, radius + 5 * grow), 1.5);
        g.fillStyle = style; g.fillText(text, ...on(a, radius + (big ? 16 : 12) * grow));
      }
      g.font = FONT(14 * grow); g.fillStyle = color(off ? 'dim' : 'muted'); g.fillText(c ? 'R' : 'L', x + w - 12 * grow, y + h - 12 * grow);
    }
    line(color(off ? 'dim' : 'brand'), [px, py], on(angle(m.needles[c]), radius - (small ? 1 : 3) * grow), small ? 1.5 : 2.5);
    g.restore();
  }
  // the strips standing up beside the scale, for a full screen that is taller than wide
  function tallStrips(g, w, h, look) {
    const n = 32, gap = 3, middle = 56, foot = 32, edge = 9;
    const wide = (w - middle) / 2, high = h - foot, tall = (high - gap * (n - 1)) / n, off = look === 'off';
    g.textAlign = 'center'; g.font = FONT(20);
    for (let c = 0; c < 2; c++) {
      const x = c * (wide + middle), lamp = stripLamps(c, n, look);
      for (let i = 0; i < n; i++) { g.fillStyle = lamp(i); g.fillRect(x, high - i * (tall + gap) - tall, wide, tall); }
      g.fillStyle = color(off ? 'dim' : 'muted'); g.fillText(c ? 'R' : 'L', x + wide / 2, h - 10);
    }
    g.font = FONT(18);
    for (const [d, p, text] of STRIPS) {
      g.fillStyle = color(off ? 'dim' : d >= 0 ? 'bad' : 'muted');
      g.fillText(text.replace(' dB', ''), w / 2, Math.min(high - edge, Math.max(edge, high * (1 - p))));
    }
  }
  // the colour of lamp i on strip [c]
  function stripLamps(c, n, look) {
    const lit = lampsOf(look, m.strips[c], n), peak = look === 'live' ? Math.min(n - 1, Math.round(m.stripPeaks[c] * n)) : -1;
    const loudFrom = Math.round(n * zeroOf(STRIPS)), off = color('rule');
    const [bad, badSoft, on, unlit, ink] = ['bad', 'bad-soft', 'brand', 'brand-soft', 'ink'].map(color);
    return i => {
      const loud = i >= loudFrom;
      return look === 'off' ? off : i < lit ? (loud ? bad : on) : i === peak ? (loud ? bad : ink) : loud ? badSoft : unlit;
    };
  }
  if (supported) {
    const resized = new ResizeObserver(() => paintAll());
    resized.observe(canvas);
    resized.observe(full);
    calm.addEventListener('change', draw);
    if (document.fonts) document.fonts.ready.then(() => { paintAll(); });
    draw();
  }

  return {
    supported,
    get level() { return level; },
    get visual() { return visual; },
    get active() { return active(); },
    /** The listener asked for sound (a tap, so the browser lets Web Audio start). */
    start() { wanted = true; if (active()) wake(); draw(); },
    /** The listener stopped: Web Audio rests, so it uses no battery. */
    stop() { wanted = false; if (ctx) ctx.suspend(); draw(); },
    /** Sends player [a] through levelling and the visuals, if one is on; until that is ready it plays plainly. */
    attach(a, current = () => true) {
      if (!active() || routed.has(a)) return;
      wake().then(up => { if (up && ctx && active() && wanted && current()) { route(a); draw(); } });
    },
    has: a => routed.has(a),
    /** Whether sound is coming out now. */
    playing(on) { playing = on; silentSince = 0; draw(); },
    /** Another station: forget how loud the last one was. */
    reset,
    setLevel(to) { level = to; save('levelling', to); retry(); applyLevel(); draw(); },
    setVisual(to) { visual = to; save('visual', to); retry(); draw(); },
    /** Shows the visual on the full screen instead of under the station. */
    full(on) { fullOn = on; draw(); paintAll(); },
    /** The sheet's small canvases (data-visual), moving while it is open; none when it closes. */
    preview(canvases) { previews = canvases; draw(); },
  };
}
