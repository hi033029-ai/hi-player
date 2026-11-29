"use strict";
// Only URL decisions and media addresses are shared; cookies and auth headers are not copied.
const sendNative = message => browser.runtime.sendNativeMessage("hi_player", message).then(response =>
  typeof response === "string" ? JSON.parse(response) : response);
const requestPage = details => {
  if (details.type === "main_frame") return details.url;
  const top = (details.frameAncestors || []).find(frame => frame.frameId === 0);
  return (top && /^https?:\/\//i.test(top.url || "") && top.url) || details.documentUrl || details.originUrl || "";
};
function isChallengeUrl(value) {
  try {
    const url = new URL(value);
    return url.hostname === "challenges.cloudflare.com" || url.hostname.includes("turnstile") || url.pathname.includes("/cdn-cgi/");
  } catch (_) { return false; }
}
let pendingFilters = 0;
function filterRequest(details) {
  if ([301,302,303,307,308].includes(details.statusCode) || isChallengeUrl(details.url) || isChallengeUrl(details.documentUrl)) return {cancel:false};
  if (pendingFilters >= 48) return {cancel:false};
  pendingFilters++;
  return new Promise(resolve => {
    let settled = false;
    const finish = blocked => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      pendingFilters--;
      resolve({cancel:blocked === true});
    };
    const timer = setTimeout(() => finish(false), 650);
    sendNative({kind:"request",url:details.url,page:requestPage(details),main:details.type === "main_frame", media:details.type === "media"})
      .then(result => finish(result?.blocked), () => finish(false));
  });
}
browser.webRequest.onHeadersReceived.addListener(filterRequest,
  {urls:["http://*/*","https://*/*"]},["blocking"]);
browser.runtime.onMessage.addListener(async (message, sender) => {
  if (sender.id !== browser.runtime.id || !sender.tab || message.kind !== "helpers") return false;
  const files = [];
  if (message.adBlock === true) files.push("hibrowser_adblock.js");
  if (message.pageSkipper === true) files.push("hibrowser_page_skipper.js");
  try {
    if (message.pageSkipper !== true) await browser.scripting.executeScript({
      target:{tabId:sender.tab.id,frameIds:[sender.frameId]},world:"MAIN",injectImmediately:true,
      func: () => { if (window.__hiEarlyTimers) window.__hiEarlyTimers.disable(); }
    });
    if (!files.length) return true;
    if (message.pageSkipper === true) {
      const speed = [1,10,30,60].includes(message.skipSpeed) ? message.skipSpeed : 30;
      await browser.scripting.executeScript({
        target:{tabId:sender.tab.id,frameIds:[sender.frameId]},world:"MAIN",injectImmediately:true,
        func: options => { window.__hiSkipOptions = options; },
        args:[{speed,autoContinue:message.autoContinue !== false}]
      });
    }
    await browser.scripting.executeScript({target:{tabId:sender.tab.id,frameIds:[sender.frameId]},files,world:"MAIN",injectImmediately:true});
    return true;
  } catch (_) { return false; }
});
browser.webRequest.onHeadersReceived.addListener(details => {
  const header = (details.responseHeaders || []).find(item => (item.name || "").toLowerCase() === "content-type");
  const mime = header ? (header.value || "").split(";")[0].trim().toLowerCase() : "";
  if (!(mime.startsWith("video/") || mime.startsWith("audio/")) && !["application/vnd.apple.mpegurl","application/x-mpegurl","application/dash+xml"].includes(mime)) return;
  if (details.tabId < 0 || !details.documentUrl) return;
  browser.tabs.sendMessage(details.tabId,{kind:"network-media",url:details.url,mime,page:details.documentUrl},{frameId:details.frameId}).catch(() => {});
},{urls:["http://*/*","https://*/*"]},["responseHeaders"]);
