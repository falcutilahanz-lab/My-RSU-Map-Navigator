const CACHE_NAME = 'rsu-nav-v3';
const CLIPS = ['arrived','prep_arrive',
  ...['n','ne','e','se','s','sw','w','nw'].map(d => 'head_' + d),
  ...['turn_left','turn_right','bear_left','bear_right','sharp_left','sharp_right'].flatMap(c => [c, 'prep_' + c])];
const CORE_ASSETS = ['./', './index.html', './navigator.html', './campus-layout.json', './icon_Logo.png',
  ...CLIPS.map(c => `./voice/fil/${c}.mp3`)];

self.addEventListener('install', e => {
  e.waitUntil(
    caches.open(CACHE_NAME).then(c => c.addAll(CORE_ASSETS).catch(() => {})).then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', e => {
  e.waitUntil(
    caches.keys().then(keys => Promise.all(keys.filter(k => k !== CACHE_NAME).map(k => caches.delete(k)))).then(() => self.clients.claim())
  );
});

// Network-first: gets latest GitHub Pages updates immediately when online, falls back to cache offline
self.addEventListener('fetch', e => {
  if (e.request.method !== 'GET' || !e.request.url.startsWith(self.location.origin)) return;
  e.respondWith(
    fetch(e.request).then(res => {
      if (res && res.status === 200) {
        const copy = res.clone();
        caches.open(CACHE_NAME).then(c => c.put(e.request, copy));
      }
      return res;
    }).catch(() => caches.match(e.request, { ignoreSearch: true }))
  );
});
