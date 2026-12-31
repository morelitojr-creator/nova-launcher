const $ = (id) => document.getElementById(id);
const audio = $('audio');
let peer, conn, call, controlOn = false, videoOn = false, accepted = false, localOn = false, lock = null, retry;
// Auto-reconnect state: wantLive stays armed after the user accepts a stream
// until they (or the sender) explicitly end it. A sudden cut (no 'bye', no
// Disconnect tap) keeps trust so the next hello from the same session is
// accepted automatically, even with NOVA in the background. Trust persists
// in localStorage so a page reload / service restart re-arms it.
let wantLive = false, trustedPeer = null, autoAcceptNext = false, explicitStop = false;
const AUTO = !!window.NovaTabCast;
// LAN signaling (TabCastService injects window.NOVA_LAN into config.js):
// when present, peers talk to the phone's own signaling server instead of
// the PeerJS cloud, which hangs unreachable from some networks.
const LAN = window.NOVA_LAN || null;
function peerOpts() {
  return LAN ? { host: LAN.host, port: LAN.port, path: '/', secure: false } : TABCAST_PEER_OPTIONS;
}
let npeer, nslot = 0, nretry;
let pcState = 'new', peerRetryDelay = 2000, mediaDeadTimer = null;

const store = {
  get(k) { try { return localStorage.getItem(k); } catch { return null; } },
  set(k, v) { try { localStorage.setItem(k, v); } catch {} },
  remove(k) { try { localStorage.removeItem(k); } catch {} }
};
function saveTrust() {
  if (wantLive) store.set('wantLive', '1'); else store.remove('wantLive');
  if (trustedPeer) store.set('trustedPeer', trustedPeer); else store.remove('trustedPeer');
}
function loadTrust() {
  try {
    wantLive = store.get('wantLive') === '1';
    trustedPeer = store.get('trustedPeer') || null;
  } catch {}
  if (wantLive) autoAcceptNext = true;
}
loadTrust();

function bridge(state, detail = '', live = wantLive) {
  try { window.NovaTabCast?.onState(state, String(detail || ''), !!live); } catch {}
}

function makeCode() {
  const a = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  return Array.from(crypto.getRandomValues(new Uint8Array(8)), (b) => a[b % 32]).join('');
}
let code = store.get('code') || makeCode();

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

try {
  if (window.NOVA_LAN_IP) {
    const el = $('lanline');
    if (el) el.textContent = 'LAN signaling ' + window.NOVA_LAN_IP + ':8931 — paste in the extension once';
  }
} catch {}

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
// keep=true: the cut was sudden, so stay armed - the sender re-dialing gets
// auto-accepted. keep=false: explicit end (Disconnect / Decline / sender
// 'bye' / new code), trust cleared and the next hello asks again.
function reset(text = 'Ready. Waiting for the extension…', keep = false) {
  const c = conn, m = call;
  conn = call = null; accepted = false; pcState = 'new';
  clearTimeout(mediaDeadTimer); mediaDeadTimer = null;
  m?.close(); setTimeout(() => c?.close(), 250);
  clearBoost();
  audio.srcObject = $('video').srcObject = null;
  controlOn = false; renderVideo(false);
  lock?.release(); lock = null;
  if (keep) {
    autoAcceptNext = true;
  } else {
    wantLive = false; trustedPeer = null; autoAcceptNext = false;
  }
  saveTrust();
  show(); status(peer?.open ? 'wait' : '', text);
  bridge(keep ? 'lost' : 'ready', keep ? '' : code, wantLive);
}

function doAccept(c, reconnect) {
  accepted = true; wantLive = true; autoAcceptNext = false; trustedPeer = c.peer;
  saveTrust();
  // The sender only places its media call after this (it was lost in the
  // 9f96bb4 rewrite; a271ed2 sent it from the Accept button).
  try { c.send({ type: 'accept' }); } catch {}
  primeAudio();
  audio.play().catch(() => {});
  show('controls'); status('wait', reconnect ? 'Reconnecting…' : 'Connecting audio…'); wake();
  bridge('waiting', $('from').textContent || '', true);
}

