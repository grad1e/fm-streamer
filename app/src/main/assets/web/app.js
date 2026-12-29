const $ = id => document.getElementById(id);
const PLAY = '<path fill="currentColor" d="M5.3 2.9v18.2L20.6 12z"/>';
const STOP = '<rect x="4.6" y="4.6" width="14.8" height="14.8" rx="1.8" fill="currentColor"/>';
// Two players are used during a station change: the old one keeps playing until the new one
// actually makes sound, then they swap. Event handlers only act for the current player.
function makePlayer() {
  const a = new Audio();
  a.preload = 'none';
  a.addEventListener('playing', () => { if (a === audio) { soundOn(true); setMeta(); attachSound(); } if (a === audio && want && !changing) hint('Playing'); });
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
// Volume levelling and the visuals. If the browser can't do them, a plain player takes over.
const sound = createSound({
  canvas: $('visual'), box: $('visualBtn'), full: $('fullVisual'), player: () => audio,
  onFail() { closeFull(); if (want) { stopPlayer(audio); audio = makePlayer(); connect(); } },
});
let audio = makePlayer();
// sends the player in use through levelling and the visual, if one is on
function attachSound() { const a = audio; sound.attach(a, () => a === audio); }
let want = false, status = null, changing = null, lastTime = 0, stuckSince = 0, antennaWarned = false;
// the frequency a station change is heading to (its card shows "Tuning…"), when known
let pendingF = null;
// "· playing" on the station's card only while sound is actually coming out
function soundOn(on) { document.body.classList.toggle('playing', on); sound.playing(on); }

function hint(text, bad, spin) {
  const h = $('hint');
  h.className = 'hint' + (bad ? ' bad' : '');
  h.textContent = text;
  $('play').classList.toggle('waiting', !!spin); // the ring around the button
}
// What's wrong with the radio or the connection: a red strip under the top bar until it's fixed.
function problem(text) {
  ['problem', 'fullProblem'].forEach(id => {
    const el = $(id);
    if (el.textContent !== text) el.textContent = text;
    el.hidden = !text;
  });
}
// The frequency on split-flap tiles. Tiles whose character changed flip once (not while the dial
// is being dragged, where they just follow the finger).
const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
function setFlaps(text, animate) {
  const box = $('flaps');
  text = text || '  . ';
  if (box.dataset.text === text) return;
  box.dataset.text = text;
  box.setAttribute('aria-label', text === '  . ' ? 'No station yet' : 'FM ' + text);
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
let plays = 0; // how many times Play was tapped
function setPlaying(on) {
  want = on;
  if (on) plays++;
  document.body.classList.toggle('listening', on);
  $('playIcon').innerHTML = on ? STOP : PLAY;
  $('play').setAttribute('aria-label', on ? 'Stop' : 'Play');
  if (on) {
    // levelling and the visual were turned off since: back to a player that doesn't go through them
    if (sound.has(audio) && !sound.active) audio = makePlayer();
    sound.start();
    sound.reset();
    connect();
    hint('Connecting…', false, true);
  }
  else { sound.stop(); audio.pause(); audio.removeAttribute('src'); audio.load(); soundOn(false); hint('Tap the big button to listen'); }
  render(); // the line under the station depends on it ("The radio is off")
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
      attachSound(); // levelling or the visual may have been turned on during the change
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
// the station under the flaps, small in the top bar, and on the full screen. A saved station
// without a name shows only its frequency.
function showStation(f, name, song) {
  const words = !f || (!name && isSaved(f)) ? '' : stationText(f, name);
  $('station').textContent = words || '\u00a0';
  $('miniF').textContent = $('fullF').textContent = f || '';
  $('miniName').textContent = $('fullName').textContent = words;
  $('song').textContent = $('fullSong').textContent = song;
}
// the song, or why there is none
const songLine = s => !want && s.radioWanted === false ? 'The radio is off' : s.song || '';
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
  showStation(f, onAir ? status.station : savedName(f), onAir ? songLine(status) : '');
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
const fix = async () => {
  openMenu(false);
  hint('Fixing the sound…', false, true);
  if (status && !status.live) await post('/restart');
  if (!want) setPlaying(true); else connect();
};
document.querySelectorAll('[data-fix]').forEach(b => { b.onclick = fix; });

// the menu behind the three dots
function openMenu(open) {
  $('menu').hidden = !open;
  $('more').setAttribute('aria-expanded', open);
}
$('more').onclick = () => openMenu($('menu').hidden);
document.addEventListener('pointerdown', e => { if (!e.target.closest('#menu, #more')) openMenu(false); });
document.addEventListener('keydown', e => {
  if (e.key !== 'Escape') return;
  if (!$('menu').hidden) { openMenu(false); $('more').focus(); }
  else if (!$('full').hidden) closeFull();
});

// once the big frequency has scrolled away on a phone, the top bar shows it small
$('mid').addEventListener('scroll', () => document.body.classList.toggle('collapsed', $('mid').scrollTop > 120), { passive: true });

// On a low wide screen the visual doesn't fit under the station: it goes above the list, as in the app.
const lowWide = matchMedia('(min-width:600px) and (orientation:landscape) and (max-height:579px)');
const placeVisual = () => { if (lowWide.matches) $('stations').prepend($('visualBtn')); else $('song').before($('visualBtn')); };
lowWide.addEventListener('change', placeVisual);
placeVisual();

// The visual on the full screen. Where the browser can, it hides its own bars too; leaving that
// (Back on Android, Escape on a computer) closes this.
let awake = null;
async function stayAwake() {
  // needs https, so not on the home Wi-Fi address; there the screen goes dark as usual
  try { if (navigator.wakeLock && !$('full').hidden) awake = await navigator.wakeLock.request('screen'); } catch (e) { /* low battery */ }
  if ($('full').hidden && awake) { awake.release(); awake = null; }
}
function openFull() {
  const el = $('full');
  el.hidden = false;
  $('board').inert = true;
  sound.full(true);
  $('fullClose').focus({ focusVisible: false });
  if (el.requestFullscreen) el.requestFullscreen().catch(() => {});
  stayAwake();
}
function closeFull() {
  if ($('full').hidden) return;
  $('full').hidden = true;
  $('board').inert = false;
  sound.full(false);
  if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  if (awake) { awake.release(); awake = null; }
  $('visualBtn').focus({ focusVisible: false });
}
$('visualBtn').onclick = openFull;
$('fullClose').onclick = closeFull;
document.addEventListener('fullscreenchange', () => {
  if (!document.fullscreenElement) closeFull();
  else if ($('full').hidden) document.exitFullscreen().catch(() => {}); // closed before the browser got there
});
document.addEventListener('visibilitychange', () => { if (!document.hidden) stayAwake(); });

// the "Sound and visuals" sheet: a choice works at once and is kept on this device
if (sound.supported) {
  const sheet = $('soundSheet');
  $('sound').hidden = false;
  const show = () => {
    sheet.querySelectorAll('[name=levelling]').forEach(r => { r.checked = r.value === sound.level; });
    $('levelWords').textContent = LEVELS[sound.level].words;
    sheet.querySelectorAll('[name=visual]').forEach(r => { r.checked = r.value === sound.visual; });
  };
  const changed = () => { show(); if (want) { sound.start(); attachSound(); } };
  sheet.querySelectorAll('[name=levelling]').forEach(r => { r.onchange = () => { sound.setLevel(r.value); changed(); }; });
  sheet.querySelectorAll('[name=visual]').forEach(r => { r.onchange = () => { sound.setVisual(r.value); changed(); }; });
  $('sound').onclick = () => { openMenu(false); show(); sheet.showModal(); sound.preview([...sheet.querySelectorAll('canvas')]); };
  sheet.onclose = () => sound.preview([]);
  $('soundClose').onclick = () => sheet.close();
  sheet.onclick = e => { if (e.target === sheet) sheet.close(); }; // a tap beside the sheet
}

// how the radio phone reaches the internet, and its battery, so someone notices before it runs flat
const WIFI = '<svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M12 17.4a2.2 2.2 0 1 1 0 4.4 2.2 2.2 0 0 1 0-4.4z"/><path fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" d="M6 13.6a8.6 8.6 0 0 1 12 0M1.8 9.2a14.8 14.8 0 0 1 20.4 0"/></svg>';
const MOBILE = '<svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M3 20h3v-5H3zm5 0h3v-9H8zm5 0h3V7h-3zm5 0h3V3h-3z"/></svg>';
function renderPhone(s) {
  $('phone').hidden = !s.battery && !s.network;
  const net = $('net');
  net.hidden = !s.network;
  if (s.network) {
    const mobile = s.network === 'mobile';
    net.innerHTML = mobile ? MOBILE : WIFI;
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
    showStation(f, pending ? savedName(f) : s.station, pending ? '' : songLine(s));
    setFlaps(f, true);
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
      b.innerHTML = '<b></b><span class="name"></span>';
      b.querySelector('.name').textContent = st.name || '';
      b.querySelector('b').textContent = st.f;
      const lamp = (cls, text) => { const l = document.createElement('small'); l.className = cls; l.textContent = text; b.appendChild(l); };
      if (pending) lamp('tuning', 'Tuning…');
      else if (on) { lamp('playing', 'Playing'); if (s.radioOn) lamp('air', 'On air'); }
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
  const asked = plays;
  try {
    const r = await fetch('/status', { cache: 'no-store' });
    // signed out (removed, or a new password): load the page again, which then asks to sign in
    if (r.status === 401) { location.reload(); return; }
    const fresh = await r.json();
    // asked before Play was tapped, so it may still say the radio is off: wait for the next one
    if (asked !== plays) return;
    status = fresh;
    render();
    if (!status.ok) problem('The radio phone needs attention. Ask the person who looks after it.');
    else if (status.antenna === false) problem('The radio phone\'s earphones are unplugged. They are its antenna: please plug them back in.');
    else problem('');
    if (!changing && status.ok && status.antenna === false) {
      antennaWarned = true;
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
    problem('Can\'t reach the radio. Check your internet. Trying again…');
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
