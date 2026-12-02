// A horizontal FM tuning scale with a fixed needle in the middle. Drag (or swipe sideways) the
// scale, click a spot on it, use the arrow keys or the mouse wheel. Values are in tenths of a MHz (875 = 87.5).
// onMove(tenths) reports every change; onSettle(tenths, how) fires once the user has stopped moving
// it, where how is 'drag' (a finger or mouse drag), 'click', or 'step' (arrow keys, mouse wheel).
const DIAL_MIN = 875, DIAL_MAX = 1080;
const PX_PER_TENTH = 5;     // CSS pixels between 0.1 MHz ticks (about 7 MHz across a phone)
const SETTLE_MS = 600;      // quiet time after the last movement before tuning
const TAP_SLOP = 8;         // movement (px) before a touch counts as a drag or a scroll

function createDial(canvas, { onMove, onSettle }) {
  let value = 1000;          // tenths, may be fractional while dragging
  let marks = [];            // tenths of saved stations
  let busy = false;          // input ignored (e.g. while a station change runs)
  let drag = null;           // { x, value, moved }
  let settleTimer = 0;
  let active = false;        // the user is moving it, or it hasn't settled yet

  const clamp = v => Math.min(DIAL_MAX, Math.max(DIAL_MIN, v));

  function draw() {
    const dpr = window.devicePixelRatio || 1;
    const w = canvas.clientWidth, h = canvas.clientHeight;
    if (canvas.width !== Math.round(w * dpr) || canvas.height !== Math.round(h * dpr)) {
      canvas.width = Math.round(w * dpr);
      canvas.height = Math.round(h * dpr);
    }
    const css = getComputedStyle(canvas);
    const ink = css.getPropertyValue('--ink').trim();
    const muted = css.getPropertyValue('--muted').trim();
    const brand = css.getPropertyValue('--brand').trim();
    const needle = css.getPropertyValue('--needle').trim();
    const ctx = canvas.getContext('2d');
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);

    const mid = w / 2, base = h - 14;
    const first = Math.max(DIAL_MIN, Math.floor(value - mid / PX_PER_TENTH) - 1);
    const last = Math.min(DIAL_MAX, Math.ceil(value + mid / PX_PER_TENTH) + 1);
    ctx.textAlign = 'center';
    ctx.font = '600 17px "Barlow Condensed", "Roboto Condensed", sans-serif';
    for (let t = first; t <= last; t++) {
      const x = mid + (t - value) * PX_PER_TENTH;
      const whole = t % 10 === 0, half = t % 5 === 0;
      ctx.strokeStyle = whole ? ink : muted;
      ctx.globalAlpha = whole ? 0.9 : half ? 0.6 : 0.35;
      ctx.lineWidth = whole ? 2 : 1;
      const len = whole ? 24 : half ? 16 : 9;
      ctx.beginPath();
      ctx.moveTo(x, base);
      ctx.lineTo(x, base - len);
      ctx.stroke();
      if (whole && (t / 10) % 2 === 0) {
        ctx.globalAlpha = 0.85;
        ctx.fillStyle = ink;
        ctx.fillText(String(t / 10), x, base - 32);
      }
    }
    // saved stations: a dot under their tick
    ctx.globalAlpha = 1;
    ctx.fillStyle = brand;
    for (const t of marks) {
      const x = mid + (t - value) * PX_PER_TENTH;
      if (x < -4 || x > w + 4) continue;
      ctx.beginPath();
      ctx.arc(x, base + 8, 3.5, 0, Math.PI * 2);
      ctx.fill();
    }
    // the needle
    ctx.strokeStyle = needle;
    ctx.lineWidth = 3;
    ctx.lineCap = 'round';
    ctx.beginPath();
    ctx.moveTo(mid, base - 30); // below the numbers, so none is hidden
    ctx.lineTo(mid, base + 2);
    ctx.stroke();
    ctx.lineCap = 'butt';
  }

  function moveTo(v) {
    value = clamp(v);
    canvas.setAttribute('aria-valuenow', (Math.round(value) / 10).toFixed(1));
    canvas.setAttribute('aria-valuetext', (Math.round(value) / 10).toFixed(1) + ' MHz');
    draw();
    onMove(Math.round(value));
  }

  // the user moved it: tune once they've paused
  function settleSoon(how) {
    active = true;
    clearTimeout(settleTimer);
    settleTimer = setTimeout(() => {
      if (drag) return; // still holding it
      active = false;
      value = Math.round(value);
      draw();
      onSettle(value, how);
    }, SETTLE_MS);
  }

  // A drag only starts once the pointer has clearly moved sideways, so a thumb scrolling the page
  // past the dial (or resting on it) never changes the station. A mouse click still jumps there;
  // a finger tap doesn't, because on a phone a tap on the dial is almost always an accident.
  canvas.addEventListener('pointerdown', e => {
    if (busy || (e.pointerType === 'mouse' && e.button !== 0)) return;
    drag = { x: e.clientX, y: e.clientY, value, moved: false, id: e.pointerId, mouse: e.pointerType === 'mouse' };
  });
  canvas.addEventListener('pointermove', e => {
    if (!drag || e.pointerId !== drag.id) return;
    const dx = e.clientX - drag.x, dy = e.clientY - drag.y;
    if (!drag.moved) {
      if (Math.abs(dy) > TAP_SLOP && Math.abs(dy) >= Math.abs(dx)) { drag = null; return; } // a scroll
      if (Math.abs(dx) <= TAP_SLOP) return;
      drag.moved = true;
      active = true;
      clearTimeout(settleTimer);
      canvas.setPointerCapture(e.pointerId);
      canvas.classList.add('dragging');
    }
    moveTo(drag.value - dx / PX_PER_TENTH);
  });
  const release = e => {
    if (!drag || e.pointerId !== drag.id) return;
    const { moved, mouse } = drag;
    drag = null;
    canvas.classList.remove('dragging');
    if (moved) {
      moveTo(Math.round(value));
      settleSoon('drag');
    } else if (mouse && e.type === 'pointerup') {
      // a click: bring the clicked spot to the needle
      const rect = canvas.getBoundingClientRect();
      moveTo(Math.round(value + (e.clientX - rect.left - rect.width / 2) / PX_PER_TENTH));
      settleSoon('click');
    }
  };
  canvas.addEventListener('pointerup', release);
  canvas.addEventListener('pointercancel', release);
  canvas.addEventListener('wheel', e => {
    if (busy) return;
    e.preventDefault();
    const d = Math.abs(e.deltaX) > Math.abs(e.deltaY) ? e.deltaX : e.deltaY;
    moveTo(Math.round(value) + Math.sign(d));
    settleSoon('step');
  }, { passive: false });
  canvas.addEventListener('keydown', e => {
    if (busy) return;
    const step = { ArrowLeft: -1, ArrowDown: -1, ArrowRight: 1, ArrowUp: 1, PageDown: -10, PageUp: 10 }[e.key];
    if (!step) return;
    e.preventDefault();
    moveTo(Math.round(value) + step);
    settleSoon('step');
  });
  new ResizeObserver(draw).observe(canvas);
  window.matchMedia('(prefers-color-scheme: dark)').addEventListener('change', draw);
  if (document.fonts) document.fonts.ready.then(draw); // the numbers use the page's font

  return {
    /** Shows a frequency, unless the user is in the middle of moving the dial. */
    show(tenths) {
      if (active || tenths == null) return;
      value = clamp(tenths);
      canvas.setAttribute('aria-valuenow', (value / 10).toFixed(1));
      draw();
    },
    setMarks(list) { marks = list; draw(); },
    setBusy(b) { busy = b; canvas.classList.toggle('busy', b); },
    get active() { return active; },
  };
}
