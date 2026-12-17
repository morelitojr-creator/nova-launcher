const $ = (id) => document.getElementById(id);
const audio = $('audio');
let peer, conn, call, controlOn = false, videoOn = false, accepted = false, localOn = false, lock = null, retry;

const store = {
  get() { try { return localStorage.getItem('code'); } catch { return null; } },
  set(v) { try { localStorage.setItem('code', v); } catch {} }
};
function makeCode() {
  const a = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  return Array.from(crypto.getRandomValues(new Uint8Array(8)), (b) => a[b % 32]).join('');
}
let code = store.get() || makeCode();

// Volume booster: at 100% audio plays through the <audio> element untouched;
// above that it goes through gain -> limiter, with the element muted.
let actx, src, gain, muted = false;
function primeAudio() {
  try { actx ??= new AudioContext(); actx.resume(); } catch {}
}
function applyVolume() {
  const boost = +$('boost').value, stream = audio.srcObject;
  if (boost > 1 && stream && actx?.state === 'running' && !src) {
    src = actx.createMediaStreamSource(stream);
    gain = actx.createGain();
    const lim = actx.createDynamicsCompressor();
    lim.threshold.value = -6; lim.knee.value = 6; lim.ratio.value = 12;
    lim.attack.value = 0.003; lim.release.value = 0.15;
    src.connect(gain); gain.connect(lim); lim.connect(actx.destination);
  }
  const boosted = !!src && boost > 1 && actx.state === 'running';
  if (gain) gain.gain.value = boosted && !muted ? boost * audio.volume : 0;
  audio.muted = muted || boosted;
  $('boostval').textContent = Math.round(boost * 100) + '%';
  $('boostnote').hidden = boost < 2;
  $('mute').textContent = muted ? 'Unmute phone' : 'Mute phone';
}
function clearBoost() {
  src?.disconnect(); gain?.disconnect(); src = gain = null;
}

function status(kind, text) { $('dot').className = kind; $('text').textContent = text; }
function renderVideo(on, note = '') {
  videoOn = on;
  $('screen').hidden = !on;
  $('see').textContent = on ? 'Hide computer screen' : 'Show computer screen';
  $('vnote').textContent = note; $('vnote').hidden = !note;
  renderControl(controlOn);
  if (on) $('video').play().catch(() => {});
  else setBig(false);
}
function renderControl(on) {
  controlOn = on;
  $('remote').hidden = !(on && videoOn);
  $('video').classList.toggle('ctl', on);
}
function show(which) {
  $('ask').hidden = which !== 'ask'; $('controls').hidden = which !== 'controls';
  $('pc').textContent = localOn ? 'Mute computer' : 'Also play on computer';
}
async function wake() {
  try { if (accepted && !lock) { lock = await navigator.wakeLock?.request('screen'); lock?.addEventListener('release', () => (lock = null)); } } catch {}
}
function reset(text = 'Ready. Waiting for the extension…') {
  const c = conn, m = call;
  conn = call = null; accepted = false;
  m?.close(); setTimeout(() => c?.close(), 250);
  clearBoost();
  audio.srcObject = $('video').srcObject = null;
  controlOn = false; renderVideo(false);
  lock?.release(); lock = null;
  show(); status(peer?.open ? 'wait' : '', text);
}

function listen() {
  clearTimeout(retry);
  peer?.destroy();
  store.set(code);
  $('code').textContent = code;
  status('', 'Connecting to signaling server…');
  const p = (peer = new Peer('tabcast-' + code, TABCAST_PEER_OPTIONS));
  p.on('open', () => { if (!accepted) status('wait', 'Ready. Waiting for the extension…'); });
  p.on('disconnected', () => { if (peer === p && !p.destroyed) setTimeout(() => peer === p && !p.destroyed && p.disconnected && p.reconnect(), 2000); });
  p.on('error', (e) => {
    if (peer !== p) return;
    status('error', e.type === 'unavailable-id' ? 'Code is in use (another tab open?). Retrying…' : 'Connection problem (' + e.type + '). Retrying…');
    clearTimeout(retry);
    retry = setTimeout(() => { if (peer === p && (p.destroyed || !p.open)) listen(); }, 4000);
  });
  p.on('connection', (c) => {
    if (conn) { c.on('open', () => { c.send({ type: 'reject' }); setTimeout(() => c.close(), 300); }); return; }
    conn = c;
    c.on('close', () => conn === c && reset('Stream ended. Ready for another.'));
    c.on('data', (d) => {
      if (conn !== c) return;
      if (d.type === 'hello') {
        localOn = !!d.local;
        $('from').textContent = d.title || 'a Chrome tab';
        show('ask'); status('wait', 'Connection request');
      }
      if (d.type === 'local') { localOn = !!d.on; if (accepted) show('controls'); }
      if (d.type === 'video') renderVideo(!!d.on, d.error || (d.on && d.source === 'screen' ? 'Entire screen. If nothing appears, check the computer for a share prompt.' : ''));
      if (d.type === 'control') renderControl(!!d.on);
      if (d.type === 'bye') reset('Stream ended. Ready for another.');
    });
  });
  p.on('call', (m) => {
    if (!accepted || !conn || m.peer !== conn.peer || call) return m.close();
    call = m;
    m.on('stream', (stream) => {
      clearBoost();
      audio.srcObject = new MediaStream(stream.getAudioTracks());
      applyVolume();
      $('video').srcObject = new MediaStream(stream.getVideoTracks());
      // keep receive buffering small for low latency
      for (const r of m.peerConnection.getReceivers()) {
        try { r.jitterBufferTarget = r.track.kind === 'video' ? 0 : 60; } catch {}
      }
      audio.play().then(() => ($('play').hidden = true), () => ($('play').hidden = false));
      if ('mediaSession' in navigator) navigator.mediaSession.metadata = new MediaMetadata({ title: $('from').textContent, artist: 'TabCast' });
    });
    m.on('close', () => call === m && reset('Stream ended. Ready for another.'));
    m.answer();
    const pc = m.peerConnection;
    pc.addEventListener('connectionstatechange', () => {
      if (call !== m) return;
      if (pc.connectionState === 'connected') status('live', 'Connected. Playing on this phone.');
      if (pc.connectionState === 'disconnected') status('wait', 'Connection unstable…');
      if (pc.connectionState === 'failed') reset('Connection failed. Check that both devices are on the same Wi-Fi.');
    });
  });
}

