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
        b.setAttribute('data-i', p * perPage + i); b.style.setProperty('--i', i);
        var im = el('img'); im.src = a.icon || ''; im.alt = ''; im.decoding = 'async'; b.appendChild(im);
        var s = el('span'); s.textContent = a.label; b.appendChild(s);
        pg.appendChild(b);
      }
      frag.appendChild(pg);
    }
    track.innerHTML = '';
    track.appendChild(frag);
    if (track.children[page]) track.children[page].classList.add('in');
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
    var prev = page;
    page = Math.max(0, Math.min(pages - 1, n));
    setX(-page * pager.clientWidth, anim !== false);
    var d = dotsEl.children;
    for (var i = 0; i < d.length; i++) d[i].className = i === page ? 'on' : '';
    var pgs = track.children;
    if (page !== prev && pgs[page]) { pgs[page].classList.remove('in'); void pgs[page].offsetWidth; pgs[page].classList.add('in'); }
  }
  function jelly(e) { e.classList.remove('jelly'); void e.offsetWidth; e.classList.add('jelly'); }
  clockEl.addEventListener('click', function () { jelly(clockEl); });
  setTimeout(function () { jelly(clockEl); }, 60);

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
      } else {
        if (Math.abs(dx) > SLOP || Math.abs(dy) > SLOP) { st.moved = true; clearTimeout(st.lp); if (st.tgt) st.tgt.classList.remove('press'); }
        return;
      }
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
    if (s.fired || s.moved || !s.tgt || (e && e.type === 'pointercancel')) return;
    var a = apps[+s.tgt.getAttribute('data-i')];
    if (a) bridge('openApp', a.pkg, a.cls);
  }
  /* hold on any empty spot (page, clock, header) opens the NOVA menu */
  var hd = null;
  function holdStop() { if (hd) { clearTimeout(hd.t); hd = null; } }
  document.addEventListener('pointerdown', function (e) {
    holdStop();
    var t = e.target;
    if (t && t.closest && t.closest('.app, .row, input, button')) return;
    var x = e.clientX, y = e.clientY;
    hd = { x: x, y: y, t: setTimeout(function () {
      if (!hd) return;
      hd = null;
      if (st) { st.fired = true; clearTimeout(st.lp); }
      bridge('holdMenu', x, y);
    }, LP) };
  }, true);
  document.addEventListener('pointermove', function (e) {
    if (hd && (Math.abs(e.clientX - hd.x) > SLOP || Math.abs(e.clientY - hd.y) > SLOP)) holdStop();
  }, true);
  document.addEventListener('pointerup', holdStop, true);
  document.addEventListener('pointercancel', holdStop, true);
  pager.addEventListener('pointerup', end);
  pager.addEventListener('pointercancel', end);

  /* ---------------- search ---------------- */
  function esc(s) { return s.replace(/[&<>]/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;' }[c]; }); }
  var rowCache = {}, labLow = null, raf = 0;
  function rowFor(idx) {
    var r = rowCache[idx];
    if (!r) {
      var a = apps[idx];
      r = el('button', 'row'); r.setAttribute('data-i', idx);
      var im = el('img'); im.alt = ''; im.src = a.icon || ''; r.appendChild(im);
      r.appendChild(el('span')); var go = el('span', 'go'); go.textContent = 'OPEN'; r.appendChild(go);
      rowCache[idx] = r;
    }
    return r;
  }
  function runSearch() {
    if (raf) return;
    raf = requestAnimationFrame(function () { raf = 0; doSearch(); });
  }
  function doSearch() {
    var v = q.value.trim().toLowerCase();
    document.body.classList.toggle('searching', document.activeElement === q || v.length > 0);
    resultsEl.setAttribute('aria-hidden', v ? 'false' : 'true');
    if (!labLow || labLow.length !== apps.length) { labLow = apps.map(function (a) { return a.label.toLowerCase(); }); rowCache = {}; }
    resultsEl.textContent = '';
    var hint = el('div', 'hint');
    if (!v) { hint.innerHTML = '<span>TYPE TO FILTER</span><span>' + apps.length + ' APPS</span>'; resultsEl.appendChild(hint); return; }
    var hits = [];
    for (var i = 0; i < apps.length; i++) {
      var l = labLow[i], at = l.indexOf(v);
      if (at >= 0) hits.push({ i: i, at: at, w: at === 0 ? 0 : (l.charAt(at - 1) === ' ' ? 1 : 2) });
    }
    hits.sort(function (x, y) { return x.w - y.w || labLow[x.i].localeCompare(labLow[y.i]); });
    hits = hits.slice(0, 7);
    hint.innerHTML = '<span>' + hits.length + ' RESULT' + (hits.length === 1 ? '' : 'S') + '</span><span>ENTER TO OPEN</span>';
    resultsEl.appendChild(hint);
    if (!hits.length) { var n = el('div', 'none'); n.textContent = 'No match'; resultsEl.appendChild(n); }
    for (var j = 0; j < hits.length; j++) {
      var lab = apps[hits[j].i].label, at2 = hits[j].at, r = rowFor(hits[j].i);
      r.children[1].innerHTML = esc(lab.slice(0, at2)) + '<mark>' + esc(lab.slice(at2, at2 + v.length)) + '</mark>' + esc(lab.slice(at2 + v.length));
      resultsEl.appendChild(r);
    }
    pinResults();
  }
  /* With the keyboard up, the IME pans the page up (visualViewport
     offsetTop grows) and top-anchored results scroll off-screen.
     Shift them back into the visual viewport by that offset. */
  function pinResults() {
    var vv = window.visualViewport;
    var off = vv ? Math.max(0, vv.offsetTop || 0) : 0;
    if (resultsEl) resultsEl.style.transform = off ? ('translateY(' + off + 'px)') : '';
  }
  if (window.visualViewport) {
    visualViewport.addEventListener('resize', pinResults);
    visualViewport.addEventListener('scroll', pinResults);
  }
  q.addEventListener('focus', function () { pinResults(); runSearch(); });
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
    setApps: function (list) { apps = list || []; labLow = null; render(); runSearch(); },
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
    if (document.body.classList.contains('searching')) return;
    if (pager.clientWidth === lw && pager.clientHeight === lh) return; /* real layout change only (rotation, IME) */
    lw = pager.clientWidth; lh = pager.clientHeight;
    var n = page; render(); goPage(n, false);
  });
  document.addEventListener('contextmenu', function (e) { e.preventDefault(); });

  buildRail();
  lw = pager.clientWidth; lh = pager.clientHeight;
  loop();
  runSearch();
  bridge('ready');
})();
