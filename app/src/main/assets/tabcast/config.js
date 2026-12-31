// Must match extension/config.js. {} = PeerJS free public signaling server.
const TABCAST_PEER_OPTIONS = {};

// Nearby rendezvous (must match the other config.js). Phone and computer on
// the same network share one public IP; its hash names a few well-known
// peer slots so the extension can find the nearest receiver with no code.
async function tabcastNearIds() {
  let ip = '';
  for (const u of ['https://api.ipify.org?format=json', 'https://api64.ipify.org?format=json']) {
    try {
      const ac = new AbortController();
      const kill = setTimeout(() => ac.abort(), 6000);
      const r = await fetch(u, { cache: 'no-store', signal: ac.signal })
        .finally(() => clearTimeout(kill));
      ip = (await r.json()).ip || '';
      if (ip) break;
    } catch {}
  }
  if (!ip) throw new Error('no ip');
  const buf = await crypto.subtle.digest('SHA-256', new TextEncoder().encode('novatc1|' + ip));
  const h = Array.from(new Uint8Array(buf), (b) => b.toString(16).padStart(2, '0')).join('').slice(0, 20);
  return [0, 1, 2, 3].map((n) => 'tcnear-' + h + '-' + n);
}
