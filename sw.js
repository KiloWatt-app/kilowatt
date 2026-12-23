// Service worker : appli disponible hors ligne + mises à jour automatiques.
// Pour publier une mise à jour : modifier les fichiers ET incrémenter VERSION.
// Les saisies (localStorage) ne sont jamais touchées par une mise à jour.
const VERSION = "v2.0.0";
const CACHE = "kilowatt-" + VERSION;
const FILES = ["./", "./index.html", "./aliments.js", "./menus.js", "./photos.js", "./pas.js", "./synchro.js", "./telephone.js", "./vendor/zxing.min.js", "./data/ciqual.json", "./manifest.webmanifest",
  "./icons/icon-192.png", "./icons/icon-512.png", "./icons/icon-maskable-512.png", "./icons/apple-touch-icon.png"];

self.addEventListener("install", (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll(FILES)));
});

self.addEventListener("activate", (e) => {
  e.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k.startsWith("kilowatt-") && k !== CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

// la page demande d'activer la nouvelle version quand l'utilisateur clique "Mettre à jour"
self.addEventListener("message", (e) => { if (e.data === "skipWaiting") self.skipWaiting(); });

// réseau d'abord (version fraîche si connecté), cache en secours (hors ligne)
self.addEventListener("fetch", (e) => {
  if (e.request.method !== "GET" || new URL(e.request.url).origin !== location.origin) return;
  e.respondWith(
    fetch(e.request)
      .then((r) => { const copy = r.clone(); caches.open(CACHE).then((c) => c.put(e.request, copy)); return r; })
      .catch(() => caches.match(e.request, { ignoreSearch: true }).then((r) => r || caches.match("./index.html")))
  );
});
