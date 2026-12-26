"use strict";
(() => {
  if (location.hostname === "challenges.cloudflare.com" || location.hostname.includes("turnstile") ||
    location.pathname.includes("/cdn-cgi/") || location.search.includes("__cf_chl_")) return;
  if (document.contentType && document.contentType.toLowerCase() !== "text/html") return;
  const send = value => browser.runtime.sendNativeMessage("hi_player", value).then(response =>
    typeof response === "string" ? JSON.parse(response) : response);
  const helperResult = ok => {
    if (window.top === window) send({kind:"helper-status",page:location.href,ok}).catch(() => {});
  };
  const mobileVideoSite = /(^|\.)tiktok\.com$/i.test(location.hostname || "");
  let clickGuard = false;
  send({kind:"bootstrap"}).then(settings => {
    clickGuard = !mobileVideoSite && !!(settings && settings.clickGuard);
    if (!mobileVideoSite && settings && settings.css) {
      const apply = () => {
        if (!document.documentElement) return;
        const style = document.createElement("style"); style.textContent = settings.css; document.documentElement.appendChild(style);
      };
      if (document.documentElement) apply(); else document.addEventListener("DOMContentLoaded",apply,{once:true});
    }
    browser.runtime.sendMessage({kind:"helpers",adBlock:!mobileVideoSite && !!(settings && settings.adBlock),pageSkipper:!mobileVideoSite && !!(settings && settings.pageSkipper),skipSpeed:settings && settings.skipSpeed,autoContinue:!(settings && settings.autoContinue === false),skipperPref:!!(settings && (settings.pageSkipperPref ?? settings.pageSkipper))})
      .then(applied => helperResult(applied === true), () => helperResult(false));
  }).catch(() => helperResult(false));
  let refreshModes = () => {};
  if (window.top === window) {
    const port = browser.runtime.connectNative("hi_player");
    let generate = null, bar = null, timer = 0, expiry = 0, attempts = 0;
    function endGenerate() {
      clearTimeout(timer); timer = 0; clearTimeout(expiry);
      bar?.remove(); bar = null; generate = null;
    }
    window.addEventListener("pagehide", endGenerate);
    // Ad scripts lay an invisible layer over the page (or over a link) so the first tap
    // opens an ad instead of reaching what is underneath. That is why taps on posters and
    // buttons "do nothing".
    const sameSite = (host, other) => {
      const root = value => value.split(".").slice(-2).join(".");
      return root(host) === root(other);
    };
    const overlayish = element => {
      if (!(element instanceof Element) || element === document.documentElement || element === document.body) return false;
      let box, style;
      try { box = element.getBoundingClientRect(); style = getComputedStyle(element); } catch (_) { return false; }
      if (style.position !== "fixed" && style.position !== "absolute") return false;
      if (box.width < innerWidth * 0.5 || box.height < innerHeight * 0.3) return false;
      if (element.matches('dialog,[role="dialog"],[role="alertdialog"],[aria-modal="true"],[popover]')) return false;
      if (parseFloat(style.opacity) < 0.1) return true;
      const alpha = /^rgba\(.*,\s*([\d.]+)\)$/.exec(style.backgroundColor);
      const clear = style.backgroundColor === "transparent" || (alpha && parseFloat(alpha[1]) < 0.05);
      if (!clear || style.backgroundImage !== "none" || (element.textContent || "").trim()) return false;
      return !element.querySelector("img,video,audio,canvas,svg,picture,iframe,input,textarea,select,button");
    };
    // Invisible AND built like an ad layer: a link to another site, or a z-index only ad
    // scripts use. A transparent "tap outside to close" backdrop is left alone.
    const hijackLayer = element => {
      const z = parseInt(getComputedStyle(element).zIndex, 10);
      if (Number.isFinite(z) && z >= 1000000) return true;
      const anchor = element.closest("a[href]");
      return !!anchor && !!anchor.hostname && !sameSite(anchor.hostname, location.hostname);
    };
    const linkHref = element => {
      const anchor = element && element.closest ? element.closest("a[href]") : null;
      return anchor instanceof HTMLAnchorElement && (anchor.protocol === "https:" || anchor.protocol === "http:") &&
        !anchor.hasAttribute("download") && !overlayish(anchor) ? anchor.href : "";
    };
    // Tell the browser what each tap starts on, before any page script runs. A new window that
    // opens on a tap of a same-site link, or of plain page content, is an ad popunder, not
    // something the person asked for; a link to that site or a button can open windows.
    const tapControl = element => {
      if (!(element instanceof Element) || overlayish(element)) return false;
      if (element.closest('a,button,[role="button"],[role="link"],input,select,label,summary,[onclick]')) return true;
      for (let node = element, depth = 0; node && node !== document.body && depth < 4; node = node.parentElement, depth++) {
        try { if (getComputedStyle(node).cursor === "pointer") return true; } catch (_) { return false; }
      }
      return false;
    };
    window.addEventListener("pointerdown", event => {
      if (!event.isTrusted || !event.isPrimary || event.button !== 0) return;
      const target = event.target instanceof Element ? event.target : null;
      port.postMessage({kind:"tap-start", page:location.href, href:linkHref(target), control:tapControl(target)});
      const element = pressed(event);
      if (searchBox && searchBox.isConnected && element && element !== searchBox && beside(searchBox, element)) {
        const choice = element.closest('[role="option"],li');
        noteSearch(searchBox, null, choice ? choice.textContent.trim() : "");
      } else if (isSearchBox(element)) searchBox = element;
    }, true);
    // A search can open its results in a new tab. The keyboard's Search key is not a tap, and many
    // magnifier icons are not real buttons, so the browser is told about the search itself. It
    // then lets a window through only when that window goes to this search. Sign-in and contact
    // fields are never looked at.
    let searchBox = null;
    const pressed = event => {
      const element = event.composedPath()[0];
      return element instanceof Element ? element : null;
    };
    const isSearchBox = element => {
      const line = element instanceof HTMLInputElement && (element.type === "search" || element.type === "text");
      if (!line && !(element instanceof HTMLTextAreaElement)) return false;
      const about = ["name", "id", "class", "placeholder", "aria-label", "title", "autocomplete"]
        .map(name => element.getAttribute(name) || "").join(" ");
      if (/user|login|mail|phone|pass|otp|card|cvv|address/i.test(about) && element.type !== "search") return false;
      if (element.type === "search" || element.closest('[role="search"]') || element.getAttribute("role") === "searchbox" ||
        element.inputMode === "search" || element.enterKeyHint === "search" ||
        /^(?:q|s|k|w|wd|kw)$/i.test(element.getAttribute("name") || "") || /search|query|keyword|find/i.test(about)) return true;
      // A form with one line to fill in and nothing private in it.
      const form = line && element.form;
      return !!form && !form.querySelector('input[type="password"],input[type="email"],input[type="tel"],textarea') &&
        form.querySelectorAll('input:not([type]),input[type="text"]').length === 1;
    };
    const beside = (box, element) => {
      if ((box.form && box.form.contains(element)) || element.closest('[role="option"]')) return true;
      for (let around = box.parentElement, depth = 0; around && around !== document.body && depth < 4; around = around.parentElement, depth++)
        if (around.contains(element)) return true;
      return false;
    };
    const noteSearch = (box, submitter, choice) => {
      const typed = box.value.trim().slice(0, 200);
      if (!typed) return;
      let action = "";
      if (box.form) try {
        const where = new URL(submitter?.getAttribute("formaction") || box.form.getAttribute("action") || "", document.baseURI);
        if (where.protocol === "https:" || where.protocol === "http:") action = where.origin + where.pathname;
      } catch (_) {}
      port.postMessage({kind:"search", page:location.href, words:choice ? [typed, choice.slice(0, 200)] : [typed], action});
    };
    window.addEventListener("input", event => {
      if (event.isTrusted && isSearchBox(pressed(event))) searchBox = pressed(event);
    }, true);
    window.addEventListener("keydown", event => {
      if (!event.isTrusted || (event.key !== "Enter" && event.keyCode !== 13)) return;
      const box = pressed(event);
      if (isSearchBox(box)) { searchBox = box; noteSearch(box, null, ""); }
    }, true);
    window.addEventListener("submit", event => {
      // Only a box the person used: a page can submit forms of its own.
      if (event.isTrusted && searchBox && searchBox.form === event.target) noteSearch(searchBox, event.submitter, "");
    }, true);
    // Some ad scripts cancel the touch itself (preventDefault on touchend) after opening their
    // popup, so the browser never sends a click and the link simply does nothing. When that
    // happens to a tap on a real link and nothing follows, ask the browser to open the link.
    let touchTap = null;
    let pendingTouch = null;
    window.addEventListener("click", () => { if (pendingTouch) pendingTouch.clicked = true; }, true);
    window.addEventListener("touchstart", event => {
      touchTap = null;
      if (!event.isTrusted || event.touches.length !== 1) return;
      const point = event.touches[0];
      const href = linkHref(event.target instanceof Element ? event.target : null);
      if (href && href.split("#")[0] !== location.href.split("#")[0])
        touchTap = {x: point.clientX, y: point.clientY, at: Date.now(), href, start: event, moved: false, clicked: false};
    }, {capture: true, passive: true});
    window.addEventListener("touchmove", event => {
      const point = event.touches[0];
      if (touchTap && point && Math.hypot(point.clientX - touchTap.x, point.clientY - touchTap.y) > 12) touchTap.moved = true;
    }, {capture: true, passive: true});
    window.addEventListener("touchend", event => {
      const tap = touchTap;
      touchTap = null;
      if (!tap || tap.moved || !event.isTrusted || event.touches.length || Date.now() - tap.at > 900) return;
      const page = location.href;
      pendingTouch = tap;
      let left = false;
      const away = () => { left = true; };
      window.addEventListener("beforeunload", away, {once: true});
      window.addEventListener("pagehide", away, {once: true});
      setTimeout(() => {
        window.removeEventListener("beforeunload", away);
        window.removeEventListener("pagehide", away);
        if (pendingTouch === tap) pendingTouch = null;
        // Read after every page script had its turn: was the touch cancelled, and did nothing
        // (no click, no navigation) follow?
        const cancelled = event.defaultPrevented || tap.start.defaultPrevented;
        if (!cancelled || tap.clicked || left || location.href !== page || document.hidden) return;
        port.postMessage({kind:"rescue-tap", page, href:tap.href, hrefs:[tap.href], reason:"touch"});
      }, 450);
    }, {capture: true, passive: true});
    // Registered at document_start, so this runs before any page script sees the tap:
    // when the tap lands on such a layer, drop the layer's ad and press what is beneath.
    window.addEventListener("click", event => {
      if (!clickGuard || !event.isTrusted || event.button !== 0) return;
      let stack;
      try { stack = document.elementsFromPoint(event.clientX, event.clientY); } catch (_) { return; }
      const top = stack[0];
      if (!top || !overlayish(top) || !hijackLayer(top)) return;
      event.preventDefault();
      event.stopImmediatePropagation();
      // Let every later tap fall straight through the layer, including onto embedded players.
      try { top.style.setProperty("pointer-events", "none", "important"); } catch (_) {}
      const hit = stack.slice(1).find(element => !overlayish(element) && element !== document.documentElement && element !== document.body);
      if (!hit) return;
      const control = hit.closest('a[href],button,[role="button"],input,select,textarea,label,summary') || hit;
      port.postMessage({kind:"download-click", page:location.href, target:linkHref(control)});
      try {
        if (typeof control.click === "function") control.click();
        else control.dispatchEvent(new MouseEvent("click", {bubbles:true, cancelable:true, clientX:event.clientX, clientY:event.clientY}));
      } catch (_) {}
    }, true);
    // If the page cancels a tap on a real link (ad scripts do this to open a popup first),
    // or a layer above the link took the tap, and nothing happens, ask the browser to follow
    // the link. Every real link under the finger is offered, never the invisible layers.
    window.addEventListener("click", event => {
      if (!event.isTrusted || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
      const page = location.href, here = page.split("#")[0];
      const target = event.target instanceof Element ? event.target : null;
      const own = target ? target.closest("a[href]") : null;
      // The tap landed on an invisible layer (or on a link that is one), so it never reached
      // the link beneath it. A plain tap on a button or card is never treated this way.
      const covered = !!target && (overlayish(target) || (!!own && overlayish(own)));
      const hrefs = [];
      const offer = element => {
        const href = linkHref(element);
        if (href && href.split("#")[0] !== here && !hrefs.includes(href)) hrefs.push(href);
      };
      offer(target);
      if (covered) {
        try { document.elementsFromPoint(event.clientX, event.clientY).slice(0, 8).forEach(offer); } catch (_) {}
      }
      if (!hrefs.length) return;
      let left = false;
      const away = () => { left = true; };
      window.addEventListener("beforeunload", away, {once:true});
      window.addEventListener("pagehide", away, {once:true});
      setTimeout(() => {
        window.removeEventListener("beforeunload", away);
        window.removeEventListener("pagehide", away);
        if (left || (!event.defaultPrevented && !covered) || location.href !== page || document.hidden) return;
        port.postMessage({kind:"rescue-tap", page, href:hrefs[0], hrefs, reason:covered ? "covered" : "popup"});
      }, 650);
    }, true);
    document.addEventListener("visibilitychange", () => { if (document.hidden) endGenerate(); });
    document.addEventListener("click", event => {
      if (!event.isTrusted || event.button !== 0) return;
      if (bar && bar.contains(event.target)) { endGenerate(); return; }
      endGenerate();
      const button = event.target.closest?.('a,button,[role="button"],input[type="submit"],input[type="button"]');
      if (!button) {
        port.postMessage({kind:"clear-download-click", page:location.href});
        return;
      }
      if (button instanceof HTMLAnchorElement && !event.ctrlKey && !event.metaKey && !event.shiftKey && !event.altKey) {
        const file = button.protocol === "https:" || button.protocol === "http:";
        if (file && !button.hasAttribute("download") && /\.(?:mkv|mp4|webm|mov|avi|mp3|m4a|flac|pdf|zip|rar|7z|apk)$/i.test(button.pathname)) {
          button.target = "_blank";
          button.relList.add("noopener");
        }
      }
      const label = [button.getAttribute("aria-label"), button.textContent, button.value].filter(Boolean).join(" ").slice(0, 240);
      if (/generate(?: direct)? (?:download )?link/i.test(label) && !button.closest("form")) {
        generate = button; attempts = 0;
        expiry = setTimeout(endGenerate, 15000);
      }
      port.postMessage({kind:"download-click", page:location.href, target:button.href || ""});
    }, true);
    // Keep the page's own player and session alive, including its buffered media.
    const mediaElement = () => {
      const media = Array.from(document.querySelectorAll("video,audio"));
      return media.find(item => !item.paused && !item.ended) ||
        media.find(item => item.readyState >= 2 && item.currentTime > 0);
    };
    const shuffleButton = () => Array.from(document.querySelectorAll(
      'button[aria-pressed][aria-label*="shuffle" i], [role="button"][aria-pressed][aria-label*="shuffle" i]'
    )).find(button => !button.disabled && button.getAttribute("aria-disabled") !== "true" && button.getClientRects().length);
    let lastModes = "";
    const reportModes = (force = false) => {
      const media = mediaElement();
      const shuffle = media && shuffleButton();
      const state = {kind: "media-modes", page: location.href, canRepeat: !!media && Number.isFinite(media.duration),
        repeat: !!media && media.loop, canShuffle: !!shuffle, shuffle: !!shuffle && shuffle.getAttribute("aria-pressed") === "true"};
      const serialized = JSON.stringify(state);
      if (force || lastModes !== serialized) {
        lastModes = serialized;
        port.postMessage(state);
      }
    };
    refreshModes = reportModes;
    let restoreMini = () => {};
    const enterMini = () => {
      restoreMini();
      const video = mediaElement();
      if (!(video instanceof HTMLVideoElement)) return;
      const hadControls = video.controls;
      const style = document.createElement("style");
      video.setAttribute("data-hi-mini", "");
      video.controls = true;
      const ownsPopover = !video.hasAttribute("popover") && typeof video.showPopover === "function";
      if (ownsPopover) {
        video.setAttribute("popover", "manual");
        try { video.showPopover(); } catch (_) { video.removeAttribute("popover"); }
      }
      style.textContent = 'video[data-hi-mini]{position:fixed!important;inset:auto 8px 72px auto!important;width:min(75vw,420px)!important;height:auto!important;max-height:45vh!important;aspect-ratio:16/9;object-fit:contain!important;transform:none!important;margin:0!important;padding:0!important;background:black;z-index:2147483647!important;pointer-events:auto!important}';
      document.documentElement.appendChild(style);
      restoreMini = () => {
        style.remove();
        video.removeAttribute("data-hi-mini");
        if (ownsPopover) video.removeAttribute("popover");
        video.controls = hadControls;
        restoreMini = () => {};
      };
    };
    window.addEventListener("pagehide", () => restoreMini());
    let pipStyle;
    const exitPip = () => {
      if (pipStyle) pipStyle.remove();
      pipStyle = null;
      document.querySelectorAll("[data-hi-pip-video],[data-hi-pip-parent]").forEach(element => {
        element.removeAttribute("data-hi-pip-video");
        element.removeAttribute("data-hi-pip-parent");
      });
    };
    const enterPip = () => {
      exitPip();
      restoreMini();
      const video = mediaElement();
      if (!(video instanceof HTMLVideoElement)) return;
      video.setAttribute("data-hi-pip-video", "");
      for (let parent = video.parentElement; parent; parent = parent.parentElement) parent.setAttribute("data-hi-pip-parent", "");
      pipStyle = document.createElement("style");
      pipStyle.textContent = `html,body{background:black!important}
        body *{visibility:hidden!important}
        [data-hi-pip-parent]{overflow:visible!important;transform:none!important;contain:none!important;clip-path:none!important;filter:none!important;perspective:none!important;will-change:auto!important;content-visibility:visible!important}
        video[data-hi-pip-video]{visibility:visible!important;position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;
        margin:0!important;padding:0!important;border:0!important;box-sizing:border-box!important;transform:none!important;translate:none!important;scale:none!important;min-width:0!important;min-height:0!important;max-width:none!important;max-height:none!important;object-fit:contain!important;object-position:50% 50%!important;z-index:2147483647!important}`;
      document.documentElement.appendChild(pipStyle);
    };
    let pinch = null;
    let zoomStyle;
    const distance = touches => Math.hypot(touches[1].clientX - touches[0].clientX, touches[1].clientY - touches[0].clientY);
    const resetZoom = () => {
      pinch = null;
      if (zoomStyle) zoomStyle.remove();
      zoomStyle = null;
      document.querySelectorAll("[data-hi-zoom]").forEach(video => video.removeAttribute("data-hi-zoom"));
    };
    document.addEventListener("fullscreenchange", resetZoom);
    document.addEventListener("touchstart", event => {
      const root = document.fullscreenElement;
      if (!root || event.touches.length !== 2) return;
      const video = root.matches("video") ? root : root.querySelector("video");
      if (!video) return;
      const box = video.getBoundingClientRect();
      if (!Array.from(event.touches).every(t => t.clientX >= box.left && t.clientX <= box.right && t.clientY >= box.top && t.clientY <= box.bottom)) return;
      pinch = {video, start:distance(event.touches)};
      event.preventDefault();
    }, {capture:true, passive:false});
    document.addEventListener("touchmove", event => {
      if (!pinch || event.touches.length !== 2) return;
      event.preventDefault();
      const ratio = distance(event.touches) / pinch.start;
      if (ratio > 1.18 || ratio < 0.85) {
        if (!zoomStyle) {
          zoomStyle = document.createElement("style");
          zoomStyle.textContent = 'video[data-hi-zoom="fill"]{object-fit:cover!important}video[data-hi-zoom="fit"]{object-fit:contain!important}';
          document.documentElement.appendChild(zoomStyle);
        }
        pinch.video.setAttribute("data-hi-zoom", ratio > 1 ? "fill" : "fit");
      }
    }, {capture:true, passive:false});
    for (const type of ["touchend", "touchcancel"]) document.addEventListener(type, () => { pinch = null; }, true);
    window.addEventListener("pagehide", () => { exitPip(); resetZoom(); });
    // Moving a tab into the floating window hides the page for a moment, and some sites pause
    // on that. Remember a pause that happened while hidden so the move can carry on playing.
    let pausedWhileHidden = null;
    document.addEventListener("pause", event => {
      if (document.hidden) pausedWhileHidden = {media: event.target, at: Date.now()};
    }, true);
    document.addEventListener("play", () => { pausedWhileHidden = null; }, true);
    // Only a pause caused by the move itself, not one from leaving the app earlier.
    const resumeAfterMove = () => {
      const paused = pausedWhileHidden;
      pausedWhileHidden = null;
      const media = paused && Date.now() - paused.at < 2000 ? paused.media : null;
      if (media && media.isConnected && media.paused && !media.ended) media.play().catch(() => {});
    };
    for (const type of ["playing","loadedmetadata","durationchange","ended","emptied","pause"])
      document.addEventListener(type, () => reportModes(), true);
    port.onMessage.addListener(message => {
      if (message.command === "generate-finished") { endGenerate(); return; }
      if (message.command === "retry-generate") {
        if (!generate?.isConnected || document.hidden || attempts >= 3) { endGenerate(); return; }
        if (timer) return;
        if (!bar) {
          bar = document.createElement("button");
          bar.type = "button";
          bar.style.cssText = "position:fixed;bottom:calc(88px + env(safe-area-inset-bottom));left:0;width:100%;z-index:2147483647;background:#15202a;color:white;padding:8px;border:0";
          bar.textContent = "Retrying download link · Cancel ";
          bar.append(document.createElement("progress"));
          document.documentElement.append(bar);
        }
        attempts++;
        timer = setTimeout(() => {
          timer = 0;
          if (generate?.isConnected && !generate.disabled && !document.hidden) generate.click();
          else endGenerate();
        }, attempts * 300);
        return;
      }
      if (message.command === "mini-enter") { enterMini(); return; }
      if (message.command === "mini-exit") { restoreMini(); return; }
      if (message.command === "pip-enter") { enterPip(); return; }
      if (message.command === "pip-exit") { exitPip(); return; }
      if (message.command === "float-enter") { enterPip(); setTimeout(resumeAfterMove, 300); return; }
      if (message.command === "float-exit") { exitPip(); setTimeout(resumeAfterMove, 300); return; }
      if (message.command === "video-return") { browser.runtime.sendMessage({kind:"video-return"}).catch(() => {}); return; }
      if (message.command === "media-pause") { const media = mediaElement(); if (media) media.pause(); return; }
      if (message.command === "media-toggle") {
        const media = mediaElement();
        if (media) { if (media.paused) media.play().catch(() => {}); else media.pause(); }
        return;
      }
      if (message.command === "report-modes") { reportModes(true); return; }
      if (message.command === "repeat-one") {
        const media = mediaElement();
        if (media && Number.isFinite(media.duration)) media.loop = !media.loop;
        reportModes(true);
        return;
      }
      if (message.command === "shuffle") {
        const button = shuffleButton();
        if (button) button.click();
        requestAnimationFrame(() => reportModes(true));
        return;
      }
      if (message.command !== "reader") return;
      const root = document.querySelector("article,main,[role=main]") || document.body;
      port.postMessage({kind:"reader",page:location.href,text:root ? (root.innerText || "").slice(0,150000) : ""});
    });
  }
  browser.runtime.onMessage.addListener(message => {
    if (message.kind === "network-media" && message.page.split("#")[0] === location.href.split("#")[0]) send({kind:"media",url:message.url,mime:message.mime,title:document.title || ""}).catch(() => {});
  });
  if (window.top === window) {
    let lastPlaying = false;
    let timer = 0;
    const reportPlayback = () => {
      refreshModes();
      // Muted previews (YouTube's feed, page backgrounds) are not someone watching a video.
      const playing = Array.from(document.querySelectorAll("video")).some(video =>
        !video.paused && !video.ended && !video.muted && video.volume > 0);
      if (playing !== lastPlaying) {
        lastPlaying = playing;
        send({kind:"video-playback", page:location.href, playing}).catch(() => {});
      }
      if (playing && !timer) timer = setInterval(reportPlayback, 1000);
      if (!playing && timer) { clearInterval(timer); timer = 0; }
    };
    for (const type of ["playing", "pause", "ended", "emptied", "volumechange"]) document.addEventListener(type, reportPlayback, true);
    // Tell the app the shape of the video that went fullscreen, so a vertical video stays upright.
    document.addEventListener("fullscreenchange", () => {
      const root = document.fullscreenElement;
      const video = root && (root instanceof HTMLVideoElement ? root : root.querySelector("video"));
      send({kind:"fullscreen-media", page:location.href, fullscreen:!!root,
        portrait:!!video && video.videoHeight > video.videoWidth}).catch(() => {});
    });
  }
  const report = element => {
    if (!(element instanceof HTMLMediaElement)) return;
    const url = element.currentSrc || element.src;
    if (!/^https?:\/\//i.test(url || "")) return;
    send({kind:"media",url,mime:element.type || "",title:document.title || ""}).catch(() => {});
  };
  document.addEventListener("loadedmetadata",event => report(event.target),true);
  document.addEventListener("play",event => report(event.target),true);
  document.addEventListener("DOMContentLoaded",() => document.querySelectorAll("video,audio").forEach(report),{once:true});
})();
