// Service worker do Hugo Hub.
// Só cuida da página do hub e dos ícones — nunca intercepta admin, API
// nem qualquer outra página do site.
var CACHE = 'hugo-hub-v1';
var ASSETS = [
  '/hub.html',
  '/hub-manifest.webmanifest',
  '/app-icon-192.png',
  '/app-icon-512.png',
  '/apple-touch-icon.png',
  '/favicon-32.png',
  '/favicon.svg'
];

self.addEventListener('install', function (event) {
  event.waitUntil(
    caches.open(CACHE).then(function (cache) { return cache.addAll(ASSETS); })
      .then(function () { return self.skipWaiting(); })
  );
});

self.addEventListener('activate', function (event) {
  event.waitUntil(
    caches.keys().then(function (keys) {
      return Promise.all(keys.map(function (key) {
        return (key === CACHE || key.indexOf('hugo-hub-') !== 0) ? null : caches.delete(key);
      }));
    }).then(function () { return self.clients.claim(); })
  );
});

self.addEventListener('fetch', function (event) {
  var url = new URL(event.request.url);
  // Fora da lista do hub (admin, API, site, APK...): não mexe, rede normal.
  if (event.request.method !== 'GET' || url.origin !== self.location.origin ||
      ASSETS.indexOf(url.pathname) === -1) {
    return;
  }
  // Página do hub: rede primeiro (sempre atual), cache só se estiver offline.
  // Ícones/manifest: cache primeiro.
  if (url.pathname === '/hub.html') {
    event.respondWith(
      fetch(event.request).then(function (res) {
        var copy = res.clone();
        caches.open(CACHE).then(function (cache) { cache.put(event.request, copy); });
        return res;
      }).catch(function () { return caches.match(event.request); })
    );
  } else {
    event.respondWith(
      caches.match(event.request).then(function (hit) { return hit || fetch(event.request); })
    );
  }
});