function onConn(c, near) {
  c.__near = near;
    if (conn) { c.on('open', () => { c.send({ type: 'reject' }); setTimeout(() => c.close(), 300); }); return; }
    conn = c;
    c.on('close', () => {
      if (conn !== c) return;
      const armed = accepted || wantLive;
      reset(armed ? 'Stream ended. Waiting for TabCast to reconnect…' : 'Stream ended. Ready for another.', armed);
    });
    c.on('data', (d) => {
      if (conn !== c) return;
      if (d.type === 'hello') {
        localOn = !!d.local;
        $('from').textContent = d.title || 'a Chrome tab';
        if (wantLive && (c.peer === trustedPeer || autoAcceptNext)) {
          doAccept(c, true);
        } else if (AUTO && c.__near && d.auto) {
          doAccept(c, false);
        } else {
          show('ask'); status('wait', 'Connection request');
          bridge('request', d.title || 'a Chrome tab', false);
        }
      }
      if (d.type === 'local') { localOn = !!d.on; if (accepted) show('controls'); }
      if (d.type === 'video') renderVideo(!!d.on, d.error || (d.on && d.source === 'screen' ? 'Entire screen. If nothing appears, check the computer for a share prompt.' : ''));
      if (d.type === 'control') renderControl(!!d.on);
      if (d.type === 'bye') reset('Stream ended. Ready for another.');
    });
  }

function onCall(m) {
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
      bridge('live', $('from').textContent || '', true);
      if ('mediaSession' in navigator) navigator.mediaSession.metadata = new MediaMetadata({ title: $('from').textContent, artist: 'TabCast' });
    });
    m.on('close', () => {
      if (call !== m) return;
      const armed = accepted || wantLive;
      reset(armed ? 'Stream ended. Waiting for TabCast to reconnect…' : 'Stream ended. Ready for another.', armed);
    });
    m.answer();
    const pc = m.peerConnection;
    pcState = pc.connectionState;
    pc.addEventListener('connectionstatechange', () => {
      if (call !== m) return;
      pcState = pc.connectionState;
      if (pcState === 'connected') {
        clearTimeout(mediaDeadTimer);
        status('live', 'Connected. Playing on this phone.');
        bridge('live', $('from').textContent || '', true);
      }
      if (pcState === 'disconnected') {
        status('wait', 'Connection unstable…');
        bridge('waiting', '', true);
        // Transient disconnects often recover on their own; if the media
        // path stays dead, ask the sender to restart its call and re-arm.
        clearTimeout(mediaDeadTimer);
        mediaDeadTimer = setTimeout(() => {
          if (call !== m || pcState !== 'disconnected') return;
          try { if (conn?.open) conn.send({ type: 'retryMedia' }); } catch {}
          reset('Connection lost. Waiting for TabCast to reconnect…', true);
        }, 8000);
      }
      if (pcState === 'failed' && !explicitStop) {
        reset('Connection failed. Waiting for TabCast to reconnect…', true);
      }
    });
  }

function listen() {
  clearTimeout(retry);
  peer?.destroy();
  store.set('code', code);
  $('code').textContent = code;
  status('', wantLive ? 'Reconnecting to signaling…' : 'Connecting to signaling server…');
  const p = (peer = new Peer('tabcast-' + code, peerOpts()));
  p.on('open', () => {
    if (peer !== p) return;
    peerRetryDelay = 2000; clearTimeout(retry);
    if (wantLive) {
      status('wait', 'Connection lost. Waiting for TabCast to reconnect…');
      bridge('lost', '', true);
    } else if (!accepted) {
      status('wait', 'Ready. Waiting for the extension…');
      bridge('ready', code, false);
    }
  });
  p.on('disconnected', () => {
    if (peer !== p || p.destroyed) return;
    status('wait', 'Signaling disconnected. Reconnecting…');
    bridge(wantLive ? 'lost' : 'waiting', '', wantLive);
    clearTimeout(retry);
    retry = setTimeout(() => {
      if (peer !== p || p.destroyed) return;
      if (p.disconnected) {
        try { p.reconnect(); } catch {}
        clearTimeout(retry);
        retry = setTimeout(() => { if (peer === p && p.disconnected) listen(); }, 6000);
      }
    }, 1500);
  });
  p.on('error', (e) => {
    if (peer !== p) return;
    status('error', e.type === 'unavailable-id' ? 'Code is in use (another tab open?). Retrying…' : 'Connection problem (' + e.type + '). Retrying…');
    bridge(wantLive ? 'lost' : 'waiting', '', wantLive);
    clearTimeout(retry);
    const delay = peerRetryDelay;
    peerRetryDelay = Math.min(peerRetryDelay * 2, 30000);
    retry = setTimeout(() => {
      if (peer !== p) return;
      if (p.destroyed || !p.open) listen();
      else if (p.disconnected) { try { p.reconnect(); } catch {} }
    }, delay);
  });
  p.on('connection', (c) => onConn(c, false));
  p.on('call', onCall);
  // A stalled signaling socket (cloud unreachable) never fires open or
  // error: destroy and retry instead of saying "connecting" forever.
  setTimeout(() => {
    if (peer !== p || p.open || p.destroyed) return;
    status('error', 'Signaling server not responding. Retrying\u2026');
    bridge(wantLive ? 'lost' : 'waiting', '', wantLive);
    try { p.destroy(); } catch {}
    listen();
  }, 9000);
}

