// Records what a site's own scripts do when a phone user taps a poster or a download button.
// Runs in Chromium (Android) and Firefox (Gecko, GeckoView user agent) on a CI runner.
// Only pages are opened; nothing is downloaded and no form is submitted.
import { chromium, firefox } from 'playwright';
import fs from 'node:fs';
import path from 'node:path';

const [outDir, ...sites] = process.argv.slice(2);
fs.mkdirSync(outDir, { recursive: true });

const HOOK = `(() => {
  if (window.__hiHooked) return; window.__hiHooked = true;
  const report = entry => { try { entry.page = location.href; window.__hiReport && window.__hiReport(JSON.stringify(entry)); } catch (e) {} };
  const where = () => { try { return (new Error().stack || '').split('\\n').slice(2, 6).map(s => s.trim()).join(' | ').slice(0, 500); } catch (e) { return ''; } };
  const watched = /^(click|mousedown|mouseup|pointerdown|pointerup|touchstart|touchend|auxclick)$/;
  const open = window.open;
  window.open = function (url, target, features) {
    report({ type: 'window.open', url: String(url), target: String(target || ''), where: where() });
    return open.apply(this, arguments);
  };
  const add = EventTarget.prototype.addEventListener;
  EventTarget.prototype.addEventListener = function (type, fn, options) {
    if (watched.test(type)) {
      let who = '?';
      try {
        who = this === window ? 'window' : this === document ? 'document' :
          (this.tagName || '?').toLowerCase() + (this.id ? '#' + this.id : '') +
          (typeof this.className === 'string' && this.className ? '.' + this.className.trim().split(/\\s+/).slice(0, 2).join('.') : '');
      } catch (e) {}
      const capture = typeof options === 'boolean' ? options : !!(options && options.capture);
      let script = ''; try { script = (document.currentScript && document.currentScript.src) || ''; } catch (e) {}
      let source = ''; try { source = String(fn).slice(0, 200); } catch (e) {}
      report({ type: 'listen', event: type, who, capture, script, source, where: script ? '' : where() });
    }
    return add.apply(this, arguments);
  };
  for (const name of ['preventDefault', 'stopPropagation', 'stopImmediatePropagation']) {
    const original = Event.prototype[name];
    Event.prototype[name] = function () {
      if (watched.test(this.type) && this.isTrusted) report({ type: name, event: this.type, where: where() });
      return original.apply(this, arguments);
    };
  }
  const describe = el => {
    if (!el || !el.tagName) return '';
    const a = el.closest && el.closest('a[href]');
    return el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + (a ? ' in a[href=' + a.href.slice(0, 160) + ' target=' + (a.target || '') + ']' : '');
  };
  for (const type of ['touchstart', 'touchend', 'pointerdown', 'mousedown', 'click']) {
    add.call(window, type, e => {
      if (!e.isTrusted) return;
      const x = e.clientX ?? (e.changedTouches && e.changedTouches[0] && e.changedTouches[0].clientX);
      const y = e.clientY ?? (e.changedTouches && e.changedTouches[0] && e.changedTouches[0].clientY);
      let stack = [];
      try { stack = document.elementsFromPoint(x, y).slice(0, 5).map(describe); } catch (err) {}
      report({ type: 'event', event: type, target: describe(e.target), stack });
      setTimeout(() => report({ type: 'after', event: type, defaultPrevented: e.defaultPrevented }), 0);
    }, true);
  }
})();`;

