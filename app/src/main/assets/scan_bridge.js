(function () {
  "use strict";
  var w = window;
  if (!w || w.__xbBulkBridgeInstalled) return;
  w.__xbBulkBridgeInstalled = true;

  var GRAPHQL_PATH = /\/i\/api\/graphql\/[^/]+\/(?:UserMedia|UserByScreenName)(?:\?|$)/;
  var CHUNK_CHARS = 96 * 1024;
  var sequence = 0;

  function emit(url, status, text) {
    var target = String(url || "");
    if (!GRAPHQL_PATH.test(target)) return;
    var bridge = w.XBBridge;
    if (!bridge || typeof bridge.postMessage !== "function") return;
    var body = typeof text === "string" ? text : "";
    var totalParts = Math.max(1, Math.ceil(body.length / CHUNK_CHARS));
    var id = (++sequence) + "-" + Date.now();
    for (var part = 0; part < totalParts; part++) {
      try {
        bridge.postMessage(JSON.stringify({
          type: "gql",
          id: id,
          url: target,
          status: Number(status) || 0,
          part: part,
          totalParts: totalParts,
          chunk: body.substring(part * CHUNK_CHARS, (part + 1) * CHUNK_CHARS)
        }));
      } catch (ignored) {
        // The native bridge may be gone while the page is being destroyed.
      }
    }
  }

  var originalFetch = w.fetch;
  if (typeof originalFetch === "function") {
    w.fetch = function (input, init) {
      var requestUrl = typeof input === "string" ? input : (input && input.url) || "";
      var requestArgs = arguments;
      return originalFetch.apply(this, requestArgs).then(function (response) {
        try {
          if (GRAPHQL_PATH.test(requestUrl)) {
            response.clone().text().then(function (text) {
              emit(requestUrl, response.status, text);
            }).catch(function () {});
          }
        } catch (ignored) {}
        return response;
      });
    };
  }

  var XHR = w.XMLHttpRequest;
  if (XHR && XHR.prototype) {
    var originalOpen = XHR.prototype.open;
    var originalSend = XHR.prototype.send;
    XHR.prototype.open = function (method, url) {
      try {
        this.__xbBulkUrl = String(url);
      } catch (ignored) {}
      return originalOpen.apply(this, arguments);
    };
    XHR.prototype.send = function () {
      var xhr = this;
      try {
        if (GRAPHQL_PATH.test(xhr.__xbBulkUrl || "")) {
          xhr.addEventListener("loadend", function () {
            try {
              var responseType = xhr.responseType;
              if (responseType === "" || responseType === "text") {
                emit(xhr.responseURL || xhr.__xbBulkUrl, xhr.status, xhr.responseText);
              }
            } catch (ignored) {}
          });
        }
      } catch (ignored) {}
      return originalSend.apply(this, arguments);
    };
  }
})();
