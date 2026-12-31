((q, year, pickOnly) => {
  const norm = s => (s || '').toLowerCase().normalize('NFKD').replace(/[̀-ͯ]/g, '').replace(/&/g, ' and ').replace(/[^\p{L}\p{N}\p{M}]+/gu, ' ').trim();
  const want = norm(q);
  if (!want) return;

  const isChallenge = () => {
    const t = (document.title || '').toLowerCase();
    const u = (location.href || '').toLowerCase();
    if (u.includes('challenges.cloudflare.com') || u.includes('/cdn-cgi/l/chk_captcha') || u.includes('/sorry/index')) return true;
    if (t.startsWith('just a moment') || t.startsWith('attention required') || t.includes('un momento') || t.includes('verify you are human') || t.includes('ddos-guard') || t.includes('security check')) return true;
    return !!document.querySelector('iframe[src*="challenges.cloudflare.com"],iframe[src*="recaptcha"],iframe[src*="hcaptcha"],iframe[src*="turnstile"],.cf-turnstile,.g-recaptcha,.h-captcha,#challenge-form,#cf-challenge-running,#px-captcha');
  };

  const looksEmptyResults = () => {
    if (isChallenge()) return false;
    const body = document.body ? (document.body.innerText || '').toLowerCase() : '';
    if (!body || body.length < 15) return false;
    const patterns = [
      'no se encontraron resultados',
      'no hay resultados',
      'sin resultados',
      '0 resultados',
      'no hemos encontrado',
      'tu busqueda no produjo resultados',
      'tu búsqueda no produjo resultados',
      'no results found',
      'nothing found',
      '0 results',
      'no matching results',
      'no movies found',
      'no anime found',
      'no posts matched',
      'did not match any documents',
      'we couldn\'t find',
      'could not find any',
      'no items found'
    ];
    return patterns.some(p => body.includes(p));
  };

  const pick = () => {
    let best = null, top = 0;
    for (const a of document.querySelectorAll('a[href]')) {
      const r = a.getBoundingClientRect();
      if (r.width < 20 || r.height < 14 || a.href === location.href || /^(javascript:|#)/.test(a.getAttribute('href')) || /\/search\b|[?&](q|s|query|keyword)=/i.test(a.href)) continue;
      const texts = [a.innerText, a.title, a.getAttribute('aria-label')].concat([...a.querySelectorAll('img')].map(i => i.alt));
      for (const t of texts) {
        if (!t) continue;
        const first = norm(String(t).split('\n')[0]), all = norm(t);
        let s = first === want ? 3 : first.startsWith(want + ' ') && /^\d{4}$/.test(first.slice(want.length).trim()) ? 2 : 0;
        if (s && year && all.includes(year)) s++;
        if (s > top) { top = s; best = a; }
      }
    }
    return top >= 2 ? best : null;
  };

  const open = a => {
    if (window.AnantPlay && AnantPlay.picked) AnantPlay.picked();
    const before = location.href;
    a.click();
    setTimeout(() => { if (location.href === before) location.href = a.href; }, 1200);
  };

  const watch = () => {
    let k = 0, emptyTicks = 0;
    const t = setInterval(() => {
      if (isChallenge()) return; // pause silently while user solves captcha
      const a = pick();
      if (a) { clearInterval(t); open(a); return; }
      if (k >= 5 && looksEmptyResults()) {
        if (++emptyTicks >= 2) {
          clearInterval(t);
          if (window.AnantPlay && AnantPlay.noResults) AnantPlay.noResults(q);
          return;
        }
      } else {
        emptyTicks = 0;
      }
      if (++k > 80) clearInterval(t);
    }, 500);
  };

  if (pickOnly) {
    if (isChallenge()) return;
    watch();
    return;
  }
  if (isChallenge()) return;
  if (window.__fpQ === q) return;
  window.__fpQ = q;

  const visible = e => { const r = e.getBoundingClientRect(), s = getComputedStyle(e); return r.width > 30 && r.height > 12 && s.visibility != 'hidden' && s.display != 'none'; };
  const label = e => [e.placeholder, e.name, e.id, e.getAttribute('aria-label'), e.title, typeof e.className == 'string' ? e.className : (e.className && e.className.baseVal) || ''].join(' ');
  const field = () => [...document.querySelectorAll('input')].find(i => !/^(hidden|checkbox|radio|button|submit|file|password|email|number|date)$/.test(i.type) && visible(i) && (i.type == 'search' || /search|find|title|movie|show|query|\bq\b/i.test(label(i))));
  const type = i => {
    i.focus();
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(i, q);
    i.dispatchEvent(new Event('input', {bubbles: true}));
    i.dispatchEvent(new Event('change', {bubbles: true}));
    ['keydown', 'keypress', 'keyup'].forEach(t => i.dispatchEvent(new KeyboardEvent(t, {key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true})));
    if (i.form && i.form.requestSubmit) try { i.form.requestSubmit(); } catch (e) { }
    if (window.AnantPlay && AnantPlay.searched) AnantPlay.searched();
  };

  const now = pick();
  if (now) { if (window.AnantPlay) AnantPlay.searched(); open(now); return; }
  watch();
  let n = 0, opened = false;
  const timer = setInterval(() => {
    if (isChallenge()) return;
    const i = field();
    if (i) { clearInterval(timer); type(i); return; }
    if (n++ > 2 && !opened) {
      const b = [...document.querySelectorAll('button,a,[role=button],svg,div,span')].find(e => /search/i.test(label(e)) && e.children.length < 6 && (() => { const t = e.closest('button,a,[role=button]') || e, r = t.getBoundingClientRect(); return r.width > 14 && r.height > 14; })());
      if (b) { opened = true; (b.closest('button,a,[role=button]') || b).click(); }
    }
    if (n > 40) { clearInterval(timer); window.__fpQ = null; }
  }, 300);
})