// Runs in the page: what sits on the page and where.
const STRUCTURE = () => {
  const rect = el => { const r = el.getBoundingClientRect(); return { x: Math.round(r.left), y: Math.round(r.top), w: Math.round(r.width), h: Math.round(r.height) }; };
  const visible = el => { const r = el.getBoundingClientRect(); const s = getComputedStyle(el); return r.width > 4 && r.height > 4 && s.visibility !== 'hidden' && s.display !== 'none'; };
  const describe = el => {
    if (!el) return null;
    const s = getComputedStyle(el); const a = el.closest('a[href]');
    return { tag: el.tagName.toLowerCase(), id: el.id || '', cls: typeof el.className === 'string' ? el.className.slice(0, 80) : '',
      position: s.position, z: s.zIndex, opacity: s.opacity, bg: s.backgroundColor, pointer: s.pointerEvents,
      href: a ? a.href.slice(0, 200) : '', target: a ? a.target : '', rect: rect(el) };
  };
  // Posters: image links to a page of this site other than its home page (the logo is not one).
  const posters = Array.from(document.querySelectorAll('a[href]')).filter(a => a.querySelector('img') && visible(a) &&
      a.hostname === location.hostname && a.pathname.length > 1 && a.getBoundingClientRect().height >= 40)
    .slice(0, 12).map(a => ({ href: a.href, target: a.target, onclick: !!a.getAttribute('onclick'), rel: a.rel, rect: rect(a), text: (a.innerText || a.title || '').trim().slice(0, 80) }));
  const buttons = Array.from(document.querySelectorAll('a,button,[role="button"],input[type="button"],input[type="submit"]'))
    .filter(el => visible(el) && (el.innerText || el.value || '').trim().length <= 40 &&
      /hub ?cloud|hub ?drive|download|get links|g-?drive|continue|verify/i.test(el.innerText || el.value || ''))
    .slice(0, 16).map(el => ({ tag: el.tagName.toLowerCase(), text: (el.innerText || el.value || '').trim().slice(0, 60), href: el.href || '', target: el.target || '', onclick: !!el.getAttribute('onclick'), rect: rect(el) }));
  const overlays = Array.from(document.querySelectorAll('body *')).filter(el => {
    const s = getComputedStyle(el); if (s.position !== 'fixed' && s.position !== 'absolute') return false;
    const r = el.getBoundingClientRect(); return r.width >= innerWidth * 0.5 && r.height >= innerHeight * 0.3;
  }).slice(0, 20).map(describe);
  const scripts = Array.from(document.scripts).map(s => s.src).filter(Boolean).slice(0, 80);
  const inline = Array.from(document.scripts).filter(s => !s.src).map(s => s.textContent || '')
    .filter(t => /window\.open|addEventListener\(['"](click|mousedown|touch|pointer)/.test(t)).slice(0, 12).map(t => t.slice(0, 600));
  const iframes = Array.from(document.querySelectorAll('iframe')).slice(0, 20).map(f => ({ src: (f.src || '').slice(0, 200), rect: rect(f) }));
  const atPoster = posters[0] ? document.elementsFromPoint(posters[0].rect.x + posters[0].rect.w / 2, posters[0].rect.y + posters[0].rect.h / 2).slice(0, 5).map(describe) : [];
  return { title: document.title, viewport: { w: innerWidth, h: innerHeight }, posters, buttons, overlays, scripts, inline, iframes, atPoster };
};

const ENGINES = [
  ['chromium', chromium, { userAgent: 'Mozilla/5.0 (Linux; Android 16; 25053PC47G) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36',
    viewport: { width: 412, height: 915 }, deviceScaleFactor: 2.625, isMobile: true, hasTouch: true }],
  ['firefox', firefox, { userAgent: 'Mozilla/5.0 (Android 16; Mobile; rv:146.0) Gecko/146.0 Firefox/146.0',
    viewport: { width: 412, height: 915 }, hasTouch: true }],
];

async function tapAndWatch(context, page, events, point, label, shotPath) {
  const before = page.url();
  const pagesBefore = context.pages().length;
  const mark = events.length;
  let input = 'touch';
  try {
    await page.touchscreen.tap(point.x, point.y);
  } catch (error) {
    input = 'mouse';
    await page.mouse.click(point.x, point.y).catch(() => {});
  }
  await page.waitForTimeout(5000);
  const newPages = context.pages().slice(pagesBefore).map(p => p.url());
  await page.screenshot({ path: shotPath }).catch(() => {});
  return { label, input, point, urlBefore: before, urlAfter: page.url(), navigated: page.url() !== before, newPages,
    events: events.slice(mark).filter(e => e.type !== 'listen') };
}

async function probe(engineName, type, options, site) {
  const tag = engineName + '-' + new URL(site).hostname.replace(/\W+/g, '_');
  const result = { engine: engineName, site, steps: [], errors: [] };
  let browser;
  try {
    browser = await type.launch();
    let context;
    try { context = await browser.newContext(options); }
    catch (error) { const { hasTouch, isMobile, ...rest } = options; context = await browser.newContext(rest); result.errors.push('context: ' + error.message.slice(0, 200)); }
    const events = [];
    await context.exposeBinding('__hiReport', (_source, json) => { try { events.push(JSON.parse(json)); } catch (e) {} });
    await context.addInitScript(HOOK);
    const navigations = [];
    context.on('request', request => {
      if (!request.isNavigationRequest()) return;
      let main = null;
      // A popup's first request comes before its frame exists.
      try { main = request.frame() === request.frame().page()?.mainFrame(); } catch (error) {}
      navigations.push({ url: request.url().slice(0, 300), main });
    });
    const page = await context.newPage();
    const load = async url => {
      await page.goto(url, { waitUntil: 'domcontentloaded', timeout: 60000 });
      await page.waitForTimeout(9000);
    };
    await load(site);
    result.home = await page.evaluate(STRUCTURE);
    result.listeners = events.filter(e => e.type === 'listen');
    await page.screenshot({ path: path.join(outDir, tag + '-home.png') });
    const posters = result.home.posters;
    for (const [index, poster] of posters.slice(0, 2).entries()) {
      for (const attempt of [1, 2]) {
        await load(site).catch(error => result.errors.push('reload: ' + error.message.slice(0, 200)));
        const fresh = (await page.evaluate(STRUCTURE)).posters[index] || poster;
        const point = { x: fresh.rect.x + fresh.rect.w / 2, y: Math.min(fresh.rect.y + fresh.rect.h / 3, 880) };
        result.steps.push(await tapAndWatch(context, page, events, point, `poster ${index + 1} tap ${attempt}`,
          path.join(outDir, `${tag}-poster${index + 1}-tap${attempt}.png`)));
        for (const extra of context.pages().slice(1)) await extra.close().catch(() => {});
      }
    }
    const movie = posters.find(p => p.href && new URL(p.href).hostname === new URL(site).hostname);
    if (movie) {
      result.movie = movie.href;
      await load(movie.href).catch(error => result.errors.push('movie: ' + error.message.slice(0, 200)));
      result.moviePage = await page.evaluate(STRUCTURE);
      await page.screenshot({ path: path.join(outDir, tag + '-movie.png'), fullPage: false });
      const button = result.moviePage.buttons.find(b => /hub ?cloud|hub ?drive|g-?drive/i.test(b.text) && b.rect.y > 0) ||
        result.moviePage.buttons.find(b => /download/i.test(b.text) && b.rect.y > 0);
      result.movieButton = button || null;
      if (button) {
        await page.evaluate(y => window.scrollTo(0, Math.max(0, y - 300)), button.rect.y);
        await page.waitForTimeout(1500);
        const again = (await page.evaluate(STRUCTURE)).buttons.find(b => b.text === button.text) || button;
        const point = { x: again.rect.x + again.rect.w / 2, y: again.rect.y + again.rect.h / 2 };
        result.steps.push(await tapAndWatch(context, page, events, point, 'download button: ' + button.text,
          path.join(outDir, tag + '-button.png')));
      }
    }
    result.navigations = navigations.slice(0, 120);
  } catch (error) {
    result.errors.push(String(error && error.message || error).slice(0, 400));
  } finally {
    if (browser) await browser.close().catch(() => {});
  }
  fs.writeFileSync(path.join(outDir, tag + '.json'), JSON.stringify(result, null, 1));
  return result;
}

const targets = {};
for (const site of sites) {
  for (const [name, type, options] of ENGINES) {
    const result = await probe(name, type, options, site);
    console.log(`${name} ${site}: title=${result.home?.title ?? '-'} posters=${result.home?.posters?.length ?? 0} ` +
      `steps=${result.steps.length} errors=${result.errors.length}`);
    if (result.movie && !targets[site]) targets[site] = { movie: result.movie, button: result.movieButton ? result.movieButton.text : '' };
  }
}
fs.writeFileSync(path.join(outDir, 'targets.json'), JSON.stringify(targets));
if (process.env.GITHUB_OUTPUT) fs.appendFileSync(process.env.GITHUB_OUTPUT, 'targets=' + JSON.stringify(targets) + '\n');
