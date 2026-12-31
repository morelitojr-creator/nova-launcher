let creating;
async function ensureOffscreen() {
  if (await chrome.offscreen.hasDocument()) return;
  creating ??= chrome.offscreen.createDocument({
    url: 'offscreen.html',
    reasons: ['USER_MEDIA', 'DISPLAY_MEDIA', 'WEB_RTC'],
    justification: 'Capture tab or screen media and stream it over WebRTC'
  }).finally(() => (creating = null));
  await creating;
}

// ---- tab control (chrome.debugger), only while the user has switched it on ----
const getCtl = async () => (await chrome.storage.session.get('ctl')).ctl;
const tellControl = (on, error = '') =>
  chrome.runtime.sendMessage({ to: 'offscreen', cmd: 'control', on, error }).catch(() => {});

async function setControl(on, error = '') {
  const ctl = await getCtl();
  if (ctl) {
    await chrome.storage.session.remove('ctl');
    await chrome.debugger.detach({ tabId: ctl }).catch(() => {});
  }
  if (on) {
    const { tabId } = await chrome.storage.session.get('tabId');
    try {
      await chrome.debugger.attach({ tabId }, '1.3');
      await chrome.debugger.sendCommand({ tabId }, 'Emulation.setFocusEmulationEnabled', { enabled: true });
      await chrome.storage.session.set({ ctl: tabId });
    } catch (e) { on = false; error = 'Could not enable control: ' + e.message; }
  }
  tellControl(on, error);
}
chrome.debugger.onDetach.addListener(async (src) => {
  if (src.tabId !== (await getCtl())) return;
  await chrome.storage.session.remove('ctl');
  tellControl(false, 'Control was turned off on the computer');
});

const KEYS = { Backspace: 8, Tab: 9, Enter: 13, Escape: 27,
  ArrowLeft: 37, ArrowUp: 38, ArrowRight: 39, ArrowDown: 40 };
const num = (v, lo, hi) => Math.min(hi, Math.max(lo, Number(v) || 0));

async function input(e) {
  const tabId = await getCtl();
  if (!tabId || !e) return;
  const send = (method, params) => chrome.debugger.sendCommand({ tabId }, method, params);
  if (e.kind === 'text') return send('Input.insertText', { text: String(e.text).slice(0, 2000) });
  if (e.kind === 'key' && Object.hasOwn(KEYS, e.key)) {
    const k = { key: e.key, code: e.key, windowsVirtualKeyCode: KEYS[e.key] };
    await send('Input.dispatchKeyEvent', { type: 'keyDown', ...k, ...(e.key === 'Enter' ? { text: '\r' } : {}) });
    return send('Input.dispatchKeyEvent', { type: 'keyUp', ...k });
  }
  if (!['click', 'right', 'scroll'].includes(e.kind)) return;
  const { cssVisualViewport: v } = await send('Page.getLayoutMetrics');
  // Tab frames are letterboxed to the capture size; map frame coords to viewport coords.
  const ar = num(e.ar, 0.2, 5), scale = Math.min(ar / v.clientWidth, 1 / v.clientHeight);
  const x = (num(e.x, 0, 1) - 0.5) * ar / scale + v.clientWidth / 2;
  const y = (num(e.y, 0, 1) - 0.5) / scale + v.clientHeight / 2;
  if (x < 0 || y < 0 || x > v.clientWidth || y > v.clientHeight) return;
  if (e.kind === 'scroll') return send('Input.dispatchMouseEvent', { type: 'mouseWheel', x, y,
    deltaX: num(e.dx, -2, 2) * ar / scale, deltaY: num(e.dy, -2, 2) / scale });
  const button = e.kind === 'right' ? 'right' : 'left';
  await send('Input.dispatchMouseEvent', { type: 'mouseMoved', x, y });
  await send('Input.dispatchMouseEvent', { type: 'mousePressed', x, y, button, clickCount: 1 });
  await send('Input.dispatchMouseEvent', { type: 'mouseReleased', x, y, button, clickCount: 1 });
}
let queue = Promise.resolve();

const setState = (state) => {
  if (state.status === 'idle' || state.status === 'error') getCtl().then((t) => t && setControl(false));
  chrome.storage.session.set({ state });
  const badge = { live: 'ON', connecting: '...', error: '!' }[state.status] || '';
  chrome.action.setBadgeText({ text: badge });
};

async function start({ tabId, code, lan, local, video, source, title, auto }) {
  await ensureOffscreen();
  await chrome.runtime.sendMessage({ to: 'offscreen', cmd: 'stop', silent: true });
  if (await getCtl()) await setControl(false);
  await chrome.storage.session.set({ tabId });
  setState({ status: 'connecting', detail: 'Starting capture…', title });
  const streamId = await chrome.tabCapture.getMediaStreamId({ targetTabId: tabId });
  await chrome.runtime.sendMessage({ to: 'offscreen', cmd: 'start', streamId, code, lan, local, video, source, title, auto });
}

chrome.runtime.onMessage.addListener((m, sender, reply) => {
  if (m.to !== 'background') return;
  if (m.cmd === 'state') { setState(m.state); return; }
  if (m.cmd === 'input') { queue = queue.then(() => input(m.event)).catch(() => {}); return; }
  if (m.cmd === 'control') { setControl(!!m.on); return; }
  if (m.cmd === 'start') {
    start(m).then(() => reply({ ok: true }), (e) => {
      setState({ status: 'error', detail: e.message });
      reply({ ok: false, error: e.message });
    });
    return true;
  }
  if (m.cmd === 'stop' || m.cmd === 'local' || m.cmd === 'video') {
    ensureOffscreen().then(() => chrome.runtime.sendMessage({ ...m, to: 'offscreen' }));
  }
});
