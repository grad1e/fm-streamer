const $ = id => document.getElementById(id);
const PLAY = '<path fill="currentColor" d="M8 5v14l11-7z"/>';
const STOP = '<path fill="currentColor" d="M6 6h12v12H6z"/>';
// Two players are used during a station change: the old one keeps playing until the new one
// actually makes sound, then they swap. Event handlers only act for the current player.
function makePlayer() {
  const a = new Audio();
  a.preload = 'none';
  a.addEventListener('playing', () => { if (a === audio) { soundOn(true); setMeta(); sound.attach(a, () => a === audio); } if (a === audio && want && !changing && !antennaWarned) hint('Playing'); });
  ['waiting', 'stalled', 'pause', 'emptied', 'error'].forEach(ev => a.addEventListener(ev, () => { if (a === audio) soundOn(false); }));
  a.addEventListener('error', () => { if (a === audio && want && !changing) { hint('Reconnecting…', false, true); setTimeout(connect, 3000); } });
  a.addEventListener('ended', () => { if (a === audio && want && !changing) setTimeout(connect, 1000); });
  return a;
}
function stopPlayer(a) { a.pause(); a.removeAttribute('src'); a.load(); }
// resolves true once the player makes sound, false if it fails or [ms] passes first
function waitPlaying(a, ms) {
  return new Promise(res => {
    const done = v => { clearTimeout(t); a.removeEventListener('playing', ok); a.removeEventListener('error', bad); res(v); };
    const ok = () => done(true), bad = () => done(false);
    const t = setTimeout(bad, ms);
    a.addEventListener('playing', ok);
    a.addEventListener('error', bad);
  });
}
// Volume levelling and the VU meters. If the browser can't do them, a plain player takes over.
const sound = createSound({
  canvas: $('meters'),
  onFail() { if (want) { stopPlayer(audio); audio = makePlayer(); connect(); } },
});
let audio = makePlayer();
let want = false, status = null, changing = null, lastTime = 0, stuckSince = 0, antennaWarned = false;
// the frequency a station change is heading to (its card shows "Tuning…"), when known
let pendingF = null;
// "· playing" on the station's card only while sound is actually coming out
function soundOn(on) { document.body.classList.toggle('playing', on); sound.playing(on); }

function hint(text, bad, spin) {
  const h = $('hint');
  h.className = 'hint' + (bad ? ' bad' : '');
  h.innerHTML = (spin ? '<span class="spin"></span>' : '') + text;
}
// The frequency on split-flap tiles. Tiles whose character changed flip once (not while the dial
// is being dragged, where they just follow the finger).
const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
function setFlaps(text, animate) {
  const box = $('flaps');
  text = text || '--.-';
  if (box.dataset.text === text) return;
  box.dataset.text = text;
  box.setAttribute('aria-label', text === '--.-' ? 'No station yet' : 'FM ' + text);
  const chars = [...text];
  const fresh = !box.children.length; // the first frequency after the page opens: no flip
  if (box.children.length !== chars.length) {
    // 91.9 to 102.3: new tiles, each starting on the old character at its place (or blank), so
    // they still flip
    const old = [...box.children].map(t => t.textContent);
    box.innerHTML = '';
    chars.forEach((_, i) => {
      const t = document.createElement('span');
      t.textContent = old[i] || ' ';
      box.appendChild(t);
    });
  }
  chars.forEach((ch, i) => {
    const tile = box.children[i];
    tile.className = 'flap' + (ch === '.' ? ' dot' : '');
    if (tile.textContent === ch) return;
    tile.classList.remove('flip');
    if (!animate || ch === '.' || reduceMotion.matches || fresh) { tile.textContent = ch; return; }
    // flip: the old character folds away, the new one lands half way through
    setTimeout(() => {
      if (box.dataset.text !== text) return; // moved on meanwhile
      tile.classList.remove('flip');
      void tile.offsetWidth;
      tile.classList.add('flip');
      setTimeout(() => { if (box.dataset.text === text) tile.textContent = ch; }, 120);
    }, i * 70);
  });
}

