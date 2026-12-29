/* Invoice Maker: supaya aplikasi terbuka cepat walau sinyal lambat.
   Halaman: selalu cek versi terbaru dulu; kalau lebih dari 1,5 detik, pakai salinan di HP.
   Data Supabase tidak pernah disimpan di sini. */
const C = 'im-v1';
const HOME = new URL('./', self.location).href;
const isHome = (u) => { const x = new URL(u); return x.origin + x.pathname === HOME || x.origin + x.pathname === HOME + 'index.html'; };
self.addEventListener('install', (e) => {
  self.skipWaiting();
  e.waitUntil(caches.open(C).then((c) => Promise.allSettled(['./', 'lib/supabase-2.119.2.js', 'lib/html2canvas-1.4.1.min.js'].map((u) => c.add(u)))));
});
self.addEventListener('activate', (e) => e.waitUntil(caches.keys().then((k) => Promise.all(k.filter((x) => x !== C).map((x) => caches.delete(x)))).then(() => self.clients.claim())));
async function home(e) {
  const c = await caches.open(C), old = await c.match(HOME);
  const tag = (r) => r && (r.headers.get('etag') || r.headers.get('last-modified'));
  let late = false;
  const net = fetch(HOME, { cache: 'no-cache' }).then(async (r) => {
    if (r.ok) {
      const beda = old && tag(old) !== tag(r);
      await c.put(HOME, r.clone());
      if (late && beda) (await self.clients.matchAll({ type: 'window' })).forEach((x) => x.postMessage('versi-baru'));
    }
    return r;
  });
  if (!old) return net;
  e.waitUntil(net.catch(() => {}));
  const slow = new Promise((ok) => setTimeout(() => ok(null), 1500));
  const r = await Promise.race([net.catch(() => null), slow]);
  if (r && r.ok) return r;
  late = true;
  return old;
}
async function simpan(req) {
  const c = await caches.open(C), hit = await c.match(req);
  if (hit) return hit;
  const r = await fetch(req);
  if (r.ok || r.type === 'opaque') c.put(req, r.clone()).catch(() => {});
  return r;
}
self.addEventListener('fetch', (e) => {
  const q = e.request; if (q.method !== 'GET') return;
  if (q.mode === 'navigate') { if (isHome(q.url)) e.respondWith(home(e)); return; }
  const u = new URL(q.url);
  if ((u.href.startsWith(HOME) && /\/lib\/|\.(png|svg|ico)$/.test(u.pathname)) || u.hostname === 'fonts.gstatic.com' || u.hostname === 'fonts.googleapis.com') e.respondWith(simpan(q));
});
