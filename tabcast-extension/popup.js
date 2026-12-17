const $ = (id) => document.getElementById(id);
let active = false;
function render(st = { status: 'idle', detail: 'Not streaming' }) {
  active = st.status === 'live' || st.status === 'connecting';
  $('btn').textContent = active ? 'Stop streaming' : 'Stream this tab';
  $('btn').classList.toggle('stop', active);
  $('status').textContent = st.detail + (active && st.title ? ' — ' + st.title : '');
  if (active && typeof st.local === 'boolean') $('local').checked = st.local;
  if (active && typeof st.video === 'boolean') { $('video').checked = st.video; $('source').value = st.source; }
  $('control').checked = active && !!st.control;
  $('control').disabled = !(st.status === 'live' && st.video && st.source === 'tab') && !st.control;
  if (active && st.controlError) $('status').textContent += '. ' + st.controlError;
  if (active && st.videoError) $('status').textContent += '. ' + st.videoError;
}
chrome.storage.local.get(['code', 'local', 'source']).then((v) => {
  $('code').value = v.code || ''; $('local').checked = !!v.local; $('source').value = v.source || 'tab';
  chrome.storage.session.get('state').then((r) => render(r.state));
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
$('btn').onclick = async () => {
  if (active) return chrome.runtime.sendMessage({ to: 'background', cmd: 'stop' });
  const code = $('code').value.trim().toUpperCase();
  if (!/^[A-Z0-9]{8}$/.test(code)) return ($('status').textContent = 'Enter the 8-character code from your phone.');
  chrome.storage.local.set({ code });
  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  chrome.runtime.sendMessage({ to: 'background', cmd: 'start', tabId: tab.id, code, local: $('local').checked, video: $('video').checked, source: $('source').value, title: tab.title });
};
