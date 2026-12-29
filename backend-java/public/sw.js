/**
 * Smart Precision Irrigation PWA Service Worker (v1.0.0)
 * Provides offline caching, network-resilience for remote farm fields,
 * and background revalidation.
 */

const CACHE_NAME = "agropulse-enterprise-v10";

// 1. Install without prefetching pages or assets
self.addEventListener("install", (event) => {
  event.waitUntil(self.skipWaiting());
});

// 2. Activate & Clean Old Caches
self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches.keys().then((keyList) => {
      return Promise.all(
        keyList.map((key) => {
          if (key !== CACHE_NAME) {
            console.log("[ServiceWorker] Removing old cache:", key);
            return caches.delete(key);
          }
        })
      );
    }).then(() => self.clients.claim())
  );
});

// 3. Fetch Interceptor: Stale-While-Revalidate & Network-First with Offline Fallback
self.addEventListener("fetch", (event) => {
  const req = event.request;
  const url = new URL(req.url);

  // Ignore non-GET requests for cache matching
  if (req.method !== "GET") {
    return;
  }

  // API responses must come from the backend so cached or invented values are never shown as live data.
  if (url.pathname.startsWith("/api/")) {
    event.respondWith(fetch(req));
    return;
  }

  // Return cached app pages and assets immediately when available, then refresh them in background.
  event.respondWith(
    (async () => {
      const cachedResponse = await caches.match(req);
      const networkResponse = fetch(req).then(async (response) => {
        if (response && response.status === 200) {
          const cache = await caches.open(CACHE_NAME);
          await cache.put(req, response.clone());
        }
        return response;
      });
      if (cachedResponse) {
        networkResponse.catch(() => {});
        return cachedResponse;
      }
      try {
        return await networkResponse;
      } catch (_) {
        if (req.mode === "navigate") {
          const notFound = await caches.match("/404.html");
          if (notFound) return notFound;
        }
        return new Response("Offline", { status: 503, statusText: "Service Unavailable" });
      }
    })()
  );
});