// Nearby rendezvous peer: lets the extension find this phone with no code and
// connect without a prompt. Only runs when hosted by the TabCast service.
async function listenNear() {
  clearTimeout(nretry);
  if (!AUTO) return;
  try { npeer?.destroy(); } catch {}
  let ids = window.NOVA_NEAR && window.NOVA_NEAR.length ? window.NOVA_NEAR : null;
  if (!ids) {
    try { ids = await tabcastNearIds(); } catch { nretry = setTimeout(listenNear, 10000); return; }
  }
  const p = (npeer = new Peer(ids[nslot % ids.length], peerOpts()));
  p.on('connection', (c) => onConn(c, true));
  p.on('call', onCall);
  p.on('disconnected', () => {
    if (npeer !== p || p.destroyed) return;
    try { p.reconnect(); } catch {}
  });
  p.on('error', (e) => {
    if (npeer !== p) return;
    if (e.type === 'unavailable-id') nslot++;
    clearTimeout(nretry);
    nretry = setTimeout(listenNear, e.type === 'unavailable-id' ? 400 : 8000);
  });
  setTimeout(() => {
    if (npeer !== p || p.open || p.destroyed) return;
    nslot++;
    try { p.destroy(); } catch {}
    listenNear();
  }, 9000);
}

$('accept').onclick = () => { if (conn) doAccept(conn, false); };
$('reject').onclick = () => {
  const c = conn; conn = null;
  c?.send({ type: 'reject' }); setTimeout(() => c?.close(), 250);
  show();
  if (wantLive) {
    status('wait', 'Connection lost. Waiting for TabCast to reconnect…');
    bridge('lost', '', true);
  } else {
    status(peer?.open ? 'wait' : '', 'Ready. Waiting for the extension…');
    bridge('ready', code, false);
  }
};
$('stop').onclick = () => {
  explicitStop = true;
  try { conn?.send({ type: 'bye' }); } catch {}
  reset('Ready. Waiting for the extension…');
  explicitStop = false;
  bridge('stopped', '', false);
};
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
$('newcode').onclick = () => {
  explicitStop = true;
  reset(); peerRetryDelay = 2000;
  explicitStop = false;
  code = makeCode(); listen(); listenCloud();
};
document.addEventListener('visibilitychange', () => {
  if (document.visibilityState !== 'visible') return;
  wake();
  if (accepted && audio.srcObject && audio.paused) audio.play().catch(() => {});
});
window.addEventListener('online', () => {
  try { if (AUTO && !npeer?.open) listenNear(); } catch {}
  try {
    if (!peer || peer.destroyed || !peer.open) listen();
    else if (peer.disconnected) peer.reconnect();
  } catch {}
  if (wantLive && !accepted) status('wait', 'Connection lost. Waiting for TabCast to reconnect…');
  if (accepted && audio.srcObject && audio.paused) audio.play().catch(() => {});
});
window.addEventListener('offline', () => {
  status('error', 'Offline. Will reconnect when the network returns…');
  bridge('waiting', '', wantLive);
});

// Hooks for the Java watchdog in TabCastService: Chromium may throttle this
// page's timers while backgrounded, but evaluateJavascript still runs, so
// the service polls health and calls recover when signaling/media look dead.
// Video stats sampler for the Java watchdog / island: getStats is async,
// so sample on a timer and let __tabcastHealth report the snapshot as
// w,h,fps,mbps,packetsLost appended after the classic health fields.
let tcStats = '', tcStatsT = 0, tcLastFrames = null, tcLastBytes = null;
setInterval(async () => {
  try {
    const pc = call?.peerConnection;
    if (!pc || pc.connectionState !== 'connected') { tcStats = ''; tcLastFrames = tcLastBytes = null; return; }
    const report = await pc.getStats();
    let v = null;
    report.forEach((r) => { if (r.type === 'inbound-rtp' && r.kind === 'video') v = r; });
    if (!v) { tcStats = ''; return; }
    const now = performance.now();
    const dt = tcStatsT ? (now - tcStatsT) / 1000 : 0;
    const fps = dt > 0 && v.framesDecoded != null && tcLastFrames != null
      ? Math.max(0, Math.round((v.framesDecoded - tcLastFrames) / dt)) : 0;
    const mbps = dt > 0 && v.bytesReceived != null && tcLastBytes != null
      ? (((v.bytesReceived - tcLastBytes) * 8) / dt / 1e6).toFixed(1) : '0';
    tcStatsT = now; tcLastFrames = v.framesDecoded; tcLastBytes = v.bytesReceived;
    tcStats = [v.frameWidth || 0, v.frameHeight || 0, fps, mbps, v.packetsLost || 0].join(',');
  } catch {}
}, 2000);

