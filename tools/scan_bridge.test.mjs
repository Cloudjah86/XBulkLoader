import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import vm from "node:vm";

const script = fs.readFileSync(new URL("../app/src/main/assets/scan_bridge.js", import.meta.url), "utf8");
const CHUNK_CHARS = 96 * 1024;

function loadBridge(fetchImpl, xhrClass) {
  const messages = [];
  const window = {
    XBBridge: { postMessage: (raw) => messages.push(JSON.parse(raw)) },
    fetch: fetchImpl,
    XMLHttpRequest: xhrClass,
  };
  const context = vm.createContext({ window, console });
  new vm.Script(script, { filename: "scan_bridge.js" }).runInContext(context);
  return { window, messages };
}

function flush() {
  return new Promise((resolve) => setImmediate(resolve));
}

test("fetch captures UserMedia responses and chunks large bodies", async () => {
  const body = JSON.stringify({ data: { padding: "x".repeat(CHUNK_CHARS + 500) } });
  let fetchCalls = 0;
  const fakeFetch = async () => {
    fetchCalls++;
    return {
      status: 200,
      clone() { return { text: async () => body }; },
    };
  };
  const { window, messages } = loadBridge(fakeFetch, undefined);
  const url = "https://x.com/i/api/graphql/abc123/UserMedia?variables=%7B%7D";

  const response = await window.fetch(url);
  await flush();

  assert.equal(fetchCalls, 1);
  assert.equal(response.status, 200);
  assert.equal(messages.length, 2);
  assert.equal(messages[0].totalParts, 2);
  assert.equal(messages[0].status, 200);
  assert.equal(messages[0].url, url);
  assert.equal(messages[1].part, 1);
  assert.equal(messages.map((m) => m.chunk).join(""), body);
});

test("fetch ignores unrelated URLs", async () => {
  const fakeFetch = async () => ({ status: 200, clone() { return { text: async () => "{}" }; } });
  const { window, messages } = loadBridge(fakeFetch, undefined);
  await window.fetch("https://x.com/i/api/graphql/abc/HomeTimeline?variables=%7B%7D");
  await flush();
  assert.equal(messages.length, 0);
});

test("fetch forwards error status for GraphQL responses", async () => {
  const fakeFetch = async () => ({ status: 429, clone() { return { text: async () => "{\"errors\":[]}" }; } });
  const { window, messages } = loadBridge(fakeFetch, undefined);
  await window.fetch("https://x.com/i/api/graphql/abc/UserByScreenName?variables=%7B%7D");
  await flush();
  assert.equal(messages.length, 1);
  assert.equal(messages[0].status, 429);
});

test("XMLHttpRequest captures GraphQL responses", () => {
  class FakeXHR {
    constructor() {
      this.listeners = {};
      this.responseType = "";
      this.status = 0;
      this.responseText = "";
      this.responseURL = "";
    }
    open(method, url) { this.rawUrl = url; }
    send() {}
    addEventListener(type, callback) { (this.listeners[type] ||= []).push(callback); }
    fire(type) { (this.listeners[type] || []).forEach((callback) => callback()); }
  }
  const { window, messages } = loadBridge(undefined, FakeXHR);
  const xhr = new window.XMLHttpRequest();
  const url = "https://x.com/i/api/graphql/abc/UserMedia?variables=%7B%7D";
  xhr.open("GET", url);
  xhr.send();
  xhr.status = 200;
  xhr.responseURL = url;
  xhr.responseText = "{\"ok\":true}";
  xhr.fire("loadend");
  assert.equal(messages.length, 1);
  assert.equal(messages[0].chunk, "{\"ok\":true}");
});

test("bridge guard prevents double installation", async () => {
  const fakeFetch = async () => ({ status: 200, clone() { return { text: async () => "{}" }; } });
  const { window, messages } = loadBridge(fakeFetch, undefined);
  const wrapped = window.fetch;
  const context = vm.createContext({ window, console });
  new vm.Script(script).runInContext(context);
  assert.equal(window.fetch, wrapped);
  await window.fetch("https://x.com/i/api/graphql/abc/UserMedia");
  await flush();
  assert.equal(messages.length, 1);
});
