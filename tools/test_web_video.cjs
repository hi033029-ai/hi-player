"use strict";
// Which website videos open in HiOne's player, and which stay on the page. Runs with the next approved validation.
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const source = fs.readFileSync(path.join(__dirname, "../experiments/gecko-browser/assets/hi-gecko/web-video.js"), "utf8");

class Element {
  constructor(names = "") { this.names = names; this.id = ""; this.parentElement = null; }
  hasAttribute() { return false; }
  getAttribute(name) { return name === "class" ? this.names : null; }
  contains(other) { for (let at = other; at; at = at.parentElement) if (at === this) return true; return false; }
  closest() { return null; }
}
class HTMLVideoElement extends Element {
  constructor(parent, values) {
    super();
    this.parentElement = parent;
    Object.assign(this, {muted:false, volume:1, paused:true, ended:false, duration:600, currentTime:0,
      currentSrc:"https://cdn.example/film.mp4", isConnected:true, width:320, height:180}, values);
  }
  getBoundingClientRect() { return {left:0, top:0, right:this.width, bottom:this.height, width:this.width, height:this.height}; }
  pause() { this.paused = true; }
  play() { this.paused = false; return Promise.resolve(); }
}

function page({url = "https://site.example/watch", names = "player", video = {}, handoff = true} = {}) {
  const listeners = {}, messages = [], sent = [];
  const listen = (type, listener) => { (listeners[type] ||= []).push(listener); };
  const fire = (type, event) => (listeners[type] || []).forEach(listener => listener(event));
  const clock = {now:1000000};
  const body = new Element();
  const box = new Element(names);
  box.parentElement = body;
  const player = new HTMLVideoElement(box, video);
  const document = {contentType:"text/html", body, documentElement:new Element(), fullscreenElement:null,
    addEventListener:listen, elementsFromPoint:() => [player], querySelectorAll:() => [player]};
  const address = new URL(url);
  vm.runInNewContext(source, {window:{addEventListener:listen}, document, location:address, navigator:{userAgent:"Fixture"},
    URL, Element, HTMLVideoElement, Date:{now:() => clock.now},
    browser:{runtime:{sendNativeMessage:async (_app, message) => { sent.push(message); return JSON.stringify({handoff}); },
      onMessage:{addListener:listener => messages.push(listener)}}}});
  const settle = () => new Promise(resolve => setImmediate(resolve));
  return {player, sent, clock, settle,
    tap(x = 20, y = 20) { fire("pointerdown", {isTrusted:true, clientX:x, clientY:y}); fire("pointerup", {isTrusted:true, clientX:x, clientY:y}); },
    drag() { fire("pointerdown", {isTrusted:true, clientX:20, clientY:20}); fire("pointerup", {isTrusted:true, clientX:20, clientY:120}); },
    async start(values = {}) { Object.assign(player, values, {paused:false}); fire("play", {target:player}); await settle(); },
    async event(type) { fire(type, {target:player}); await settle(); },
    async message(value) { messages.forEach(listener => listener(value)); await settle(); }};
}

(async () => {
  let site = page();
  site.tap(); await site.start();
  assert.equal(site.sent.length, 1);
  assert.equal(site.sent[0].kind, "play-video");
  assert.equal(site.sent[0].page, "https://site.example/watch");
  assert.equal(site.sent[0].urls[0], "https://cdn.example/film.mp4");
  assert.equal(site.player.paused, true);
  await site.message({kind:"video-return"});
  assert.equal(site.player.paused, false, "a video HiOne can't play carries on");

  site = page(); await site.start();
  assert.equal(site.sent.length, 0, "a video that starts by itself stays");
  site = page({video:{muted:true}}); site.tap(20, 400); await site.start();
  assert.equal(site.sent.length, 0, "a silent preview stays");
  site = page(); site.drag(); await site.start();
  assert.equal(site.sent.length, 0, "scrolling is not a tap");
  site = page(); site.tap(20, 400); site.clock.now += 5000; await site.start();
  assert.equal(site.sent.length, 0, "an old tap elsewhere does not count");
  site = page({video:{width:120, height:68}}); site.tap(); await site.start();
  assert.equal(site.sent.length, 0, "a tiny video stays");

  for (const names of ["ad", "video-ad", "jw-flag-ads", "vjs-ad-playing", "preroll"]) {
    site = page({names}); site.tap(); await site.start();
    assert.equal(site.sent.length, 0, `${names} is an ad`);
  }
  for (const names of ["no-ads", "ad-free", "header", "download", "adblock-notice"]) {
    site = page({names}); site.tap(); await site.start();
    assert.equal(site.sent.length, 1, `${names} is not an ad`);
  }

  site = page({video:{duration:15, currentSrc:"https://cdn.example/spot.mp4"}});
  site.tap(); await site.start();
  assert.equal(site.sent.length, 0, "a short ad stays");
  site.clock.now += 20000; await site.event("emptied");
  await site.start({duration:600, currentSrc:"https://cdn.example/film.mp4"});
  assert.equal(site.sent.length, 1, "the film after the ad opens");

  site = page({handoff:false}); site.tap(); await site.start(); await site.event("playing");
  assert.equal(site.sent.length, 1, "a refused video is asked about once");
  assert.equal(site.player.paused, false, "and plays on");

  site = page(); await site.event("encrypted"); site.tap(); await site.start();
  assert.equal(site.sent.length, 0, "a protected video stays");

  site = page({video:{currentSrc:"blob:https://site.example/1"}}); site.tap(); await site.start();
  assert.equal(site.sent.length, 0);
  await site.message({kind:"network-media", url:"https://cdn.example/master.m3u8?t=1", mime:"text/plain"});
  assert.equal(site.sent.length, 1);
  assert.equal(site.sent[0].urls[0], "https://cdn.example/master.m3u8?t=1");
  assert.deepEqual(Array.from(site.sent[0].servers), ["https://cdn.example"]);

  for (const url of ["https://m.youtube.com/watch?v=1", "https://www.tiktok.com/@a/video/1"]) {
    site = page({url}); site.tap(); await site.start();
    assert.equal(site.sent.length, 0, `${url} keeps its own player`);
  }
  console.log("Website video fixtures passed.");
})().catch(error => { console.error(error); process.exitCode = 1; });
