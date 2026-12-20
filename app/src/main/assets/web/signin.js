// The sign-in form, shown at "/" to phones from the internet that aren't signed in yet. The username
// and password go in the request body (never in the address); a right pair leaves a cookie, and
// the page then loads again as the radio.
const form = document.getElementById('signin');
const go = document.getElementById('go');
const hint = document.getElementById('hint');

function say(text, bad) {
  hint.textContent = text;
  hint.className = 'hint' + (bad ? ' bad' : '');
}

form.addEventListener('submit', async (e) => {
  e.preventDefault();
  go.disabled = true;
  say('Signing in…');
  try {
    const r = await fetch('/login', {
      method: 'POST',
      body: new URLSearchParams(new FormData(form)),
      cache: 'no-store',
      credentials: 'same-origin',
    });
    const j = await r.json().catch(() => ({}));
    if (r.ok && j.ok) {
      say('Signed in');
      location.replace('/');
      return;
    }
    if (r.status === 429) {
      const m = j.wait || 15;
      say(`Too many tries. Wait ${m} minute${m === 1 ? '' : 's'} and try again.`, true);
    } else {
      say('That username and password don’t match. Check them and try again.', true);
      document.getElementById('password').select();
    }
  } catch (err) {
    say('Couldn’t reach the radio. Check your internet and try again.', true);
  }
  go.disabled = false;
});
