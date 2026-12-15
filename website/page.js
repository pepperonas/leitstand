// Leitstand — the page's own behaviour (site.json extra.js), after the kit's app.js.
// 1. Gallery pictures follow the language (German screenshots for de, English for the rest).
// 2. The colony: a click on the painted meerkat, or typing "meerkat", opens the kit's #eggs dialog.
// 3. Before the first release (no latest.json yet) the download button says so instead of leading to a 404.
// Texts come from hidden spans in hero.html (data-i18n="x.…"), which the kit's app.js translates.
(function () {
  'use strict';

  function text(key, fallback) {
    var el = document.querySelector('.hero-extra [data-i18n="' + key + '"]');
    return el ? el.textContent : fallback;
  }
  function onLanguage(fn) {
    fn(document.documentElement.lang || 'en');
    new MutationObserver(function () { fn(document.documentElement.lang || 'en'); })
      .observe(document.documentElement, { attributes: true, attributeFilter: ['lang'] });
  }

  // 1. Gallery: assets/gallery/<id>.* (English) or assets/gallery/de/<id>.* (German).
  var shots = Array.prototype.slice.call(document.querySelectorAll('.shot-open'));
  onLanguage(function (lang) {
    var dir = lang === 'de' ? 'assets/gallery/de/' : 'assets/gallery/';
    shots.forEach(function (b) {
      var id = b.getAttribute('data-shot');
      var img = b.querySelector('img');
      var src = b.querySelector('source');
      var v = (img.getAttribute('src').split('?')[1] || '');
      var q = v ? '?' + v : '';
      if (src) src.srcset = dir + id + '.webp' + q;
      img.src = dir + id + '.jpg' + q;
    });
  });

  // 2. The colony.
  var eggs = document.getElementById('eggs');
  function openColony() {
    if (eggs && typeof eggs.showModal === 'function' && !eggs.open) eggs.showModal();
  }
  var hero = document.querySelector('.hero');
  if (hero && eggs) {
    var hit = document.createElement('div');
    hit.className = 'lx-hit';
    var frame = document.createElement('div');
    frame.className = 'lx-frame';
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'lx-meerkat';
    btn.setAttribute('aria-haspopup', 'dialog');
    btn.addEventListener('click', openColony);
    frame.appendChild(btn);
    hit.appendChild(frame);
    var content = hero.querySelector('.hero-content');
    hero.insertBefore(hit, content);
    onLanguage(function () { btn.setAttribute('aria-label', text('x.wake', 'Wake the colony')); });
  }
  var typed = '';
  document.addEventListener('keydown', function (e) {
    if (e.ctrlKey || e.metaKey || e.altKey || e.key.length !== 1) return;
    var t = e.target;
    if (t && (t.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName))) return;
    typed = (typed + e.key.toLowerCase()).slice(-7);
    if (typed === 'meerkat') { typed = ''; openColony(); }
  });

  // 3. No release yet: latest.json answers 404 until the server timer has seen the first one.
  var dl = document.getElementById('dl');
  var meta = document.getElementById('dl-meta');
  if (!dl || !window.fetch) return;
  fetch('latest.json', { cache: 'no-cache' }).then(function (r) {
    if (r.status !== 404) return;
    var soon = document.createElement('span');
    soon.className = 'btn lx-soon';
    soon.setAttribute('role', 'status');
    dl.style.display = 'none';
    dl.parentNode.insertBefore(soon, dl);
    onLanguage(function () {
      soon.textContent = text('x.soon', 'First release coming soon');
      if (meta) meta.textContent = text('x.soonmeta', 'Not released yet.');
    });
  }).catch(function () { /* offline: leave the kit's button alone */ });
})();
