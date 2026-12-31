let s = null; // active session

function report(status, detail) {
  chrome.runtime.sendMessage({ to: 'background', cmd: 'state',
    state: { status, detail, title: s?.title, local: s?.local,
      video: s?.video, source: s?.source, videoError: s?.videoError,
      control: s?.control, controlError: s?.controlError } });
  last = { status, detail };
}
let last = {};

function setControl(on, error) {
  if (!s) return;
  s.control = on; s.controlError = error;
  if (s.conn?.open) s.conn.send({ type: 'control', on, error });
  report(last.status, last.detail);
}

function tellVideo() {
  if (s.conn?.open) s.conn.send({ type: 'video', on: s.video, source: s.source, error: s.videoError });
  report(last.status, last.detail);
}

// Swaps what the already-negotiated video sender carries, so there is no reconnect.
async function setVideo(on, source = s?.source) {
  const me = s;
  if (!me) return;
  const job = (me.job = {});
  me.source = source; me.video = on; me.videoError = '';
  if (!on || source !== 'screen') { me.screen?.stop(); me.screen = null; }
  let track = null;
  if (on && source === 'tab') track = me.tabTrack;
  if (on && source === 'screen') {
    if (me.screen?.readyState !== 'live') {
      tellVideo();
      try {
        const ds = await navigator.mediaDevices.getDisplayMedia({
          video: { displaySurface: 'monitor', frameRate: { max: 30 }, width: { max: 1280 }, height: { max: 720 } },
          audio: false
        });
        const t = ds.getVideoTracks()[0];
        if (s !== me || me.job !== job) return t.stop();
        t.contentHint = 'motion';
        t.onended = () => s === me && me.screen === t && setVideo(false);
        me.screen = t;
      } catch (e) {
        if (s !== me || me.job !== job) return;
        me.video = false; me.videoError = 'Screen sharing was cancelled or blocked on the computer';
      }
    }
    if (me.video) track = me.screen;
  }
  await me.sender?.replaceTrack(track);
  if (s === me && me.job === job) tellVideo();
}

