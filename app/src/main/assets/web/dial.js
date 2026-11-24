// A horizontal FM tuning scale with a fixed needle in the middle. Drag (or swipe) the scale, tap a
// spot on it, use the arrow keys or the mouse wheel. Values are in tenths of a MHz (875 = 87.5).
// onMove(tenths) reports every change; onSettle(tenths) fires once the user has stopped moving it.
const DIAL_MIN = 875, DIAL_MAX = 1080;
const PX_PER_TENTH = 5;     // CSS pixels between 0.1 MHz ticks (about 7 MHz across a phone)
const SETTLE_MS = 600;      // quiet time after the last movement before tuning
const TAP_SLOP = 6;         // a pointer that moves less than this is a tap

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
    ctx.font = '15px system-ui, -apple-system, Roboto, sans-serif';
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
  function settleSoon() {
    active = true;
    clearTimeout(settleTimer);
    settleTimer = setTimeout(() => {
      if (drag) return; // still holding it
      active = false;
      value = Math.round(value);
      draw();
      onSettle(value);
    }, SETTLE_MS);
  }

  canvas.addEventListener('pointerdown', e => {
    if (busy) return;
    canvas.setPointerCapture(e.pointerId);
    drag = { x: e.clientX, value, moved: false };
    active = true;
    clearTimeout(settleTimer);
  });
  canvas.addEventListener('pointermove', e => {
    if (!drag) return;
    const dx = e.clientX - drag.x;
    if (Math.abs(dx) > TAP_SLOP) drag.moved = true;
    if (drag.moved) moveTo(drag.value - dx / PX_PER_TENTH);
  });
  const release = e => {
    if (!drag) return;
    if (!drag.moved && e.type === 'pointerup') {
      // a tap: bring the tapped spot to the needle
      const rect = canvas.getBoundingClientRect();
      moveTo(value + (e.clientX - rect.left - rect.width / 2) / PX_PER_TENTH);
    }
    drag = null;
    moveTo(Math.round(value));
    settleSoon();
  };
  canvas.addEventListener('pointerup', release);
  canvas.addEventListener('pointercancel', release);
  canvas.addEventListener('wheel', e => {
    if (busy) return;
    e.preventDefault();
    const d = Math.abs(e.deltaX) > Math.abs(e.deltaY) ? e.deltaX : e.deltaY;
    moveTo(Math.round(value) + Math.sign(d));
    settleSoon();
  }, { passive: false });
  canvas.addEventListener('keydown', e => {
    if (busy) return;
    const step = { ArrowLeft: -1, ArrowDown: -1, ArrowRight: 1, ArrowUp: 1, PageDown: -10, PageUp: 10 }[e.key];
    if (!step) return;
    e.preventDefault();
    moveTo(Math.round(value) + step);
    settleSoon();
  });
  new ResizeObserver(draw).observe(canvas);
  window.matchMedia('(prefers-color-scheme: dark)').addEventListener('change', draw);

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