function connect() {
  audio.src = '/stream?t=' + Date.now();
  audio.play().catch(() => {});
  lastTime = 0; stuckSince = Date.now();
}
function setPlaying(on) {
  want = on;
  document.body.classList.toggle('listening', on);
  $('playIcon').innerHTML = on ? STOP : PLAY;
  $('play').setAttribute('aria-label', on ? 'Stop' : 'Play');
  if (on) {
    // levelling and meters were turned off since: back to a player that doesn't go through them
    if (sound.has(audio) && !sound.active) audio = makePlayer();
    sound.start();
    sound.reset();
    connect();
    hint('Connecting…', false, true);
  }
  else { sound.stop(); audio.pause(); audio.removeAttribute('src'); audio.load(); soundOn(false); hint('Tap the big button to listen'); }
}
$('play').onclick = async () => {
  const btn = $('play');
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
async function change(path, label, f) {
  if (changing) return;
  changing = label;
  pendingF = f || null;
  render();
  hint('Changing to ' + label + '…', false, true);
  const r = await postJson(path);
  if (!r || !r.ok) {
    changing = null; pendingF = null; render();
    hint('Could not change the station. Please try again.', true);
    return;
  }
  let started = false;
  if (want) {
    // Load the new station from the exact point it started; keep the old one playing until
    // the new sound begins, so the screen and the sound change together.
    const next = makePlayer();
    next.src = '/stream?t=' + Date.now() + (r.mark ? '&mark=' + r.mark : '');
    next.play().catch(() => {});
    if (sound.has(audio)) sound.attach(next); // so it starts levelled
    started = await waitPlaying(next, 20000);
    if (started) {
      const old = audio;
      audio = next;
      stopPlayer(old);
      sound.reset();
      soundOn(true);
      lastTime = 0; stuckSince = Date.now();
    } else {
      stopPlayer(next);
    }
  }
  changing = null; pendingF = null;
  await refresh();
  if (!want) hint('Tap the big button to listen');
  else if (started) hint('Playing');
  else {
    // the radio did tune, but the new sound didn't arrive: say so, and connect again
    hint('The new station isn\'t coming through yet. Trying again…', false, true);
    connect();
  }
}
$('next').onclick = () => change('/next', 'the next station');
$('prev').onclick = () => change('/prev', 'the previous station');
// the tuning dial: shows the frequency it's on while it moves, tunes once it settles
const tenths = f => f ? Math.round(parseFloat(f) * 10) : null;
const mhz = t => (t / 10).toFixed(1);
const savedName = f => { const st = status && status.stations.find(x => x.f === f); return st && st.name; };
const isSaved = f => !!(status && status.stations.some(x => x.f === f));
// the words under the flaps: the station's name, "FM 107.5" for a saved one without a name
const stationText = (f, name) => name || (isSaved(f) ? 'FM ' + f : 'Between stations');
// a dragged dial that stops this close (in tenths) to a saved station lands on it
const SNAP_TENTHS = 3;
function nearestSaved(t) {
  let best = null;
  for (const st of status.stations) {
    const d = Math.abs(tenths(st.f) - t);
    if (d <= SNAP_TENTHS && (best === null || d < best.d)) best = { t: tenths(st.f), d };
  }
  return best && best.t;
}
// the last saved station that was on, for the "Back to …" button after the dial lands between stations
let lastSavedF = null;
// where the dial was let go, shown until the radio has actually tuned there (or failed to)
let dialTarget = null;
// what the screen shows while the dial is on [t] (before the radio has tuned there)
function showDialAt(t) {
  const f = mhz(t);
  setFlaps(f, false);
  const onAir = status && f === status.frequency;
  $('station').textContent = stationText(f, onAir ? status.station : savedName(f));
  $('song').textContent = onAir ? (status.song || '') : '';
  $('offstation').hidden = true;
}
const dial = createDial($('dial'), {
  onMove: showDialAt,
  async onSettle(t, how) {
    // a finger can't stop exactly on 93.5: a drag that ends near a saved station goes to it
    const snap = how === 'drag' && status && nearestSaved(t);
    if (snap && snap !== t) { t = snap; dial.show(t); showDialAt(t); }
    const f = mhz(t);
    if (!status || f === status.frequency) { render(); return; }
    dialTarget = f;
    await change('/tune?f=' + f, savedName(f) || 'FM ' + f, f);
    dialTarget = null;
    render();
  },
});
$('back').onclick = () => {
  if (lastSavedF) change('/tune?f=' + encodeURIComponent(lastSavedF), savedName(lastSavedF) || 'FM ' + lastSavedF, lastSavedF);
};
$('fix').onclick = async () => {
  hint('Fixing the sound…', false, true);
  if (status && !status.live) await post('/restart');
  if (!want) setPlaying(true); else connect();
};

// the "Sound and meters" sheet: a choice works at once and is kept on this device
if (sound.supported) {
  const sheet = $('soundSheet');
  $('sound').hidden = false;
  const show = () => {
    sheet.querySelectorAll('[name=levelling]').forEach(r => { r.checked = r.value === sound.level; });
    $('levelWords').textContent = LEVELS[sound.level].words;
    $('metersOn').checked = sound.meters;
  };
  const changed = () => { show(); if (want) { sound.start(); sound.attach(audio, (a => () => a === audio)(audio)); } };
  sheet.querySelectorAll('[name=levelling]').forEach(r => { r.onchange = () => { sound.setLevel(r.value); changed(); }; });
  $('metersOn').onchange = e => { sound.setMeters(e.target.checked); changed(); };
  $('sound').onclick = () => { show(); sheet.showModal(); };
  $('soundClose').onclick = () => sheet.close();
  sheet.onclick = e => { if (e.target === sheet) sheet.close(); }; // a tap beside the sheet
}

// how the radio phone reaches the internet, and its battery, so someone notices before it runs flat
const WIFI = '<svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M12 20.5 1 8.6a15.6 15.6 0 0 1 22 0z"/></svg>';
const MOBILE = '<svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M3 20h3v-5H3zm5 0h3v-9H8zm5 0h3V7h-3zm5 0h3V3h-3z"/></svg>';
function renderPhone(s) {
  $('phone').hidden = !s.battery && !s.network;
  const net = $('net');
  net.hidden = !s.network;
  if (s.network) {
    const mobile = s.network === 'mobile';
    net.innerHTML = (mobile ? MOBILE : WIFI) + (mobile ? 'Mobile data' : 'Wi-Fi');
    net.title = 'The radio phone is on ' + (mobile ? 'mobile data' : 'Wi-Fi');
    net.setAttribute('aria-label', net.title);
  }
  renderBattery(s.battery);
}
function renderBattery(b) {
  const el = $('battery');
  el.hidden = !b;
  if (!b) return;
  const low = b.percent <= 20 && !b.charging;
  el.className = 'battery' + (low ? ' low' : b.charging ? ' charging' : '');
  const w = Math.max(1, Math.round(b.percent / 100 * 18));
  el.innerHTML = '<svg viewBox="0 0 26 14" aria-hidden="true">' +
    '<rect x="1" y="1" width="21" height="12" rx="2.5" fill="none" stroke="currentColor" stroke-width="1.5"/>' +
    '<rect x="23" y="4.5" width="2" height="5" rx="1" fill="currentColor"/>' +
    '<rect x="2.5" y="2.5" width="' + w + '" height="9" rx="1.2" fill="currentColor"/>' +
    (b.charging ? '<path d="M12.5 2 8 7.6h3.2L10 12l4.6-5.6h-3.2z" fill="var(--board)" stroke="var(--board)" stroke-width=".6"/>' : '') +
    '</svg>' + b.percent + '%';
  el.title = 'Radio phone battery: ' + b.percent + '%' + (b.charging ? ', charging' : low ? ', please charge it' : '');
  el.setAttribute('aria-label', el.title);
}

function render() {
  const s = status;
  if (!s) return;
  renderPhone(s);
  if (!dial.active) {
    const pending = dialTarget && dialTarget !== s.frequency;
    const f = pending ? dialTarget : s.frequency;
    $('station').textContent = f ? stationText(f, pending ? savedName(f) : s.station) : '\u00a0';
    setFlaps(f, true);
    $('song').textContent = pending ? '' : (s.song || '');
    dial.show(tenths(f));
  }
  // between saved stations (usually just hiss): offer the way back to the last real one
  if (s.frequency && isSaved(s.frequency)) lastSavedF = s.frequency;
  else if (!lastSavedF && s.stations.length) lastSavedF = s.stations[0].f;
  const off = !changing && !dial.active && s.frequency && !isSaved(s.frequency) && lastSavedF;
  $('offstation').hidden = !off;
  if (off) $('back').textContent = 'Back to ' + (savedName(lastSavedF) || 'FM ' + lastSavedF);
  dial.setMarks(s.stations.map(x => tenths(x.f)));
  dial.setBusy(!!changing);
  document.title = (s.station || 'Radio') + (s.frequency ? ' · ' + s.frequency : '');
  const list = $('list');
  if (!s.stations.length) { list.innerHTML = '<div class="empty">Stations will appear here shortly.</div>'; }
  else {
    list.innerHTML = '';
    s.stations.forEach(st => {
      const b = document.createElement('button');
      // while a change runs, the card it's heading to says so (the old one lets go of "playing")
      const pending = changing && st.f === pendingF;
      const on = !changing && st.f === s.frequency;
      b.className = 'st' + (on ? ' on' : '') + (pending ? ' pending' : '');
      if (on) b.setAttribute('aria-current', 'true');
      b.disabled = !!changing;
      b.innerHTML = '<span class="lamp"></span><b></b><span class="f"></span>';
      const name = b.querySelector('b');
      name.textContent = st.name || ('FM ' + st.f);
      b.querySelector('.f').textContent = st.f;
      const sub = document.createElement('small');
      if (pending) { sub.innerHTML = '<span class="spin"></span>Tuning…'; name.appendChild(sub); }
      else if (on) { sub.className = 'playing'; sub.textContent = 'Playing'; name.appendChild(sub); }
      b.onclick = () => { if (st.f !== s.frequency) change('/tune?f=' + encodeURIComponent(st.f), st.name || ('FM ' + st.f), st.f); };
      list.appendChild(b);
    });
  }
  ['prev', 'next'].forEach(id => $(id).disabled = !!changing || !s.stations.length);
  setMeta(true);
}
// The lock screen's title, song and picture. Sent when they change, and again whenever sound
// starts: Safari can ignore what was sent before playback began or before a player reloaded.
let lastMeta = null;
function setMeta(onlyIfChanged) {
  const s = status;
  if (!s || !('mediaSession' in navigator)) return;
  const meta = [s.station, s.frequency, s.song].join('|');
  if (onlyIfChanged && meta === lastMeta) return;
  lastMeta = meta;
  navigator.mediaSession.metadata = new MediaMetadata({ title: s.frequency ? stationText(s.frequency, s.station) : 'Radio', artist: s.song || 'Radio', artwork: artFor(s) });
}
// the lock-screen picture: the frequency on flaps with the station name, drawn by the radio phone
function artFor(s) {
  const q = s.frequency ? 'f=' + encodeURIComponent(s.frequency) + '&n=' + encodeURIComponent(s.station || '') : '';
  return [256, 512].map(n => ({ src: '/art.png?' + q + '&size=' + n, sizes: n + 'x' + n, type: 'image/png' }));
}
async function refresh() {
  try {
    const r = await fetch('/status', { cache: 'no-store' });
    // signed out (removed, or a new password): load the page again, which then asks to sign in
    if (r.status === 401) { location.reload(); return; }
    status = await r.json();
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
  navigator.mediaSession.setActionHandler('nexttrack', () => { if (want) $('next').onclick(); });
  navigator.mediaSession.setActionHandler('previoustrack', () => { if (want) $('prev').onclick(); });
}
refresh();
setInterval(() => { if (!changing) refresh(); }, 5000);
