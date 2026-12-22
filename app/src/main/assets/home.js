/* NOVA Home — view layer only. Native shell owns gestures arbitration, dock, drawer, wallpaper.
 *
 * JS -> Java : window.Nova (addJavascriptInterface), fire-and-forget:
 *   Nova.openApp(pkg, cls) | Nova.openDrawer() | Nova.openSettings() | Nova.itemMenu(pkg, cls, x, y)
 *   Nova.swipeLock(bool)   // optional: tell native a horizontal page drag is active
 * Java -> JS : window.NovaHome (Nova is taken by the Java object, so receivers live here):
 *   NovaHome.setApps([{label,pkg,cls,icon}]) | setClock("18:44","Mon, Dec 21")
 *   NovaHome.setAccent("#FFB224") | setWallpaperDim(0..75) | pause() | resume()
 */
(function () {
  'use strict';
  var $ = function (id) { return document.getElementById(id); };
  var root = document.documentElement;
  var apps = [], filtered = null;
  var page = 0, pages = 1, perPage = 16, cols = 4;
  var clockEl = $('clock'), dateEl = $('date'), railEl = $('rail');
  var track = $('track'), pager = $('pager'), dotsEl = $('dots');
  var q = $('q'), resultsEl = $('results');
  var timer = 0, running = true, baseDate = '';

  function bridge(fn) {
    try { var N = window.Nova; if (N && N[fn]) N[fn].apply(N, Array.prototype.slice.call(arguments, 1)); } catch (e) {}
  }

  /* ---------------- clock ---------------- */
  var DAYS = ['SUN','MON','TUE','WED','THU','FRI','SAT'];
  var MONS = ['JAN','FEB','MAR','APR','MAY','JUN','JUL','AUG','SEP','OCT','NOV','DEC'];
  function two(n) { return n < 10 ? '0' + n : '' + n; }
  function buildRail() {
    var h = '';
    for (var i = 0; i < 24; i++) h += '<i></i>';
    railEl.innerHTML = h;
  }
  function tick() {
    var d = new Date(), hr = d.getHours();
    var t = two(hr) + ':' + two(d.getMinutes());
    if (clockEl.textContent !== t) {
      clockEl.textContent = t;
      var dots = railEl.children;
      for (var i = 0; i < 24; i++) dots[i].className = i < hr ? 'on' : (i === hr ? 'now' : '');
    }
    var ds = DAYS[d.getDay()] + ' &middot; <b>' + two(d.getDate()) + ' ' + MONS[d.getMonth()] + '</b>';
    if (dateEl.getAttribute('data-k') !== ds) { dateEl.setAttribute('data-k', ds); dateEl.innerHTML = ds; }
  }
  function loop() {
    tick();
    var d = new Date();
    timer = setTimeout(loop, 60000 - (d.getSeconds() * 1000 + d.getMilliseconds()) + 50);
  }

  /* ---------------- layout / paging ---------------- */
  function computeLayout() {
    var h = pager.clientHeight, w = pager.clientWidth;
    var landscape = w > h;
    cols = 4;
    var rowH = landscape ? 76 : 80;
    var rows = Math.max(1, Math.floor(h / rowH));
    perPage = cols * rows;
    track.style.setProperty('--rows', rows);
  }
  function el(tag, cls) { var e = document.createElement(tag); if (cls) e.className = cls; return e; }
  function render() {
    computeLayout();
    var list = apps;
    pages = Math.max(1, Math.ceil(list.length / perPage));
    if (page >= pages) page = pages - 1;
    var frag = document.createDocumentFragment();
    for (var p = 0; p < pages; p++) {
      var pg = el('div', 'page');
      var slice = list.slice(p * perPage, (p + 1) * perPage);
      for (var i = 0; i < slice.length; i++) {
        var a = slice[i], b = el('button', 'app');
        b.setAttribute('data-i', p * perPage + i);
        var im = el('img'); im.src = a.icon || ''; im.alt = ''; im.decoding = 'async'; b.appendChild(im);
        var s = el('span'); s.textContent = a.label; b.appendChild(s);
        pg.appendChild(b);
      }
      frag.appendChild(pg);
    }
    track.innerHTML = '';
    track.appendChild(frag);
    var dh = '';
    for (var k = 0; k < pages; k++) dh += '<i' + (k === page ? ' class="on"' : '') + '></i>';
    dotsEl.innerHTML = dh;
    dotsEl.style.visibility = pages > 1 ? '' : 'hidden';
    $('appCount').textContent = list.length;
    setX(-page * pager.clientWidth, false);
  }
  function setX(x, anim) {
    track.classList.toggle('snap', !!anim);
    track.style.transform = 'translate3d(' + x + 'px,0,0)';
  }
  function goPage(n, anim) {
    page = Math.max(0, Math.min(pages - 1, n));
    setX(-page * pager.clientWidth, anim !== false);
    var d = dotsEl.children;
    for (var i = 0; i < d.length; i++) d[i].className = i === page ? 'on' : '';
  }

  /* ---------------- touch: horizontal page drag, tap, long-press ---------------- */
  var st = null, LP = 450, SLOP = 10;
  pager.addEventListener('pointerdown', function (e) {
    if (st) return;
    var tgt = e.target.closest ? e.target.closest('.app') : null;
    st = { id: e.pointerId, x: e.clientX, y: e.clientY, t: Date.now(), x0: e.clientX, tgt: tgt, drag: false, lp: 0, vx: 0, lx: e.clientX, lt: Date.now() };
    if (tgt) {
      tgt.classList.add('press');
      st.lp = setTimeout(function () {
        if (!st || st.drag) return;
        var a = apps[+tgt.getAttribute('data-i')];
        tgt.classList.remove('press');
        st.fired = true;
        if (a) bridge('itemMenu', a.pkg, a.cls, Math.round(st.x), Math.round(st.y));
      }, LP);
    }
    try { pager.setPointerCapture(e.pointerId); } catch (x) {}
  });
  pager.addEventListener('pointermove', function (e) {
    if (!st || e.pointerId !== st.id) return;
    var dx = e.clientX - st.x0, dy = e.clientY - st.y;
    if (!st.drag) {
      if (Math.abs(dx) > SLOP && Math.abs(dx) > Math.abs(dy)) {
        st.drag = true; clearTimeout(st.lp);
        if (st.tgt) st.tgt.classList.remove('press');
        bridge('swipeLock', true);
      } else return;
    }
    var now = Date.now();
    st.vx = (e.clientX - st.lx) / Math.max(1, now - st.lt); st.lx = e.clientX; st.lt = now;
    var w = pager.clientWidth, x = -page * w + dx;
    if ((page === 0 && dx > 0) || (page === pages - 1 && dx < 0)) x = -page * w + dx * 0.3; /* edge resistance */
    setX(x, false);
  });
  function end(e) {
    if (!st || (e && e.pointerId !== st.id)) return;
    clearTimeout(st.lp);
    var s = st; st = null;
    if (s.tgt) s.tgt.classList.remove('press');
    if (s.drag) {
      bridge('swipeLock', false);
      var dx = (e ? e.clientX : s.lx) - s.x0, w = pager.clientWidth, n = page;
      if (dx < -w * 0.12 || s.vx < -0.35) n = page + 1; else if (dx > w * 0.12 || s.vx > 0.35) n = page - 1;
      goPage(n, true);
      return;
    }
    if (s.fired || !s.tgt || (e && e.type === 'pointercancel')) return;
    var a = apps[+s.tgt.getAttribute('data-i')];
    if (a) bridge('openApp', a.pkg, a.cls);
  }
  pager.addEventListener('pointerup', end);
  pager.addEventListener('pointercancel', end);

  /* ---------------- search ---------------- */
  function esc(s) { return s.replace(/[&<>]/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;' }[c]; }); }
  function runSearch() {
    var v = q.value.trim().toLowerCase();
    document.body.classList.toggle('searching', document.activeElement === q || v.length > 0);
    resultsEl.setAttribute('aria-hidden', v ? 'false' : 'true');
    if (!v) { resultsEl.innerHTML = '<div class="hint"><span>TYPE TO FILTER</span><span>' + apps.length + ' APPS</span></div>'; return; }
    var hits = [];
    for (var i = 0; i < apps.length && hits.length < 7; i++) {
      var l = apps[i].label.toLowerCase(), at = l.indexOf(v);
      if (at >= 0) hits.push({ a: apps[i], at: at, w: at === 0 ? 0 : (l.charAt(at - 1) === ' ' ? 1 : 2) });
    }
    hits.sort(function (x, y) { return x.w - y.w || x.a.label.localeCompare(y.a.label); });
    var h = '<div class="hint"><span>' + hits.length + ' RESULT' + (hits.length === 1 ? '' : 'S') + '</span><span>ENTER TO OPEN</span></div>';
    if (!hits.length) h += '<div class="none">No match</div>';
    for (var j = 0; j < hits.length; j++) {
      var a = hits[j].a, at2 = hits[j].at, lab = a.label;
      h += '<button class="row" data-i="' + apps.indexOf(a) + '"><img alt="" src="' + a.icon + '"><span>' +
        esc(lab.slice(0, at2)) + '<mark>' + esc(lab.slice(at2, at2 + v.length)) + '</mark>' + esc(lab.slice(at2 + v.length)) +
        '</span><span class="go">OPEN</span></button>';
    }
    resultsEl.innerHTML = h;
  }
  q.addEventListener('focus', runSearch);
  q.addEventListener('input', runSearch);
  q.addEventListener('blur', function () { setTimeout(runSearch, 0); });
  q.addEventListener('keydown', function (e) {
    if (e.key === 'Enter') { var r = resultsEl.querySelector('.row'); if (r) { var a = apps[+r.getAttribute('data-i')]; if (a) { bridge('openApp', a.pkg, a.cls); clearSearch(); } } }
  });
  function clearSearch() { q.value = ''; q.blur(); runSearch(); }
  $('qx').addEventListener('click', clearSearch);
  resultsEl.addEventListener('click', function (e) {
    var r = e.target.closest && e.target.closest('.row'); if (!r) return;
    var a = apps[+r.getAttribute('data-i')]; if (a) { bridge('openApp', a.pkg, a.cls); clearSearch(); }
  });

  /* ---------------- tiles ---------------- */
  $('tApps').addEventListener('click', function () { goPage(0); });
  $('tDrawer').addEventListener('click', function () { bridge('openDrawer'); });
  $('tSet').addEventListener('click', function () { bridge('openSettings'); });

  /* ---------------- Java -> JS ---------------- */
  window.NovaHome = {
    setApps: function (list) { apps = list || []; render(); runSearch(); },
    setClock: function (hhmm, date) { baseDate = date || ''; tick(); },
    setAccent: function (c) { if (/^#[0-9a-fA-F]{6}$/.test(c)) root.style.setProperty('--accent', c); },
    setWallpaperDim: function (n) { $('scrim').style.opacity = Math.max(0, Math.min(75, +n || 0)) / 100; },
    pause: function () { running = false; clearTimeout(timer); },
    resume: function () { if (running && timer) return; running = true; clearTimeout(timer); loop(); goPage(page, false); }
  };
  document.addEventListener('visibilitychange', function () {
    if (document.hidden) window.NovaHome.pause(); else window.NovaHome.resume();
  });
  var lw = 0, lh = 0;
  window.addEventListener('resize', function () {
    if (islOpen && lh > 0 && window.innerHeight < lh * 0.8) springToIsland('pill');
    if (pager.clientWidth === lw && pager.clientHeight === lh) return; /* real layout change only (rotation, IME) */
    lw = pager.clientWidth; lh = pager.clientHeight;
    var n = page; render(); goPage(n, false);
  });
  document.addEventListener('contextmenu', function (e) { e.preventDefault(); });

  /* ---------------- HTML island v4: JS spring morph (bezel -> pill -> expanded) ---------------- */
  var islWrap = $('islandWrap'), islBox = $('island'), islPillRow = $('islPillRow'),
      islIcon = $('islIcon'), islTitle = $('islTitle'), islDetail = $('islDetail'),
      islPanelTitle = $('islPanelTitle'), islPanelDetail = $('islPanelDetail'),
      islArt = $('islArt'), islPrevLine = $('islPrevLine'), islLine = $('islLine'),
      islNextLine = $('islNextLine'), islWave = $('islWave'),
      islCur = $('islCur'), islDur = $('islDur'), islPlay = $('islPlay'),
      islEq = $('islEq'),
      islCustom = $('islCustom'), islReplyRow = $('islReplyRow'),
      islChargeEl = $('islCharge'), islHeroTitle = $('islHeroTitle'),
      islHeroIcon = $('islHeroIcon'), islHeroDot = $('islHeroDot');
  var islChargeCanvas = $('islChargeCanvas');
  var islChargeCtx = islChargeCanvas ? islChargeCanvas.getContext('2d') : null;
  var islChargeGrad = null, islChargeGradKey = '';
  var islCtx = islWave ? islWave.getContext('2d') : null;
  var islOpen = false, islData = null, islKindSel = null, islPhase = 0, islWaveRaf = 0,
      islWaveDrag = false, islSeekFrac = 0, islPosMs = 0, islDurMs = 0,
      islPlaying = false, islPkg = '', islAccent = '#FFB224', islCustomKey = '', islIdleTimer = 0,
      islSpringRaf = 0, islPrevKind = '', islChargePhase = 0, islChargeRaf = 0,
      islChargePct = -1, islChargeLast = 0, islLastLine = '';
  var KIND_ICON = { charging: '\u26A1', music: '\u266A', timer: '\u25F7', notification: '\u25CF', recording: '\u25CF', battery: '\u25B0' };
  var _sa4 = window.NovaHome.setAccent;
  window.NovaHome.setAccent = function (c) { if (_sa4) _sa4(c); islAccent = c || islAccent; };
  function setLine(el, txt) { if (!el) return; el.textContent = txt || ''; el.style.display = txt ? '' : 'none'; }
  function fmtClock(ms) { var s = Math.max(0, Math.round(ms / 1000)); return Math.floor(s / 60) + ':' + ('0' + (s % 60)).slice(-2); }
  function armIslIdle() {
    clearTimeout(islIdleTimer);
    islIdleTimer = setTimeout(function () { if (!islOpen) springToIsland('merged'); }, 5000);
  }
  /* Spring morph: measure the natural size in the target state, then
     integrate width/height/radius springs (underdamped = overshoot)
     and write explicit sizes each frame. Works on any WebView
     version — no reliance on CSS size transitions. */
  function springToIsland(state) {
    var startW = islBox.offsetWidth, startH = islBox.offsetHeight;
    if (startW <= 0 || startH <= 0) {
      islOpen = state === 'panel';
      islWrap.classList.toggle('open', islOpen);
      islWrap.classList.toggle('merged', state === 'merged');
      return;
    }
    var startR = parseFloat(getComputedStyle(islBox).borderRadius) || 999;
    if (startR > startH / 2 + 1) startR = startH / 2;
    var wasOpen = islWrap.classList.contains('open');
    islOpen = state === 'panel';
    if (islOpen && islWrap.getAttribute('data-kind') === 'charging') ensureChargeLoop();
    if (islOpen) clearTimeout(islIdleTimer); else armIslIdle();
    cancelAnimationFrame(islSpringRaf);
    islWrap.classList.add('morphing');
    islWrap.classList.remove('settled');
    /* Measure the natural target size with classes in their END state.
       All synchronous (no paint in between) and CSS no longer transitions
       width/height/grid rows (v6 CSS), so this reads the true pill/panel/
       circle size instead of a mid-transition value. */
    islBox.style.width = ''; islBox.style.height = ''; islBox.style.borderRadius = '';
    islWrap.classList.toggle('open', islOpen);
    islWrap.classList.toggle('merged', state === 'merged');
    var natW = islBox.offsetWidth, natH = islBox.offsetHeight;
    if (!natW || !natH) return;
    var tgtR = state === 'merged' ? 15 : (state === 'panel' ? 26 : 999);
    function finish() {
      islBox.style.width = ''; islBox.style.height = ''; islBox.style.borderRadius = '';
      islWrap.classList.remove('morphing');
      islWrap.classList.remove('morphfreeze');
      if (islOpen) islWrap.classList.add('settled');
      islWrap.classList.toggle('open', islOpen);
      islWrap.classList.toggle('merged', state === 'merged');
      var pi = $('islandPanelInner'); if (pi) pi.style.opacity = '';
      islSpringRaf = 0;
    }
    if (Math.abs(natW - startW) < 1 && Math.abs(natH - startH) < 1) { finish(); return; }
    /* Restore the FROM-state layout for the duration of the morph so the
       panel stays laid out and simply clips inside the shrinking surface
       (pill -> seek reverse), instead of vanishing up front. First paint
       after this block already shows start size = pre-tap appearance. */
    if (state !== 'panel') {
      islWrap.classList.toggle('merged', false);
      islWrap.classList.toggle('open', wasOpen);
    }
    islBox.style.width = startW + 'px';
    islBox.style.height = startH + 'px';
    islBox.style.borderRadius = startR + 'px';
    /* One synchronized underdamped spring drives width+height+radius
       together. Native island tuning (CLAUDE.md 5.3): expand zeta .62,
       collapse .82, merge 1.0. Substepped integration stays accurate
       and lands on time even at low fps; failsafe finish at 900ms. */
    var K = 320, zeta = state === 'panel' ? 0.62 : (state === 'merged' ? 1.0 : 0.82);
    var C = 2 * zeta * Math.sqrt(K);
    var panelInner = $('islandPanelInner');
    var p = 0, pv = 0, last = performance.now(), t0 = last;
    var freezeApplied = false, frameSkip = false;
    function step(now) {
      var dtMs = Math.min(100, Math.max(1, now - last)); last = now;
      var dt = dtMs / 1000, n = Math.max(1, Math.ceil(dt / 0.008)), h = dt / n, i, a;
      for (i = 0; i < n; i++) { a = -K * (p - 1) - C * pv; pv += a * h; p += pv * h; }
      var done = (Math.abs(p - 1) < 0.01 && Math.abs(pv) < 0.12) || (now - t0 > 750);
      if (done) { finish(); return; }
      /* Slow frames (low-end WebView): skip alternate style writes — the
         integration above still advances by real timestamps, so timing
         is preserved while layout/paint cost per frame is halved. */
      if (dtMs > 40) {
        frameSkip = !frameSkip;
        if (frameSkip) { islSpringRaf = requestAnimationFrame(step); return; }
      }
      if (state === 'panel' && !freezeApplied) {
        freezeApplied = true;
        islWrap.classList.add('morphfreeze');
      }
      var w = startW + (natW - startW) * p;
      var hh = startH + (natH - startH) * p;
      var r = startR + (tgtR - startR) * p;
      var rCap = Math.max(15, hh / 2);
      islBox.style.width = Math.max(30, w) + 'px';
      islBox.style.height = Math.max(28, hh) + 'px';
      islBox.style.borderRadius = Math.max(15, Math.min(rCap + 80, r)) + 'px';
      if (panelInner) panelInner.style.opacity = state === 'panel'
        ? String(Math.max(0, Math.min(1, p * 1.6))) : '';
      islSpringRaf = requestAnimationFrame(step);
    }
    islSpringRaf = requestAnimationFrame(step);
  }
  /* Wavy ribbon seek bar: both edges follow the sine (no flat top/bottom
     anywhere) — faint ribbon for the track, accent ribbon for the played
     part, white dot riding the centerline at the head. */
  function drawWave() {
    if (!islCtx) return;
    var w = islWave.width, h = islWave.height, cy = h / 2, amp = h * 0.22, lam = Math.max(70, w / 5);
    var thick = h * 0.40;
    function waveY(x) { return cy + Math.sin((x / lam) * Math.PI * 2 + islPhase * Math.PI * 2) * amp; }
    var headX = islSeekFrac * w, step = lam / 8, x;
    islCtx.clearRect(0, 0, w, h);
    function ribbon(x1, x2) {
      islCtx.beginPath();
      islCtx.moveTo(x1, waveY(x1) - thick / 2);
      for (x = x1 + step; x < x2; x += step) islCtx.lineTo(x, waveY(x) - thick / 2);
      islCtx.lineTo(x2, waveY(x2) - thick / 2);
      islCtx.lineTo(x2, waveY(x2) + thick / 2);
      for (x = x2 - step; x > x1; x -= step) islCtx.lineTo(x, waveY(x) + thick / 2);
      islCtx.lineTo(x1, waveY(x1) + thick / 2);
      islCtx.closePath();
    }
    ribbon(0, w);
    islCtx.fillStyle = 'rgba(255,255,255,0.16)';
    islCtx.fill();
    ribbon(0, headX);
    islCtx.fillStyle = islAccent;
    islCtx.fill();
    islCtx.beginPath();
    islCtx.arc(headX, waveY(headX), Math.max(5, h * 0.16), 0, 6.28318);
    islCtx.fillStyle = '#fff';
    islCtx.fill();
  }
  function waveLoop() {
    if (islWrap.getAttribute('data-kind') !== 'music') { islWaveRaf = 0; return; }
    if (islWrap.classList.contains('morphing')) { islWaveRaf = requestAnimationFrame(waveLoop); return; }
    islPhase = (islPhase + 0.012) % 1;
    if (islPlaying && !islWaveDrag) {
      islPosMs += 33;
      if (islDurMs > 0 && islPosMs >= islDurMs) islPosMs = 0;
      if (islDurMs > 0) islSeekFrac = islPosMs / islDurMs;
      if (islCur) islCur.textContent = fmtClock(islPosMs);
    }
    drawWave();
    islWaveRaf = requestAnimationFrame(waveLoop);
  }
  function ensureWaveLoop() { if (!islWaveRaf) islWaveRaf = requestAnimationFrame(waveLoop); }

  /* Charging liquid (native ChargingWaveView port): dark base, vertical
     gradient, two sine layers clipped at the level surface, rising
     bubbles, big % left, V/W/temp stats right with bolt/wave/thermo icons. */
  function rrPath(ctx, x, y, w, h, r) {
    ctx.beginPath(); ctx.moveTo(x + r, y);
    ctx.arcTo(x + w, y, x + w, y + h, r); ctx.arcTo(x + w, y + h, x, y + h, r);
    ctx.arcTo(x, y + h, x, y, r); ctx.arcTo(x, y, x + w, y, r); ctx.closePath();
  }
  function chargeWavePath(ctx, w, h, surfaceY, ph, amp) {
    var lam = w / 2.2, step = lam / 4, x;
    ctx.beginPath(); ctx.moveTo(0, surfaceY + Math.sin(ph * 6.28318) * amp);
    for (x = step; x <= w; x += step) ctx.lineTo(x, surfaceY + Math.sin((x / lam) * 6.28318 + ph * 6.28318) * amp);
    ctx.lineTo(w, h); ctx.lineTo(0, h); ctx.closePath();
  }
  function drawCharge() {
    if (!islChargeCtx || !islChargeCanvas) return;
    var ctx = islChargeCtx, w = islChargeCanvas.clientWidth || 360, h = islChargeCanvas.clientHeight || 118;
    var S = islChargeCanvas.width / w;
    ctx.setTransform(S, 0, 0, S, 0, 0);
    ctx.save(); rrPath(ctx, 0, 0, w, h, 26); ctx.clip();
    ctx.fillStyle = '#0B3D24'; ctx.fillRect(0, 0, w, h);
    var gk = w + 'x' + h;
    if (!islChargeGrad || islChargeGradKey !== gk) {
      islChargeGrad = ctx.createLinearGradient(0, 0, 0, h);
      islChargeGrad.addColorStop(0, '#63D68E'); islChargeGrad.addColorStop(1, '#0E7A3D');
      islChargeGradKey = gk;
    }
    ctx.fillStyle = islChargeGrad;
    var level = islChargePct >= 0 ? islChargePct / 100 : 0;
    var surfaceY = h * (0.84 - level * 0.62);
    ctx.globalAlpha = 90 / 255; chargeWavePath(ctx, w, h, surfaceY + 3, islChargePhase + 1.7, 5); ctx.fill();
    ctx.globalAlpha = 1; chargeWavePath(ctx, w, h, surfaceY, islChargePhase, 4); ctx.fill();
    ctx.fillStyle = 'rgba(255,255,255,0.4)';
    for (var i = 0; i < 9; i++) {
      var bx = ((i * 37 + 13) % 97) / 97 * w, cyc = (islChargePhase * 0.9 + i * 0.173) % 1;
      ctx.beginPath(); ctx.arc(bx, h - cyc * h, 2 + (i % 3), 0, 6.28318); ctx.fill();
    }
    var cd = (islData && islData.kinds && islData.kinds.charging) ? islData.kinds.charging : (islData || {});
    ctx.fillStyle = '#fff';
    ctx.font = '700 13px system-ui, sans-serif'; ctx.fillText('Charging', 16, 24);
    ctx.font = '800 36px system-ui, sans-serif'; ctx.fillText(islChargePct >= 0 ? islChargePct + '%' : '--%', 16, 64);
    ctx.font = '400 12px system-ui, sans-serif'; ctx.fillText('Charging', 16, h - 14);
    var sx = w * 0.58;
    ctx.font = '700 14px system-ui, sans-serif';
    ctx.beginPath();
    ctx.moveTo(sx + 7.15, 14); ctx.lineTo(sx + 1.04, 20.76); ctx.lineTo(sx + 4.94, 20.76);
    ctx.lineTo(sx + 3.64, 27); ctx.lineTo(sx + 10.66, 19.46); ctx.lineTo(sx + 6.5, 19.46); ctx.closePath(); ctx.fill();
    ctx.fillText(cd.volts || '-- V', sx + 16, 25);
    ctx.strokeStyle = '#fff'; ctx.lineWidth = 1.5; ctx.beginPath();
    ctx.moveTo(sx, 37); ctx.lineTo(sx + 3.25, 37); ctx.lineTo(sx + 5.2, 33);
    ctx.lineTo(sx + 7.8, 41); ctx.lineTo(sx + 9.75, 37); ctx.lineTo(sx + 13, 37); ctx.stroke();
    ctx.fillText(cd.watts || '-- W', sx + 16, 45);
    rrPath(ctx, sx + 2, 53, 5, 11, 2.5); ctx.stroke();
    ctx.beginPath(); ctx.arc(sx + 4.5, 65, 3.5, 0, 6.28318); ctx.fill();
    ctx.fillText(cd.temp || '--\u00B0C', sx + 16, 65);
    ctx.restore();
  }
  function chargeLoop(ts) {
    if (islWrap.getAttribute('data-kind') !== 'charging' || !islOpen) { islChargeRaf = 0; return; }
    if (islWrap.classList.contains('morphing')) { islChargeRaf = requestAnimationFrame(chargeLoop); return; }
    var dt = Math.min(100, Math.max(1, ts - (islChargeLast || ts))); islChargeLast = ts;
    islChargePhase = (islChargePhase + dt / 2600) % 1;
    drawCharge();
    islChargeRaf = requestAnimationFrame(chargeLoop);
  }
  function ensureChargeLoop() { if (!islChargeRaf) islChargeRaf = requestAnimationFrame(chargeLoop); }
  function waveSeekFromEvent(e) {
    var r = islWave.getBoundingClientRect();
    var f = (e.clientX - r.left) / r.width;
    f = Math.max(0, Math.min(1, f));
    islSeekFrac = f;
    islPosMs = Math.round(f * islDurMs);
    if (islCur) islCur.textContent = fmtClock(islPosMs);
    drawWave();
  }
  if (islWave) {
    islWave.addEventListener('pointerdown', function (e) {
      islWaveDrag = true;
      try { islWave.setPointerCapture(e.pointerId); } catch (x) {}
      waveSeekFromEvent(e);
    });
    islWave.addEventListener('pointermove', function (e) { if (islWaveDrag) waveSeekFromEvent(e); });
    islWave.addEventListener('pointerup', function () { if (islWaveDrag) { islWaveDrag = false; bridge('seekTo', islSeekFrac); } });
    islWave.addEventListener('pointercancel', function () { islWaveDrag = false; });
  }
  function onBtn(id, fn) { var b = $(id); if (b) b.addEventListener('click', fn); }
  onBtn('islPrev', function () { bridge('prev'); });
  onBtn('islNext', function () { bridge('next'); });
  onBtn('islPlay', function () {
    if (islWrap.getAttribute('data-kind') === 'timer') bridge('timerToggle'); else bridge('playPause');
  });
  onBtn('islStop', function () { bridge('stopIsland'); });
  onBtn('islOpen', function () { bridge('openPackage', islPkg); });
  onBtn('islCycle', function () { bridge('cycleIsland', 1); });
  onBtn('islQuick', function () { openQcHtml(); });
  onBtn('islDismiss', function () { bridge('dismissNotification'); });
  onBtn('islReplyBtn', function () {
    if (!islReplyRow) return;
    var op = islReplyRow.style.display === 'flex';
    islReplyRow.style.display = op ? 'none' : 'flex';
    if (!op) { var inp = $('islReply'); if (inp) inp.focus(); }
  });
  onBtn('islSend', function () {
    var inp = $('islReply');
    if (inp && inp.value) { bridge('reply', inp.value); inp.value = ''; }
  });
  var islSwipeFired = false, islDownX = 0, islDownY = 0, islLpTimer = 0;
  islPillRow.addEventListener('pointerdown', function (e) {
    islDownX = e.clientX; islDownY = e.clientY; islSwipeFired = false;
    clearTimeout(islLpTimer);
    islLpTimer = setTimeout(function () { islSwipeFired = true; bridge('hideIsland'); }, 2000);
  });
  islPillRow.addEventListener('pointerup', function (e) {
    clearTimeout(islLpTimer);
    var dx = e.clientX - islDownX, dy = e.clientY - islDownY;
    if (Math.abs(dx) > 40 && Math.abs(dx) > Math.abs(dy) * 1.2) {
      islSwipeFired = true;
      var cur = islWrap.getAttribute('data-kind');
      if (cur === 'notification') {
        bridge('cycleIsland', dx < 0 ? 1 : -1);
      } else if (islData && islData.order && islData.order.length > 1) {
        var idx = islData.order.indexOf(cur);
        islKindSel = islData.order[(idx + (dx < 0 ? 1 : -1) + islData.order.length) % islData.order.length];
        renderIsland();
      } else {
        bridge('cycleIsland', dx < 0 ? 1 : -1);
      }
    } else if (dy > 40 && dy > Math.abs(dx) * 1.4) {
      islSwipeFired = true;
    }
  });
  islPillRow.addEventListener('pointercancel', function () { clearTimeout(islLpTimer); });
  islPillRow.addEventListener('click', function (e) {
    e.stopPropagation();
    if (islSwipeFired) { islSwipeFired = false; return; }
    if (islWrap.classList.contains('merged')) {
      springToIsland('pill');
    } else if (islOpen) {
      springToIsland('pill');
    } else {
      springToIsland('panel');
    }
  });
  islBox.addEventListener('click', function (e) {
    if (!islOpen) return;
    var t = e.target;
    if (t.closest && t.closest('button,input,canvas,#islCustom,#islReplyRow')) return;
    springToIsland('pill');
  });
  /* Swipe-down anywhere on the island surface (pill, expanded panel,
     merged circle) opens QC. The pillrow has its own tracker; this
     catches the rest of the surface and defers to it via islSwipeFired. */
  var islSwipeStart = null, qcScrubbing = false;
  function qcScrubEnd(commit) {
    if (!qcScrubbing) return;
    qcScrubbing = false;
    if (qcPanel) { qcPanel.classList.remove('scrubbing'); qcPanel.style.removeProperty('--qcDragY'); }
    if (qcScrim) { qcScrim.classList.remove('scrubbing'); qcScrim.style.opacity = ''; }
    if (commit) openQcHtml();
  }
  islBox.addEventListener('pointerdown', function (e) {
    var t = e.target;
    var interactive = !!(t && t.closest && t.closest('button,input,#islWave'));
    islSwipeStart = { x: e.clientX, y: e.clientY, id: e.pointerId, interactive: interactive, ly: e.clientY, lt: e.timeStamp, vy: 0, dy: 0 };
  });
  islBox.addEventListener('pointermove', function (e) {
    var s = islSwipeStart;
    if (!s || e.pointerId !== s.id || s.interactive || qcOpen) return;
    var dy = e.clientY - s.y, dx = e.clientX - s.x;
    s.dy = dy;
    var dt = e.timeStamp - s.lt;
    if (dt > 0) { s.vy = (e.clientY - s.ly) / dt; s.ly = e.clientY; s.lt = e.timeStamp; }
    if (!qcScrubbing && dy > 24 && Math.abs(dx) < dy * 0.7) {
      qcScrubbing = true;
      if (qcPanel) qcPanel.classList.add('scrubbing');
      if (qcScrim) qcScrim.classList.add('scrubbing');
      islSwipeFired = true;
    }
    if (qcScrubbing) {
      if (qcPanel) qcPanel.style.setProperty('--qcDragY', dy + 'px');
      if (qcScrim) qcScrim.style.opacity = String(Math.min(0.45, Math.max(0, dy) / 400));
    }
  });
  islBox.addEventListener('pointerup', function (e) {
    var s = islSwipeStart;
    if (!s || e.pointerId !== s.id) return;
    var dy = e.clientY - s.y, vy = s.vy || 0, sx = s.x;
    islSwipeStart = null;
    if (qcScrubbing) {
      islSwipeFired = true;
      qcScrubEnd(dy > 56 || vy > 0.45);
      setTimeout(function () { islSwipeFired = false; }, 450);
      return;
    }
    if (islSwipeFired) return;
    if (dy > 36 && dy > Math.abs(e.clientX - sx) * 1.3) {
      islSwipeFired = true;
      openQcHtml();
      setTimeout(function () { islSwipeFired = false; }, 450);
    }
  });
  islBox.addEventListener('pointercancel', function (e) {
    if (islSwipeStart && e.pointerId === islSwipeStart.id) islSwipeStart = null;
    qcScrubEnd(false);
  });
  function renderIsland() {
    var s = islData || {};
    var kinds = s.kinds || null;
    var kind = null;
    if (kinds) {
      if (islKindSel && kinds[islKindSel]) kind = islKindSel;
      else if (s.kind && kinds[s.kind]) kind = s.kind;
      else if (s.order && s.order.length) kind = s.order[0];
    }
    var d = (kind && kinds && kinds[kind]) ? kinds[kind] : s;
    kind = kind || d.kind || 'battery';
    if (islKindSel && !(kinds && kinds[islKindSel])) islKindSel = null;
    islWrap.setAttribute('data-kind', kind);
    var isMusic = kind === 'music', isTimer = kind === 'timer', isNotif = kind === 'notification';
    islWrap.style.display = s.hidden ? 'none' : '';
    if (kind !== islPrevKind) {
      islPrevKind = kind;
      islBox.classList.remove('bump'); void islBox.offsetWidth; islBox.classList.add('bump');
    }
    islIcon.textContent = KIND_ICON[kind] || '\u25CF';
    islIcon.style.color = kind === 'recording' ? '#FF6B6B' : '';
    var title = d.title || s.title || 'NOVA';
    var detail = d.detail != null ? d.detail : (s.detail || '');
    islTitle.textContent = title;
    islDetail.textContent = detail;
    islPanelTitle.textContent = title;
    islPanelDetail.textContent = detail;
    islBox.classList.toggle('glow', kind === 'charging');
    islBox.classList.toggle('rec', kind === 'recording');
    islPlaying = !!(d.playing != null ? d.playing : s.playing);
    if (islPlay) {
      if (isMusic) { islPlay.classList.toggle('playing', islPlaying); islPlay.classList.remove('timer-running'); islPlay.setAttribute('aria-label', islPlaying ? 'Pause' : 'Play'); }
      else if (isTimer) { islPlay.classList.toggle('timer-running', !!d.timerRunning); islPlay.classList.remove('playing'); islPlay.setAttribute('aria-label', d.timerRunning ? 'Pause timer' : 'Resume timer'); }
      else { islPlay.classList.remove('playing', 'timer-running'); }
    }
    if (islEq) islEq.style.display = (kind === 'music' && islPlaying) ? 'flex' : 'none';
    islPkg = d.pkg || s.pkg || '';
    if (d.posMs != null || s.posMs != null) islPosMs = d.posMs != null ? d.posMs : s.posMs;
    if (d.durMs != null || s.durMs != null) islDurMs = d.durMs != null ? d.durMs : s.durMs;
    if (kind === 'music') {
      ensureWaveLoop();
      if (islCur) islCur.textContent = fmtClock(islPosMs);
      if (islDur) islDur.textContent = fmtClock(islDurMs);
    }
    if (islArt) {
      var art = d.art != null ? d.art : s.art;
      if (art) { islArt.src = art; islArt.style.display = ''; } else { islArt.style.display = 'none'; }
      if (islHeroIcon) islHeroIcon.style.display = art ? 'none' : '';
      if (islHeroDot) islHeroDot.style.display = art ? 'block' : 'none';
      var _pa = $('islPillArt');
      if (_pa) {
        if (isMusic && art) { _pa.src = art; _pa.style.display = 'block'; if (islIcon) islIcon.style.display = 'none'; }
        else { _pa.style.display = 'none'; if (islIcon) islIcon.style.display = ''; }
      }
    }
    if (islHeroTitle) islHeroTitle.textContent = isMusic ? title : '';
    islBox.classList.toggle('spin', isMusic && islPlaying);
    setLine(islPrevLine, d.prevLine != null ? d.prevLine : s.prevLine);
    setLine(islLine, d.line != null ? d.line : s.line);
    setLine(islNextLine, d.nextLine != null ? d.nextLine : s.nextLine);
    var _ln = d.line != null ? d.line : s.line;
    if (_ln && _ln !== islLastLine) {
      islLastLine = _ln;
      var _hl = $('islHeroLyrics');
      if (_hl) { _hl.classList.remove('roll'); void _hl.offsetWidth; _hl.classList.add('roll'); }
    }
    (function () {
      function vis(id, on) { var e = $(id); if (e) e.style.display = on ? '' : 'none'; }
      vis('islPrev', isMusic); vis('islNext', isMusic); vis('islPlay', isMusic || isTimer);
      vis('islOpen', !isMusic); vis('islCycle', !isMusic); vis('islQuick', !isMusic);
      vis('islStop', isTimer || kind === 'recording');
      vis('islReplyBtn', isNotif && !!d.canReply); vis('islDismiss', isNotif);
      if (!isNotif && islReplyRow) islReplyRow.style.display = 'none';
    })();
    var lbls = d.custom || s.custom || [];
    var ck = kind + '|' + lbls.join('|');
    if (ck !== islCustomKey) {
      islCustomKey = ck;
      if (islCustom) {
        islCustom.innerHTML = '';
        lbls.forEach(function (label, idx) {
          var b = document.createElement('button');
          b.className = 'islPill';
          b.textContent = label;
          b.addEventListener('click', function () { bridge('customAction', idx); });
          islCustom.appendChild(b);
        });
      }
    }
    if (kind === 'charging') {
      islChargePct = (d.percent != null && d.percent >= 0) ? d.percent : -1;
      if (islOpen) ensureChargeLoop();
    }
    if (!islWaveDrag) {
      var sf = d.seek != null ? d.seek : s.seek;
      if (sf != null && sf >= 0) { islSeekFrac = sf; drawWave(); }
    }
    armIslIdle();
  }
  window.NovaHome.setIsland = function (s) {
    if (!s) return;
    islData = s;
    if (islKindSel && !(s.kinds && s.kinds[islKindSel])) islKindSel = null;
    renderIsland();
  };

  /* ---------------- HTML Quick Controls (Pixel-style sheet, home only) ---------------- */
  var qcPanel = $('qcPanel'), qcScrim = $('qcScrim'), qcTilesEl = $('qcTiles');
  var qcOpen = false, qcData = null, qcPrevActive = {}, qcBusyLocal = {}, qcStateBefore = 'pill', qcOpenedAt = 0;
  var QC_ICONS = {
    wifi: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M5 10.5a10 10 0 0114 0M8 13.8a6 6 0 018 0M10.9 17a2.4 2.4 0 012.2 0"/><circle cx="12" cy="19.4" r="1.3" fill="currentColor" stroke="none"/></svg>',
    bluetooth: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M7 8l10 8-5 4V4l5 4L7 16z"/></svg>',
    data: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M5 20v-6M10 20v-9M15 20V7M20 20V4"/></svg>',
    airplane: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M21 16v-2l-8-5V3.5a1.5 1.5 0 00-3 0V9l-8 5v2l8-2.5V19l-2 1.5V22l3.5-1 3.5 1v-1.5L13 19v-5.5l8 2.5z"/></svg>',
    dark: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M20 13.5A8.5 8.5 0 1110.5 4a7 7 0 009.5 9.5z"/></svg>',
    dnd: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M6 16v-5a6 6 0 0112 0v5l1.5 3h-15zM10.5 21a1.8 1.8 0 003 0"/><path d="M4 4l16 16"/></svg>',
    optimizer: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M4 15a8 8 0 1116 0M12 15l4-5"/><circle cx="12" cy="15" r="1.4" fill="currentColor" stroke="none"/><path d="M3 19.5h18"/></svg>',
    battery: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><rect x="2.5" y="8" width="17" height="9" rx="2.5"/><path d="M21.5 11v3M11.2 9.6L9 13.2h2.8L9.6 16.4"/></svg>',
    rotate: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M20 12a8 8 0 11-2.3-5.7M20 3v5h-5"/></svg>',
    auto_brightness: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><circle cx="12" cy="12" r="4"/><path d="M12 2.5v2.5M12 19v2.5M2.5 12H5M19 12h2.5M5 5l1.8 1.8M17.2 17.2L19 19M19 5l-1.8 1.8M6.8 17.2L5 19"/></svg>',
    flashlight: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="M9 3h6l1 5H8zM10 8h4v11a1.5 1.5 0 01-1.5 1.5h-1A1.5 1.5 0 0110 19z"/></svg>',
    screenshot: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M4 9V5a1 1 0 011-1h4M15 4h4a1 1 0 011 1v4M20 15v4a1 1 0 01-1 1h-4M9 20H5a1 1 0 01-1-1v-4"/></svg>',
    record: '<svg viewBox="0 0 24 24" fill="currentColor"><circle cx="12" cy="12" r="6.5"/></svg>',
    power: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M12 3v8M6.3 6.5a8 8 0 1011.4 0"/></svg>',
    notifications: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><path d="M4 8h8.5M17 8h3M4 16h2.5M11 16h9"/><circle cx="14.8" cy="8" r="2.1"/><circle cx="8.8" cy="16" r="2.1"/></svg>',
    island: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"><path d="M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8z"/></svg>',
    settings: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><circle cx="12" cy="12" r="3.2"/><path d="M12 2.8v2.8M12 18.4v2.8M2.8 12h2.8M18.4 12h2.8M5 5l2 2M17 17l2 2M19 5l-2 2M7 17l-2 2"/></svg>',
    clock: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"><circle cx="12" cy="12" r="8.5"/><path d="M12 7.5V12l3 2"/></svg>'
  };
  function setQcSliderUI(sid, frac) {
    var fill = $(sid === 'volume' ? 'qcVolumeFill' : 'qcBrightFill');
    var thumb = $(sid === 'volume' ? 'qcVolumeThumb' : 'qcBrightThumb');
    var p = Math.round(Math.max(0, Math.min(1, frac || 0)) * 100);
    if (fill) fill.style.width = p + '%';
    if (thumb) thumb.style.left = 'calc(' + p + '% - 14px)';
  }
  function renderQc() {
    if (!qcData || !qcTilesEl) return;
    document.body.classList.toggle('qc-expanded', !!qcData.expanded);
    var tiles = qcData.tiles || [], h = '', i, t;
    for (i = 0; i < tiles.length; i++) {
      t = tiles[i];
      var busy = !!(t.busy || qcBusyLocal[t.id]);
      var pop = (qcPrevActive[t.id] !== undefined && qcPrevActive[t.id] !== !!t.active) ? ' pop' : '';
      h += '<button class="qcTile' + (t.active ? ' active' : '') + (t.unavail ? ' unavail' : '') +
        (busy ? ' busy' : '') + (i >= 8 ? ' extra' : '') + '" data-qc="' + t.id + '"' +
        ' style="animation-delay:' + Math.min(i * 24, 240) + 'ms"' +
        ' aria-label="' + esc(t.title) + (t.sub ? ': ' + esc(t.sub) : '') + '">' +
        '<span class="qcIcon' + pop + '">' + (QC_ICONS[t.id] || QC_ICONS.settings) + '</span>' +
        '<span class="qcSpin" aria-hidden="true"></span>' +
        '<span class="qcLabel">' + esc(t.title) + '</span>' +
        (t.sub ? '<span class="qcSub">' + esc(t.sub) + '</span>' : '') +
        '</button>';
      qcPrevActive[t.id] = !!t.active;
    }
    qcTilesEl.innerHTML = h;
    var ld = $('qcLoading'); if (ld) ld.style.display = 'none';
    setQcSliderUI('brightness', qcData.brightness);
    setQcSliderUI('volume', qcData.volume);
    var vr = $('qcVolumeRow'); if (vr) vr.style.display = qcData.expanded ? '' : 'none';
  }
  function openQcHtml() {
    if (qcOpen) return;
    qcOpen = true;
    qcOpenedAt = Date.now();
    bridge('qcOpenState', true);
    qcStateBefore = islOpen ? 'panel' : (islWrap.classList.contains('merged') ? 'merged' : 'pill');
    document.body.classList.add('qc-open');
    islWrap.classList.add('qc-hidden');
    if (qcPanel) { qcPanel.classList.add('entering'); qcPanel.setAttribute('aria-hidden', 'false'); }
    var ld = $('qcLoading'); if (ld) ld.style.display = qcData ? 'none' : 'grid';
    bridge('qcReady');
    setTimeout(function () { if (qcPanel) qcPanel.classList.remove('entering'); }, 850);
  }
  function closeQcHtml() {
    if (!qcOpen) return;
    qcOpen = false;
    bridge('qcOpenState', false);
    if (qcPanel) { qcPanel.classList.add('closing'); qcPanel.setAttribute('aria-hidden', 'true'); }
    document.body.classList.remove('qc-open');
    setTimeout(function () {
      if (qcPanel) qcPanel.classList.remove('closing');
      islWrap.classList.remove('qc-hidden');
      var cur = islOpen ? 'panel' : (islWrap.classList.contains('merged') ? 'merged' : 'pill');
      if (qcStateBefore === 'panel' && cur !== 'panel') springToIsland('panel');
      else if (qcStateBefore === 'merged' && cur !== 'merged') springToIsland('merged');
      else if (qcStateBefore === 'pill' && cur === 'merged') springToIsland('pill');
    }, 230);
  }
  window.NovaHome.setQc = function (s) { qcData = s || {}; renderQc(); };
  window.NovaHome.openQcFromJava = function () { openQcHtml(); };
  if (qcTilesEl) qcTilesEl.addEventListener('click', function (e) {
    if (Date.now() - qcSwipedAt < 350) return;
    var b = e.target.closest ? e.target.closest('[data-qc]') : null;
    if (!b) return;
    var id = b.getAttribute('data-qc'), t = null;
    (qcData.tiles || []).forEach(function (x) { if (x.id === id) t = x; });
    if (t && (t.busy || qcBusyLocal[id])) return;
    if (id === 'screenshot' || id === 'power' || id === 'notifications' ||
        id === 'settings' || id === 'clock' || id === 'optimizer') closeQcHtml();
    qcBusyLocal[id] = true; b.classList.add('busy');
    bridge('qcToggle', id);
    setTimeout(function () { delete qcBusyLocal[id]; if (qcOpen) bridge('qcReady'); }, 2600);
  });
  function qcSliderDrag(trackId, sid) {
    var track = $(trackId); if (!track) return;
    var drag = null;
    function move(e) {
      if (!drag || e.pointerId !== drag.id) return;
      var r = track.getBoundingClientRect();
      var f = (e.clientX - r.left) / r.width;
      drag.frac = Math.max(0, Math.min(1, f));
      setQcSliderUI(sid, drag.frac);
    }
    track.addEventListener('pointerdown', function (e) {
      drag = { id: e.pointerId, frac: null };
      try { track.setPointerCapture(e.pointerId); } catch (x) {}
      move(e);
    });
    track.addEventListener('pointermove', move);
    function end(e) {
      if (!drag || e.pointerId !== drag.id) return;
      var f = drag.frac; drag = null;
      if (f != null) bridge('qcSlider', sid, f);
    }
    track.addEventListener('pointerup', end);
    track.addEventListener('pointercancel', end);
  }
  qcSliderDrag('qcBrightTrack', 'brightness');
  qcSliderDrag('qcVolumeTrack', 'volume');
  var qcExpBtn = $('qcExpandBtn');
  if (qcExpBtn) qcExpBtn.addEventListener('click', function () {
    var ex = document.body.classList.contains('qc-expanded');
    document.body.classList.toggle('qc-expanded', !ex);
    bridge('qcExpanded', !ex);
  });
  var qcSetBtn = $('qcSettingsBtn');
  if (qcSetBtn) qcSetBtn.addEventListener('click', function () { closeQcHtml(); bridge('openSettings'); });
  if (qcScrim) qcScrim.addEventListener('click', function () {
    if (Date.now() - qcOpenedAt < 400) return;
    closeQcHtml();
  });
  /* Panel-wide drag: swipe up folds expanded -> compact, then closes;
     swipe down expands. Panel follows the finger while dragging up.
     (Landscape keeps native scroll, so drags there start on header/grab.) */
  var qcDrag = null, qcSwipedAt = 0;
  if (qcPanel) {
    qcPanel.addEventListener('pointerdown', function (e) {
      var t = e.target;
      if (t && t.closest && t.closest('input,.qcTrack')) return;
      qcDrag = { id: e.pointerId, y: e.clientY, dy: 0, captured: false, ly: e.clientY, lt: e.timeStamp, vy: 0, _lastY: e.clientY };
    });
    qcPanel.addEventListener('pointermove', function (e) {
      if (!qcDrag || e.pointerId !== qcDrag.id) return;
      var dy = e.clientY - qcDrag.y;
      qcDrag.dy = dy;
      var dt = e.timeStamp - qcDrag.lt;
      if (dt > 0) { qcDrag.vy = (e.clientY - qcDrag.ly) / dt; qcDrag.ly = e.clientY; qcDrag.lt = e.timeStamp; }
      if (!qcDrag.captured) {
        var dDelta = e.clientY - qcDrag._lastY;
        qcDrag._lastY = e.clientY;
        var maxScroll = Math.max(0, qcPanel.scrollHeight - qcPanel.clientHeight);
        if (dy < 0 && qcPanel.scrollTop < maxScroll) {
          qcPanel.scrollTop = Math.min(maxScroll, qcPanel.scrollTop - dDelta);
          return;
        }
        if (dy > 0 && qcPanel.scrollTop > 0) {
          qcPanel.scrollTop = Math.max(0, qcPanel.scrollTop + dDelta);
          return;
        }
        if (dy >= -14) return;
        qcDrag.captured = true;
        try { qcPanel.setPointerCapture(e.pointerId); } catch (x) {}
        qcPanel.classList.add('dragging');
      }
      if (qcDrag.captured && dy < 0) qcPanel.style.setProperty('--qcDragY', dy + 'px');
    });
    function qcDragEnd(e) {
      if (!qcDrag || e.pointerId !== qcDrag.id) return;
      var dy = qcDrag.dy || 0, vy = qcDrag.vy || 0;
      qcDrag = null;
      qcPanel.classList.remove('dragging');
      qcPanel.style.removeProperty('--qcDragY');
      if (dy < -48 || vy < -0.45) {
        qcSwipedAt = Date.now();
        if (document.body.classList.contains('qc-expanded')) {
          document.body.classList.remove('qc-expanded');
          bridge('qcExpanded', false);
        } else closeQcHtml();
      } else if ((dy > 48 || vy > 0.45) && !document.body.classList.contains('qc-expanded')) {
        qcSwipedAt = Date.now();
        document.body.classList.add('qc-expanded');
        bridge('qcExpanded', true);
      }
    }
    qcPanel.addEventListener('pointerup', qcDragEnd);
    qcPanel.addEventListener('pointercancel', function (e) {
      if (qcDrag && e.pointerId === qcDrag.id) {
        qcDrag = null;
        qcPanel.classList.remove('dragging');
        qcPanel.style.removeProperty('--qcDragY');
      }
    });
  }

  buildRail();
  lw = pager.clientWidth; lh = pager.clientHeight;
  loop();
  runSearch();
  bridge('ready');
})();
