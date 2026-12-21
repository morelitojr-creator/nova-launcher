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
    if (islOpen && lh > 0 && window.innerHeight < lh * 0.8) {
      islOpen = false;
      islWrap.classList.remove('open');
      armIslIdle();
    }
    if (pager.clientWidth === lw && pager.clientHeight === lh) return; /* real layout change only (rotation, IME) */
    lw = pager.clientWidth; lh = pager.clientHeight;
    var n = page; render(); goPage(n, false);
  });
  document.addEventListener('contextmenu', function (e) { e.preventDefault(); });

  /* ---------------- HTML island (home only; native island outside home) ---------------- */
  var islWrap = $('islandWrap'), islBtn = $('island'), islIcon = $('islIcon'),
      islTitle = $('islTitle'), islDetail = $('islDetail'),
      islPanelTitle = $('islPanelTitle'), islPanelDetail = $('islPanelDetail'),
      islPlay = $('islPlay'), islPct = $('islPct'),
      islEq = $('islEq'), islCharge = $('islCharge'), islTimerToggle = $('islTimerToggle');
  var islOpen = false;
  var KIND_ICON = { charging: '\u26A1', music: '\u266A', timer: '\u25F7', notification: '\u25CF', recording: '\u25CF', battery: '\u25B0' };
  var islSwipeFired = false, islDownX = 0, islDownY = 0, islLpTimer = 0;
  islBtn.addEventListener('pointerdown', function (e) {
    islDownX = e.clientX; islDownY = e.clientY; islSwipeFired = false;
    clearTimeout(islLpTimer);
    islLpTimer = setTimeout(function () { islSwipeFired = true; bridge('hideIsland'); }, 900);
  });
  islBtn.addEventListener('pointerup', function (e) {
    clearTimeout(islLpTimer);
    var dx = e.clientX - islDownX, dy = e.clientY - islDownY;
    if (Math.abs(dx) > 40 && Math.abs(dx) > Math.abs(dy) * 1.2) {
      islSwipeFired = true;
      bridge('cycleIsland', dx < 0 ? 1 : -1);
    } else if (dy > 40 && dy > Math.abs(dx) * 1.4) {
      islSwipeFired = true;
      bridge('openQc');
    }
  });
  islBtn.addEventListener('pointercancel', function () { clearTimeout(islLpTimer); });
  islBtn.addEventListener('click', function () {
    if (islSwipeFired) { islSwipeFired = false; return; }
    if (islWrap.classList.contains('merged')) {
      islWrap.classList.remove('merged');
      armIslIdle();
      return;
    }
    islOpen = !islOpen;
    islWrap.classList.toggle('open', islOpen);
    if (!islOpen) armIslIdle(); else clearTimeout(islIdleTimer);
  });
  $('islPrev').addEventListener('click', function () { bridge('prev'); });
  $('islNext').addEventListener('click', function () { bridge('next'); });
  islPlay.addEventListener('click', function () { bridge('playPause'); });
  var islWave = $('islWave'), islCtx = islWave ? islWave.getContext('2d') : null;
  var islArt = $('islArt'), islPrevLine = $('islPrevLine'), islLine = $('islLine'),
      islNextLine = $('islNextLine'), islCustom = $('islCustom'), islStats = $('islStats'),
      islReplyRow = $('islReplyRow'), islCur = $('islCur'), islDur = $('islDur');
  var islSeekFrac = 0, islWaveDrag = false, islWaveRaf = 0, islPhase = 0,
      islPlaying = false, islDurMs = 0, islPosMs = 0, islPkg = '', islAccent = '#FFB224';
  var islIdleTimer = 0, islCustomKey = '';
  var _sa = window.NovaHome.setAccent;
  window.NovaHome.setAccent = function (c) { if (_sa) _sa(c); islAccent = c || islAccent; };
  function setLine(el, txt) { if (!el) return; el.textContent = txt || ''; el.style.display = txt ? '' : 'none'; }
  function armIslIdle() {
    clearTimeout(islIdleTimer);
    islIdleTimer = setTimeout(function () { if (!islOpen) islWrap.classList.add('merged'); }, 5000);
  }
  function fmtClock(ms) { var s = Math.max(0, Math.round(ms / 1000)); return Math.floor(s / 60) + ':' + ('0' + (s % 60)).slice(-2); }
  function drawWave() {
    if (!islCtx) return;
    var w = islWave.width, h = islWave.height, cy = h / 2, amp = h * 0.30, lam = Math.max(70, w / 5);
    islCtx.clearRect(0, 0, w, h);
    function waveY(x) { return cy + Math.sin((x / lam) * Math.PI * 2 + islPhase * Math.PI * 2) * amp; }
    islCtx.beginPath();
    islCtx.moveTo(0, waveY(0));
    for (var x = 8; x <= w; x += 8) islCtx.lineTo(x, waveY(x));
    islCtx.strokeStyle = 'rgba(255,255,255,.28)';
    islCtx.lineWidth = 3;
    islCtx.stroke();
    var headX = islSeekFrac * w;
    islCtx.save();
    islCtx.beginPath(); islCtx.rect(0, 0, headX, h); islCtx.clip();
    islCtx.beginPath();
    islCtx.moveTo(0, waveY(0));
    for (var x2 = 8; x2 <= w; x2 += 8) islCtx.lineTo(x2, waveY(x2));
    islCtx.lineTo(w, h); islCtx.lineTo(0, h); islCtx.closePath();
    islCtx.fillStyle = islAccent;
    islCtx.fill();
    islCtx.restore();
    islCtx.beginPath();
    islCtx.arc(headX, waveY(headX), 7, 0, 7);
    islCtx.fillStyle = '#fff';
    islCtx.fill();
  }
  function waveLoop() {
    if (islWrap.getAttribute('data-kind') !== 'music') { islWaveRaf = 0; return; }
    if (islPlaying && !islWaveDrag) {
      islPhase = (islPhase + 0.012) % 1;
      islPosMs += 33;
      if (islDurMs > 0 && islPosMs >= islDurMs) islPosMs = 0;
      if (islDurMs > 0) islSeekFrac = islPosMs / islDurMs;
      if (islCur) islCur.textContent = fmtClock(islPosMs);
    }
    drawWave();
    islWaveRaf = requestAnimationFrame(waveLoop);
  }
  function ensureWaveLoop() { if (!islWaveRaf) islWaveRaf = requestAnimationFrame(waveLoop); }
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
  var bStop = $('islStop'), bOpen = $('islOpen'), bQuick = $('islQuick'), bDismiss = $('islDismiss');
  if (bStop) bStop.addEventListener('click', function () { bridge('stopIsland'); });
  if (bOpen) bOpen.addEventListener('click', function () { bridge('openPackage', islPkg); });
  if (bQuick) bQuick.addEventListener('click', function () { bridge('openQc'); });
  if (bDismiss) bDismiss.addEventListener('click', function () { bridge('dismissNotification'); });
  var islSendBtn = $('islSend');
  var islTimerBtn = $('islTimerToggle');
  if (islTimerBtn) islTimerBtn.addEventListener('click', function () { bridge('timerToggle'); });
  var islStop2 = $('islStop2');
  if (islStop2) islStop2.addEventListener('click', function () { bridge('stopIsland'); });
  if (islSendBtn) islSendBtn.addEventListener('click', function () {
    var v = $('islReply') ? $('islReply').value : '';
    if (v) { bridge('reply', v); $('islReply').value = ''; }
  });

  window.NovaHome.setIsland = function (s) {
    if (!s) return;
    islWrap.setAttribute('data-kind', s.kind || 'battery');
    islWrap.style.display = s.hidden ? 'none' : '';
    if (islTimerToggle) islTimerToggle.textContent = s.timerRunning ? 'Pause' : 'Resume';
    if (islWrap.getAttribute('data-kind') !== (s.kind || 'battery')) {
      islBtn.classList.remove('bump'); void islBtn.offsetWidth; islBtn.classList.add('bump');
    }
    islIcon.textContent = KIND_ICON[s.kind] || '\u25CF';
    islIcon.style.color = s.kind === 'recording' ? '#FF6B6B' : '';
    islTitle.textContent = s.title || 'NOVA';
    islDetail.textContent = s.detail || '';
    islPanelTitle.textContent = s.title || 'NOVA';
    islPanelDetail.textContent = s.detail || '';
    islBtn.classList.toggle('glow', !!(s.charging && s.kind === 'charging'));
    islPlay.textContent = s.playing ? 'Pause' : 'Play';
    islPlaying = !!s.playing;
    islPkg = s.pkg || '';
    if (s.posMs != null) islPosMs = s.posMs;
    if (s.durMs != null) islDurMs = s.durMs;
    if (s.kind === 'music') { ensureWaveLoop(); if (islCur) islCur.textContent = fmtClock(islPosMs); if (islDur) islDur.textContent = fmtClock(islDurMs); }
    if (islArt) { if (s.art) { islArt.src = s.art; islArt.style.display = ''; } else { islArt.style.display = 'none'; } }
    setLine(islPrevLine, s.prevLine); setLine(islLine, s.line); setLine(islNextLine, s.nextLine);
    if (islStats) islStats.textContent = [s.volts, s.watts, s.temp].filter(Boolean).join('  \u00B7  ');
    if (islReplyRow) islReplyRow.style.display = s.canReply ? 'flex' : 'none';
    var ck = (s.custom || []).join('|');
    if (ck !== islCustomKey) {
      islCustomKey = ck;
      if (islCustom) {
        islCustom.innerHTML = '';
        (s.custom || []).forEach(function (label, idx) {
          var b = document.createElement('button');
          b.className = 'islPill';
          b.textContent = label;
          b.addEventListener('click', function () { bridge('customAction', idx); });
          islCustom.appendChild(b);
        });
      }
    }
    armIslIdle();
    if (islEq) islEq.style.display = (s.kind === 'music' && s.playing) ? 'flex' : 'none';
    if (s.percent != null && s.percent >= 0) islPct.textContent = s.percent + '%';
    if (islCharge && s.percent != null && s.percent >= 0) {
      islCharge.style.setProperty('--lvl', Math.max(4, Math.min(96, s.percent)) + '%');
    }
    if (!islWaveDrag && s.seek != null && s.seek >= 0) {
      islSeekFrac = s.seek;
      drawWave();
    }
  };

  buildRail();
  lw = pager.clientWidth; lh = pager.clientHeight;
  loop();
  runSearch();
  bridge('ready');
})();
