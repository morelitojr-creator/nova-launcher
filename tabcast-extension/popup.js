const $ = (id) => document.getElementById(id);
let active = false;
function render(st = { status: 'idle', detail: 'Not streaming' }) {
  active = st.status === 'live' || st.status === 'connecting';
  $('btn').textContent = active ? 'Stop streaming' : 'Stream to nearest NOVA';
  $('btn').classList.toggle('stop', active);
  $('status').textContent = st.detail + (active && st.title ? ' — ' + st.title : '');
  if (active && typeof st.local === 'boolean') $('local').checked = st.local;
  if (active && typeof st.video === 'boolean') { $('video').checked = st.video; $('source').value = st.source; }
  $('control').checked = active && !!st.control;
  $('control').disabled = !(st.status === 'live' && st.video && st.source === 'tab') && !st.control;
  if (active && st.controlError) $('status').textContent += '. ' + st.controlError;
  if (active && st.videoError) $('status').textContent += '. ' + st.videoError;
}
function parseLan() {
  const raw = ($('lan').value || '').trim();
  if (!raw) return null;
  const m = raw.match(/^([A-Za-z0-9.\-]+)(?::(\d+))?$/);
  if (!m) return null;
  return { host: m[1], port: m[2] ? +m[2] : 8931 };
}
chrome.storage.local.get(['code', 'local', 'source', 'lan']).then((v) => {
  $('code').value = v.code || ''; $('local').checked = !!v.local; $('source').value = v.source || 'tab';
  $('lan').value = v.lan || '';
  chrome.storage.session.get('state').then((r) => {
    render(r.state);
    // No code, no toggle: opening the popup streams this tab to the nearest NOVA.
    if (!(r.state && (r.state.status === 'live' || r.state.status === 'connecting'))) startNearest();
  });
});
chrome.storage.session.onChanged.addListener((c) => c.state && render(c.state.newValue));
$('local').onchange = () => {
  chrome.storage.local.set({ local: $('local').checked });
  if (active) chrome.runtime.sendMessage({ to: 'background', cmd: 'local', on: $('local').checked });
};
$('video').onchange = $('source').onchange = () => {
  chrome.storage.local.set({ source: $('source').value });
  if (active) chrome.runtime.sendMessage({ to: 'background', cmd: 'video', on: $('video').checked, source: $('source').value });
};
$('control').onchange = () =>
  chrome.runtime.sendMessage({ to: 'background', cmd: 'control', on: $('control').checked });
async function startNearest(code) {
  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  chrome.runtime.sendMessage({ to: 'background', cmd: 'start', tabId: tab.id, code, lan: parseLan(), auto: !code, local: $('local').checked, video: $('video').checked, source: $('source').value, title: tab.title });
}
$('btn').onclick = async () => {
  if (active) return chrome.runtime.sendMessage({ to: 'background', cmd: 'stop' });
  const code = $('code').value.trim().toUpperCase();
  if (!code) return startNearest();
  if (!/^[A-Z0-9]{8}$/.test(code)) return ($('status').textContent = 'Enter the 8-character code, or leave it empty for the nearest NOVA.');
  chrome.storage.local.set({ code });
  chrome.storage.local.set({ lan: ($('lan').value || '').trim() });
  startNearest(code);
};
