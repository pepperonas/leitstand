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

// Share only the canonical page, without language, referral parameters or anchors.
(function () {
  'use strict';
  const actions = document.querySelector('.hero-content .cta');
  const canonical = document.querySelector('link[rel="canonical"]');
  if (!actions || !canonical) return;
  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'btn tonal lx-share';
  button.innerHTML = '<svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><circle cx="18" cy="5" r="3"/><circle cx="6" cy="12" r="3"/><circle cx="18" cy="19" r="3"/><path d="M8.6 10.5l6.8-4M8.6 13.5l6.8 4"/></svg><span aria-live="polite"></span>';
  const label = button.lastElementChild;
  const message = key => document.querySelector('[data-i18n="x.' + key + '"]').textContent;
  let timer;
  function reset() {
    label.textContent = message(navigator.share ? 'share' : 'copy');
  }
  reset();
  new MutationObserver(reset).observe(document.documentElement, {attributes: true, attributeFilter: ['lang']});
  button.addEventListener('click', async () => {
    const url = canonical.href;
    if (navigator.share) {
      try {
        await navigator.share({title: 'Leitstand', url});
        return;
      } catch (error) {
        if (error.name === 'AbortError') return;
      }
    }
    try {
      await navigator.clipboard.writeText(url);
      label.textContent = message('copied');
      clearTimeout(timer);
      timer = setTimeout(reset, 2400);
    } catch {
      window.prompt(message('copy'), url);
    }
  });
  actions.append(button);
})();