function preferH264(sdp) {
  return sdp.replace(/m=video [\s\S]*?(?=m=|$)/, (sec) => {
    const h = [...sec.matchAll(/a=rtpmap:(\d+) H264\//g)].map((x) => x[1]);
    return sec.replace(/^(m=video \S+ \S+) ([\d ]+)/, (_, head, pts) =>
      head + ' ' + [...h, ...pts.split(' ').filter((p) => !h.includes(p))].join(' '));
  });
}

function stop(status = 'idle', detail = 'Not streaming') {
  const old = s;
  if (!old) return;
  report(status, detail);
  s = null;
  old.want = false;
  clearTimeout(old.timer); clearTimeout(old.probeTimer); clearTimeout(old.retryTimer); clearTimeout(old.pcTimer);
  old.stream?.getTracks().forEach((t) => t.stop());
  old.screen?.stop();
  old.ctx?.close();
  try { if (old.conn?.open) old.conn.send({ type: 'bye' }); } catch {}
  setTimeout(() => old.peer?.destroy(), 250);
}

function hiFi(sdp) {
  const pt = sdp.match(/a=rtpmap:(\d+) opus\/48000/i)?.[1];
  if (!pt) return sdp;
  return sdp.replace(new RegExp(`a=fmtp:${pt} ([^\r\n]*)`), (line) =>
    line + ';stereo=1;sprop-stereo=1;maxaveragebitrate=128000');
}

function setLocal(on) {
  if (!s) return;
  s.local = on;
  if (s.gain) s.gain.gain.value = on ? 1 : 0;
  if (s.conn?.open) s.conn.send({ type: 'local', on });
}

// Transient failure (network cut, ICE failure, phone app restart): keep the
// capture stream and dial again after a backoff. The receiver stays armed
// after a sudden cut and auto-accepts the next hello, so a redial resumes
// the stream with no tap on the phone. Only explicit ends (popup Stop,
// phone bye/decline, tab closed) go through stop().
function redial(me) {
  if (s !== me || !me.want) return;
  report('connecting', 'Reconnecting to your phone…');
  const call = me.call, conn = me.conn, peer = me.peer;
  me.call = me.conn = me.peer = null; me.sender = null;
  clearTimeout(me.pcTimer); clearTimeout(me.timer);
  try { call?.close(); } catch {}
  try { conn?.close(); } catch {}
  try { peer?.destroy(); } catch {}
  const delay = me.retryDelay || 2000;
  me.retryDelay = Math.min(delay * 2, 30000);
  me.retryTimer = setTimeout(() => { if (s === me && me.want) dial(me); }, delay);
}

async function resolveTarget(me) {
  if (!me.auto) return 'tabcast-' + me.code;
  if (!me.nearIds) me.nearIds = await tabcastNearIds();
  return me.nearIds[(me.slot || 0) % me.nearIds.length];
}

async function dial(me) {
  if (s !== me || !me.want) return;
  try { me.target = await resolveTarget(me); }
  catch { if (s === me && me.want) { report('connecting', 'Looking for a nearby NOVA…'); me.retryTimer = setTimeout(() => dial(me), 3000); } return; }
  if (s !== me || !me.want) return;
  const opts = me.lan ? { host: me.lan.host, port: me.lan.port || 8931, path: '/', secure: false } : TABCAST_PEER_OPTIONS;
  const peer = (me.peer = new Peer(opts));
  // A signaling socket that never opens (server down) must not hang:
  // destroy and redial instead of waiting forever.
  setTimeout(() => {
    if (s !== me || me.peer !== peer || peer.open || peer.destroyed || me.everLive) return;
    if (me.auto) me.slot = (me.slot || 0) + 1;
    if (me.lan) {
      // LAN endpoint unreachable (AP isolation / wrong address): after a
      // couple of tries fall back to the cloud signaling server.
      me.lanFails = (me.lanFails || 0) + 1;
      if (me.lanFails >= 2) me.lan = null;
    }
    try { peer.destroy(); } catch {}
    redial(me);
  }, 8000);
  peer.on('disconnected', () => { if (s === me && me.peer === peer) redial(me); });
  peer.on('error', (e) => {
    if (s !== me || me.peer !== peer) return;
    if (me.auto && e.type === 'peer-unavailable') {
      me.slot = (me.slot || 0) + 1;
      if (!me.everLive && Date.now() - me.startedAt < 60000) {
        report('connecting', 'Looking for a nearby NOVA…');
        me.call = me.conn = me.peer = null;
        try { peer.destroy(); } catch {}
        me.retryTimer = setTimeout(() => s === me && me.want && dial(me), me.slot % 4 === 0 ? 2000 : 150);
        return;
      }
    }
    const transient = ['peer-unavailable', 'network', 'server-error',
      'disconnected', 'socket-error', 'unavailable-id'].includes(e.type);
    // Before the first ever connection, keep the old 60s no-answer budget.
    if (transient && (me.everLive || Date.now() - me.startedAt < 60000)) return redial(me);
    stop('error', e.type === 'peer-unavailable'
      ? 'No phone found. Is TabCast open on the phone?' : 'Connection error: ' + e.type);
  });
  peer.on('open', () => {
    if (s !== me || me.peer !== peer) return;
    const conn = (me.conn = peer.connect(me.target, { reliable: true }));
    if (me.auto) {
      // A stale/ghost slot never opens: move on to the next one.
      clearTimeout(me.probeTimer);
      me.probeTimer = setTimeout(() => {
        if (s !== me || me.conn !== conn || conn.open || me.everLive) return;
        me.slot = (me.slot || 0) + 1; redial(me);
      }, 5000);
    }
    conn.on('close', () => { if (s === me && me.conn === conn && me.want) redial(me); });
    conn.on('open', () => {
      if (s !== me || me.conn !== conn) return;
      clearTimeout(me.probeTimer);
      conn.send({ type: 'hello', title: me.title, local: me.local, auto: !!me.auto });
      report('connecting', me.everLive ? 'Reconnecting…' : 'Tap Accept on your phone');
    });
    conn.on('data', (d) => {
      if (s !== me || me.conn !== conn) return;
      if (d.type === 'accept' && !me.call) {
        const call = (me.call = peer.call(me.target, me.stream, { sdpTransform: (sdp) => preferH264(hiFi(sdp)) }));
        me.sender = call.peerConnection.getSenders().find((x) => x.track?.kind === 'video');
        me.sender.replaceTrack(null);
        const pc = call.peerConnection;
        pc.addEventListener('connectionstatechange', () => {
          if (s !== me || me.call !== call) return;
          if (pc.connectionState === 'connected') {
            me.everLive = true; me.retryDelay = 2000;
            clearTimeout(me.timer); clearTimeout(me.pcTimer);
            report('live', 'Streaming to your phone');
            const p = me.sender.getParameters();
            p.degradationPreference = 'maintain-framerate';
            if (p.encodings?.[0]) { p.encodings[0].maxBitrate = 3000000; p.encodings[0].networkPriority = 'high'; }
            me.sender.setParameters(p).catch(() => {});
            if (me.control && me.conn?.open) me.conn.send({ type: 'control', on: true });
            setVideo(me.video);
          }
          if (pc.connectionState === 'disconnected') {
            report('connecting', 'Connection unstable, waiting…');
            clearTimeout(me.pcTimer);
            me.pcTimer = setTimeout(() => {
              if (s === me && me.call === call && pc.connectionState === 'disconnected') redial(me);
            }, 8000);
          }
          if (pc.connectionState === 'failed' && me.want) redial(me);
        });
      }
      if (d.type === 'retryMedia') redial(me);
      if (d.type === 'reject') { const m = me; m.want = false; stop('error', 'The phone declined the connection'); }
      if (d.type === 'bye') { const m = me; m.want = false; stop('idle', 'Stopped from the phone'); }
      if (d.type === 'input' && me.control && me.video && me.source === 'tab')
        chrome.runtime.sendMessage({ to: 'background', cmd: 'input', event: d.event });
      if (d.type === 'setVideo') setVideo(!!d.on);
      if (d.type === 'local') { setLocal(!!d.on); report('live', 'Streaming to your phone'); }
    });
  });
}

async function start({ streamId, code, lan, local, video, source, title, auto }) {
  const me = (s = { local, title, video: !!video, source: source || 'tab', videoError: '',
    want: true, code, lan: lan || null, auto: !!auto, slot: 0, startedAt: Date.now(), retryDelay: 2000, everLive: false });
  try {
    const stream = await navigator.mediaDevices.getUserMedia({
      audio: { mandatory: { chromeMediaSource: 'tab', chromeMediaSourceId: streamId } },
      video: { mandatory: { chromeMediaSource: 'tab', chromeMediaSourceId: streamId,
        maxWidth: 1280, maxHeight: 720, maxFrameRate: 30 } }
    });
    if (s !== me) return stream.getTracks().forEach((t) => t.stop());
    me.stream = stream;
    me.tabTrack = stream.getVideoTracks()[0];
    me.tabTrack.contentHint = 'motion';
    // tabCapture mutes the tab; route it back so the user can choose to hear it.
    me.ctx = new AudioContext();
    me.gain = me.ctx.createGain();
    me.gain.gain.value = local ? 1 : 0;
    me.ctx.createMediaStreamSource(stream).connect(me.gain).connect(me.ctx.destination);
    stream.getAudioTracks()[0].onended = () => s === me && stop('idle', 'The tab was closed or capture ended');
  } catch (e) {
    return stop('error', 'Capture failed: ' + e.message);
  }

  report('connecting', me.auto ? 'Looking for a nearby NOVA…' : 'Looking for your phone…');
  me.timer = setTimeout(() => s === me && !me.everLive && stop('error',
    me.auto ? 'No nearby NOVA found. Turn on TabCast in Quick Controls (same Wi-Fi).' : 'No answer in 60s. Check the code, tap Accept on the phone, and use the same Wi-Fi.'), 60000);
  dial(me);
}

chrome.runtime.onMessage.addListener((m, sender, reply) => {
  if (m.to !== 'offscreen') return;
  if (m.cmd === 'stop') { if (m.silent && s) { const r = report; report = () => {}; stop(); report = r; } else stop(); }
  if (m.cmd === 'start') start(m);
  if (m.cmd === 'local') { setLocal(m.on); if (s) report(last.status, last.detail); }
  if (m.cmd === 'video') setVideo(m.on, m.source);
  if (m.cmd === 'control') setControl(m.on, m.error);
  reply();
});