window.__tabcastHealth = () => {
  const pc = call?.peerConnection;
  return [
    peer?.open ? 1 : 0,
    conn?.open ? 1 : 0,
    accepted ? 1 : 0,
    wantLive ? 1 : 0,
    pc ? pc.connectionState : 'none',
    audio.srcObject ? 1 : 0,
    audio.paused ? 1 : 0,
    tcStats
  ].join('|');
};
window.__tabCastRecover = () => {
  try { if (AUTO && (!npeer || npeer.destroyed || (!npeer.open && !npeer.disconnected))) listenNear(); } catch {}
  try {
    if (!peer || peer.destroyed || (!peer.open && !peer.disconnected)) listen();
    else if (peer.disconnected) peer.reconnect();
  } catch {}
  try {
    const pc = call?.peerConnection;
    if (call && pc && pc.connectionState === 'failed') {
      reset('Connection failed. Waiting for TabCast to reconnect…', true);
    } else if (accepted && audio.srcObject && audio.paused
        && (!pc || pc.connectionState === 'connected' || pc.connectionState === 'connecting')) {
      audio.play().catch(() => {});
    }
  } catch {}
};
window.__tabCastBye = () => { try { conn?.send({ type: 'bye' }); } catch {} };
let peerCloud, cloudRetry;
let cnpeer, cnslot = 0, cnretry;
listen();
listenNear();
listenCloud();
listenNearCloud();

// Dual registration: when LAN signaling is active, also register the same
// ids on the PeerJS cloud so an extension that cannot reach the phone's
// LAN address (AP isolation, empty LAN field) still finds this receiver,
// and vice versa. Shared conn/call guards keep a single live session.
function listenCloud() {
  if (!LAN) return;
  clearTimeout(cloudRetry);
  try { peerCloud?.destroy(); } catch {}
  const p = (peerCloud = new Peer('tabcast-' + code, TABCAST_PEER_OPTIONS));
  p.on('connection', (c) => onConn(c, false));
  p.on('call', onCall);
  p.on('disconnected', () => {
    if (peerCloud !== p || p.destroyed) return;
    try { p.reconnect(); } catch {}
    clearTimeout(cloudRetry);
    cloudRetry = setTimeout(() => { if (peerCloud === p && p.disconnected) listenCloud(); }, 6000);
  });
  p.on('error', (e) => {
    if (peerCloud !== p) return;
    clearTimeout(cloudRetry);
    cloudRetry = setTimeout(() => { if (peerCloud === p) listenCloud(); },
      e.type === 'unavailable-id' ? 15000 : 8000);
  });
  setTimeout(() => {
    if (peerCloud !== p || p.open || p.destroyed) return;
    try { p.destroy(); } catch {}
    listenCloud();
  }, 12000);
}

async function listenNearCloud() {
  if (!LAN) return;
  clearTimeout(cnretry);
  try { cnpeer?.destroy(); } catch {}
  let ids = window.NOVA_NEAR && window.NOVA_NEAR.length ? window.NOVA_NEAR : null;
  if (!ids) {
    try { ids = await tabcastNearIds(); } catch { cnretry = setTimeout(listenNearCloud, 10000); return; }
  }
  const p = (cnpeer = new Peer(ids[cnslot % ids.length], TABCAST_PEER_OPTIONS));
  p.on('connection', (c) => onConn(c, true));
  p.on('call', onCall);
  p.on('disconnected', () => {
    if (cnpeer !== p || p.destroyed) return;
    try { p.reconnect(); } catch {}
  });
  p.on('error', (e) => {
    if (cnpeer !== p) return;
    if (e.type === 'unavailable-id') cnslot++;
    clearTimeout(cnretry);
    cnretry = setTimeout(listenNearCloud, e.type === 'unavailable-id' ? 400 : 8000);
  });
  setTimeout(() => {
    if (cnpeer !== p || p.open || p.destroyed) return;
    cnslot++;
    try { p.destroy(); } catch {}
    listenNearCloud();
  }, 9000);
}
