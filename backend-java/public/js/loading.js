/* Fast, shared loading feedback for API-backed pages. */
(function () {
  "use strict";

  const originalFetch = window.fetch.bind(window);
  let pending = 0;
  let overlay;
  let shownAt = 0;
  let closeTimer = 0;
  let safetyTimer = 0;

  const style = document.createElement("style");
  style.textContent = `
    #appLoadingOverlay { position:fixed; inset:0; z-index:100000; display:grid; place-items:center; background:#f5f7f5; opacity:1; transition:opacity .18s ease; }
    #appLoadingOverlay.is-closing { opacity:0; pointer-events:none; }
    #appLoadingOverlay .loading-card { display:flex; align-items:center; gap:14px; padding:18px 22px; border:1px solid #e2e9e3; border-radius:16px; background:#fff; box-shadow:0 12px 40px rgba(22,61,43,.09); font:500 14px system-ui,-apple-system,"Segoe UI",sans-serif; color:#20392b; }
    #appLoadingOverlay .loading-spinner { width:22px; height:22px; flex:none; border:3px solid #dce9df; border-top-color:#16814b; border-radius:50%; animation:app-loading-spin .8s linear infinite; }
    #appLoadingOverlay .loading-caption { display:block; margin-top:3px; color:#718076; font-size:12px; font-weight:400; }
    @keyframes app-loading-spin { to { transform:rotate(360deg); } }
    @media (prefers-reduced-motion: reduce) { #appLoadingOverlay, #appLoadingOverlay .loading-spinner { animation:none; transition:none; } }
  `;
  document.head.appendChild(style);

  function show() {
    if (!document.body) return;
    clearTimeout(closeTimer);
    if (!overlay || !overlay.isConnected) {
      overlay = document.createElement("div");
      overlay.id = "appLoadingOverlay";
      overlay.setAttribute("role", "status");
      overlay.setAttribute("aria-live", "polite");
      overlay.innerHTML = '<div class="loading-card"><span class="loading-spinner" aria-hidden="true"></span><span>Loading your workspace<span class="loading-caption">Connecting to live farm data...</span></span></div>';
      document.body.appendChild(overlay);
    }
    overlay.classList.remove("is-closing");
    if (!shownAt) shownAt = Date.now();
    clearTimeout(safetyTimer);
    safetyTimer = setTimeout(() => close(true), 60000);
  }

  function close(force = false) {
    if (pending > 0 && !force) return;
    if (!overlay) return;
    const wait = force ? 0 : Math.max(0, 320 - (Date.now() - shownAt));
    closeTimer = setTimeout(() => {
      if (pending > 0 && !force) return;
      overlay.classList.add("is-closing");
      setTimeout(() => {
        if (pending === 0 && overlay && overlay.classList.contains("is-closing")) {
          overlay.remove();
          overlay = null;
          shownAt = 0;
        }
      }, 200);
    }, wait);
  }

  window.fetch = function (input, init) {
    let isApi = false;
    try {
      const url = new URL(typeof input === "string" ? input : input.url, window.location.href);
      isApi = url.pathname.startsWith("/api/");
    } catch (_) {}
    if (!isApi) return originalFetch(input, init);
    pending++;
    show();
    return originalFetch(input, init).finally(() => {
      pending = Math.max(0, pending - 1);
      if (pending === 0) {
        clearTimeout(safetyTimer);
        close();
      }
    });
  };

  // Show feedback as soon as deferred scripts execute, including while third-party
  // chart libraries are still being downloaded ahead of DOMContentLoaded.
  show();
  document.addEventListener("DOMContentLoaded", () => {
    if (pending === 0) {
      clearTimeout(safetyTimer);
      close();
    }
  }, { once: true });
})();
