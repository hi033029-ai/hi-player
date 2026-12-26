"use strict";
// A video someone starts on a website plays in HiOne's own player. Ads, short clips, silent
// previews and protected videos stay on the page. Runs in every frame: players are often embedded.
(() => {
  const host = (location.hostname || "").toLowerCase();
  const onSite = name => host === name || host.endsWith("." + name);
  // YouTube's videos only play in its own player; TikTok is a feed that plays by itself.
  if (["youtube.com", "youtube-nocookie.com", "youtu.be", "tiktok.com"].some(onSite)) return;
  if (host === "challenges.cloudflare.com" || host.includes("turnstile") || location.pathname.includes("/cdn-cgi/")) return;
  if (document.contentType && document.contentType.toLowerCase() !== "text/html") return;
  const send = value => browser.runtime.sendNativeMessage("hi_player", value).then(response =>
    typeof response === "string" ? JSON.parse(response) : response);

  const SHORT_SECONDS = 45;       // Ads and clips are shorter than this.
  const TAP_MS = 4000;            // A video with sound starting this soon after a tap was asked for.
  const TAP_ON_VIDEO_MS = 15000;  // After a tap on the player itself, slow links get longer.
  const AD = /(^|[\s_-])(ads?|advert|advertisement|preroll|midroll|vast|vpaid|ima|sponsor|sponsored)([\s_-]|$)/i;
  const NOT_AD = /(^|[\s_-])(?:(?:no|non|without)[_-]?ads?|ads?[_-]?(?:free|block\w*))(?=[\s_-]|$)/gi;

  let press = null, tap = null, afterAd = 0, asking = false, handed = null;
  const wanted = new WeakSet();    // Videos the person started.
  const secured = new WeakSet();   // Copy-protected (DRM) videos.
  const begun = new WeakMap();     // When each video got the source it has now.
  const refused = new WeakMap();   // The source and tap of the last answer "stay on the page".
  const streams = [];              // HLS/DASH streams this page loaded, oldest first.
  const servers = new Set();
  const types = new Map();

  const pageAddress = () => location.href.split("#")[0];
  const silent = video => video.muted || video.volume === 0;
  const inside = (video, point) => {
    const box = video.getBoundingClientRect();
    return point.x >= box.left && point.x <= box.right && point.y >= box.top && point.y <= box.bottom;
  };
  const large = video => {
    const box = video.getBoundingClientRect();
    return box.width >= 160 && box.height >= 90;
  };
  const marked = element => {
    if (element.hasAttribute("data-ad") || element.hasAttribute("data-ad-slot") || element.hasAttribute("data-vast")) return true;
    const names = [element.id, element.getAttribute("class")].filter(name => typeof name === "string" && name).join(" ");
    return AD.test(names.replace(NOT_AD, "$1"));
  };
  // The video sits in an ad, or its player shows one over it.
  const isAd = video => {
    for (let element = video, depth = 0; element && element !== document.body && element !== document.documentElement && depth < 8;
      element = element.parentElement, depth++) if (marked(element)) return true;
    const box = video.getBoundingClientRect();
    for (const element of document.elementsFromPoint(box.left + box.width / 2, box.top + box.height / 2)) {
      if (element === video || element.contains(video)) break;
      if (marked(element)) return true;
    }
    return false;
  };
  const askedFor = (video, unmuted) => {
    const now = Date.now();
    // The film that follows an ad belongs to the tap that started the ad.
    if (!unmuted && now < afterAd && !silent(video)) return true;
    if (!tap) return false;
    const age = now - tap.at;
    if (tap.key) return age <= TAP_MS && !silent(video);
    if (inside(video, tap)) return age <= TAP_ON_VIDEO_MS;
    // Elsewhere on the page only a video with sound counts, not a silent preview, and not one
    // that a script unmutes on the first tap anywhere.
    return !unmuted && age <= TAP_MS && !silent(video);
  };
  const streamsOf = video => {
    const page = pageAddress(), since = (begun.get(video) || 0) - 5000;
    const here = streams.filter(stream => stream.page === page);
    const fresh = streams.filter(stream => stream.at >= since);
    const found = fresh.length ? fresh : here;
    // The list of all qualities comes before the single ones it names.
    const main = found.filter(stream => /master/i.test(stream.url));
    return [...main, ...found.filter(stream => !main.includes(stream))];
  };
  // What follows an ad, often in the same player, is what the person tapped for.
  const expectFilmAfter = seconds => {
    afterAd = Date.now() + (Number.isFinite(seconds) ? Math.min(seconds, 300) : 60) * 1000 + 60000;
  };
  const consider = video => {
    if (asking || !wanted.has(video) || video.paused || video.ended || video.srcObject || video.mediaKeys || secured.has(video)) return;
    const length = video.duration;
    if (!(length > 0) || !large(video)) return;
    if (length < SHORT_SECONDS || isAd(video)) { expectFilmAfter(length); return; }
    const source = video.currentSrc || video.src || "";
    const found = /^https?:/i.test(source) ? [{url:source, mime:types.get(source)}] : /^blob:/i.test(source) ? streamsOf(video) : [];
    if (!found.length) return;
    const answered = refused.get(video);
    if (answered && answered.source === source && answered.tap === tap) return;
    asking = true;
    const offered = found.slice(0, 8);
    // A live stream has no place to continue from.
    const position = length < 86400 ? Math.round(video.currentTime * 1000) : 0;
    send({kind:"play-video", page:pageAddress(), urls:offered.map(item => item.url),
      types:offered.map(item => item.mime || ""), servers:Array.from(servers),
      userAgent:navigator.userAgent, position}).catch(() => null).then(answer => {
        asking = false;
        // The app also knows ads by their address.
        if (!answer || answer.handoff !== true) { refused.set(video, {source, tap}); expectFilmAfter(length); return; }
        handed = {video, at:Date.now()};
        wanted.delete(video);
        tap = null; afterAd = 0;
        video.pause();
        if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
      });
  };

  // A scroll is not a tap: only a press that ends where it began counts.
  window.addEventListener("pointerdown", event => { press = event.isTrusted ? {x:event.clientX, y:event.clientY} : null; }, true);
  window.addEventListener("pointerup", event => {
    if (event.isTrusted && press && Math.hypot(event.clientX - press.x, event.clientY - press.y) < 12)
      tap = {x:event.clientX, y:event.clientY, at:Date.now()};
    press = null;
  }, true);
  window.addEventListener("pointercancel", () => { press = null; }, true);
  window.addEventListener("keydown", event => {
    if (!event.isTrusted || !["Enter", " ", "MediaPlayPause", "MediaPlay"].includes(event.key)) return;
    if (event.target instanceof Element && event.target.closest("input,textarea,select,[contenteditable]")) return;
    tap = {key:true, at:Date.now()};
  }, true);
  for (const type of ["play", "playing", "loadedmetadata", "durationchange", "volumechange"]) document.addEventListener(type, event => {
    const video = event.target;
    if (!(video instanceof HTMLVideoElement) || video.paused) return;
    // Some players start again right after being paused; HiOne has the sound now.
    if (handed && handed.video === video && Date.now() - handed.at < 2000) { video.pause(); return; }
    if (type === "volumechange" ? !silent(video) && askedFor(video, true) : type.startsWith("play") && askedFor(video, false)) wanted.add(video);
    consider(video);
  }, true);
  document.addEventListener("loadstart", event => { if (event.target instanceof HTMLVideoElement) begun.set(event.target, Date.now()); }, true);
  // The element got something else to play, which the person may not have asked for.
  document.addEventListener("emptied", event => { if (event.target instanceof HTMLVideoElement) wanted.delete(event.target); }, true);
  document.addEventListener("encrypted", event => { if (event.target instanceof HTMLVideoElement) secured.add(event.target); }, true);

  browser.runtime.onMessage.addListener(message => {
    if (message.kind === "video-return") {
      // HiOne could not play it: carry on here.
      const video = handed && handed.video;
      handed = null;
      if (video && video.isConnected && video.paused) video.play().catch(() => {});
      return;
    }
    if (message.kind !== "network-media") return;
    let address;
    try { address = new URL(message.url); } catch (_) { return; }
    if (servers.size < 8) servers.add(address.origin);
    types.set(message.url, message.mime);
    if (types.size > 200) types.delete(types.keys().next().value);
    if (!/mpegurl|dash\+xml/i.test(message.mime) && !/\.(?:m3u8|mpd)$/i.test(address.pathname)) return;
    if (streams.some(stream => stream.url === message.url)) return;
    streams.push({url:message.url, mime:message.mime, at:Date.now(), page:pageAddress()});
    if (streams.length > 40) streams.shift();
    document.querySelectorAll("video").forEach(consider);
  });
})();
