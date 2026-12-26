"use strict";
// Source coverage for the next explicitly approved validation run; not run by source-only commits.
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
let beforeRequest;
let lastMessage;
const browser = {
  runtime: {
    id: "fixture",
    sendNativeMessage: async (_app, message) => { lastMessage = message; return JSON.stringify({blocked:false}); },
    onMessage: {addListener() {}}
  },
  webRequest: {
    onBeforeRequest: {addListener(listener) { beforeRequest = listener; }},
    onHeadersReceived: {addListener(listener, filter, options) { if (options.includes('blocking')) beforeRequest = listener; }}
  },
  scripting: {executeScript: async () => []},
  storage: {local: {get: async () => ({}), set: async () => {}}},
  tabs: {sendMessage: async () => {}}
};
vm.runInNewContext(fs.readFileSync(path.join(__dirname, "../experiments/gecko-browser/assets/hi-gecko/background.js"), "utf8"), {browser,URL,setTimeout,clearTimeout});
async function check(details, expected) {
  const response = await beforeRequest(details);
  assert.equal(response.cancel, false);
  assert.equal(lastMessage.page, expected);
}
(async () => {
  await check({type:"script",url:"https://ads.example/track.js",documentUrl:"https://frame.example/embed",frameAncestors:[{frameId:7,url:"https://middle.example/"},{frameId:0,url:"https://site.example/page"}]}, "https://site.example/page");
  await check({type:"main_frame",url:"https://destination.example/",documentUrl:"https://opener.example/"}, "https://destination.example/");
  await check({type:"image",url:"https://cdn.example/image",documentUrl:"https://site.example/page"}, "https://site.example/page");
  await check({type:"script",url:"https://cdn.example/script",originUrl:"https://origin.example/"}, "https://origin.example/");
  await check({type:"image",url:"https://cdn.example/image",frameAncestors:[{frameId:0,url:"about:blank"}],documentUrl:"https://site.example/page"}, "https://site.example/page");
  await check({type:"media",url:"https://cdn.example/video.mp4",documentUrl:"https://site.example/page"}, "https://site.example/page");
  assert.equal(lastMessage.media, true);
  assert.equal(lastMessage.main, false);
  browser.runtime.sendNativeMessage = async () => JSON.stringify({blocked:true});
  assert.equal((await beforeRequest({type:"script",url:"https://ads.example/track.js"})).cancel, true);
  browser.runtime.sendNativeMessage = async () => { throw new Error("Native bridge unavailable"); };
  assert.equal((await beforeRequest({type:"main_frame",url:"https://site.example/"})).cancel, false);
  browser.runtime.sendNativeMessage = () => new Promise(() => {});
  assert.equal((await beforeRequest({type:"main_frame",url:"https://site.example/"})).cancel, false);
  browser.runtime.sendNativeMessage = async () => { throw new Error("Unexpected lookup"); };
  for (const url of ["https://challenges.cloudflare.com/test", "https://widget.turnstile.example/test", "https://site.example/cdn-cgi/challenge"]) {
    assert.equal(beforeRequest({url, statusCode:200}).cancel, false);
  }
  for (const statusCode of [301,302,303,307,308]) assert.equal(beforeRequest({url:"https://site.example/go", statusCode}).cancel, false);
  console.log("Gecko request-context fixtures passed.");
})().catch(error => { console.error(error); process.exitCode = 1; });
