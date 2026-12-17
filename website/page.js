// Leitstand — the page's own behaviour (site.json extra.js), after the kit's app.js.
// 1. Gallery pictures follow the language (German screenshots for de, English for the rest).
// 2. Before the first release (no latest.json yet) the download button says so instead of leading to a 404.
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
  var shots = Array.prototype.slice.call(document.querySelectorAll('.shot-open, .sc-art'));
  onLanguage(function (lang) {
    var dir = lang === 'de' ? 'de/' : '';
    shots.forEach(function (b) {
      var id = b.getAttribute('data-shot');
      var base = id ? 'assets/gallery/' + dir + id : 'assets/showcase/' + dir + 'how';
      var img = b.querySelector('img');
      var src = b.querySelector('source');
      var v = (img.getAttribute('src').split('?')[1] || '');
      var q = v ? '?' + v : '';
      if (src) src.srcset = base + '.webp' + q;
      img.src = base + '.jpg' + q;
    });
  });

  // 2. No release yet: latest.json answers 404 until the server timer has seen the first one.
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