$('accept').onclick = () => {
  if (!conn) return;
  accepted = true;
  primeAudio();
  audio.play().catch(() => {});
  show('controls'); status('wait', 'Connecting audio…'); wake();
  conn.send({ type: 'accept' });
};
$('reject').onclick = () => { conn?.send({ type: 'reject' }); reset(); };
$('stop').onclick = () => { conn?.send({ type: 'bye' }); reset(); };
$('play').onclick = () => audio.play().then(() => ($('play').hidden = true));
$('vol').oninput = (e) => { audio.volume = e.target.value; applyVolume(); };
$('boost').oninput = async () => {
  primeAudio();
  try { await actx?.resume(); } catch {}
  applyVolume();
};
$('mute').onclick = () => { muted = !muted; applyVolume(); };
$('pc').onclick = () => { localOn = !localOn; conn?.send({ type: 'local', on: localOn }); show('controls'); };
$('see').onclick = () => conn?.open && conn.send({ type: 'setVideo', on: !videoOn });
function setBig(on) {
  $('screen').classList.toggle('big', on);
  $('full').textContent = on ? 'Exit' : 'Full screen';
}
$('full').onclick = () => setBig(!$('screen').classList.contains('big'));
function sendInput(event) {
  if (controlOn && videoOn && conn?.open) conn.send({ type: 'input', event });
}
// Position in the video frame as 0..1, accounting for object-fit: contain.
function framePoint(e) {
  const v = $('video'), r = v.getBoundingClientRect();
  const k = Math.min(r.width / v.videoWidth, r.height / v.videoHeight);
  const w = v.videoWidth * k, h = v.videoHeight * k;
  return { x: (e.clientX - r.left - (r.width - w) / 2) / w, y: (e.clientY - r.top - (r.height - h) / 2) / h,
           w, h, ar: v.videoWidth / v.videoHeight };
}
let g = null;
function flushScroll() {
  if (!g || !(g.dx || g.dy)) return;
  sendInput({ kind: 'scroll', x: g.start.x, y: g.start.y, ar: g.start.ar, dx: g.dx, dy: g.dy });
  g.dx = g.dy = 0; g.sent = performance.now();
}
const vEl = $('video');
vEl.addEventListener('pointerdown', (e) => {
  if (!controlOn || !e.isPrimary || !vEl.videoWidth) return;
  vEl.setPointerCapture(e.pointerId);
  const p = framePoint(e);
  g = { start: p, cx: e.clientX, cy: e.clientY, lx: e.clientX, ly: e.clientY, dx: 0, dy: 0, sent: 0 };
  g.hold = setTimeout(() => {
    sendInput({ kind: 'right', x: p.x, y: p.y, ar: p.ar });
    navigator.vibrate?.(30); g.done = true;
  }, 600);
});
vEl.addEventListener('pointermove', (e) => {
  if (!g || g.done || !e.isPrimary) return;
  if (!g.drag && Math.hypot(e.clientX - g.cx, e.clientY - g.cy) < 10) return;
  clearTimeout(g.hold); g.drag = true;
  g.dx += (g.lx - e.clientX) / g.start.w; g.dy += (g.ly - e.clientY) / g.start.h;
  g.lx = e.clientX; g.ly = e.clientY;
  if (performance.now() - g.sent > 40) flushScroll();
});
vEl.addEventListener('pointerup', (e) => {
  if (!g || !e.isPrimary) return;
  clearTimeout(g.hold);
  if (g.drag) flushScroll();
  else if (!g.done) sendInput({ kind: 'click', x: g.start.x, y: g.start.y, ar: g.start.ar });
  g = null;
});
vEl.addEventListener('pointercancel', () => { clearTimeout(g?.hold); g = null; });
vEl.addEventListener('contextmenu', (e) => controlOn && e.preventDefault());
$('typer').onsubmit = (e) => {
  e.preventDefault();
  if ($('typed').value) sendInput({ kind: 'text', text: $('typed').value });
  $('typed').value = '';
};
document.querySelectorAll('[data-key]').forEach((b) => (b.onclick = () => sendInput({ kind: 'key', key: b.dataset.key })));
$('newcode').onclick = () => { reset(); code = makeCode(); listen(); };
document.addEventListener('visibilitychange', () => document.visibilityState === 'visible' && wake());
listen();
