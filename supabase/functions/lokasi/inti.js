// Cek lokasi: link/koordinat Maps → koordinat, alamat, ketinggian, jalan yang tercatat di peta.
// Tidak pernah menebak lebar jalan: "lebar" hanya diisi kalau peta memang mencatatnya.
const UA = 'invoice-maker-app/1.0';
const HOST = /^(maps\.app\.goo\.gl|goo\.gl|(www\.|maps\.|consent\.)?google\.(com|co\.id))$/;
const num = '(-?\\d{1,3}\\.\\d+)';
const sah = (a, b) => { a = Number(a); b = Number(b); return a >= -11.5 && a <= 6.5 && b >= 94.5 && b <= 141.5 ? { lat: +a.toFixed(6), lng: +b.toFixed(6) } : null; };

/** Koordinat dari alamat link. pas:false = hanya titik tengah layar peta, bukan titik yang dibagikan. */
export function dariUrl(u) {
  let s = String(u); try { s = decodeURIComponent(s.replace(/\+/g, ' ')); } catch { /* biarkan */ }
  const all = [...s.matchAll(new RegExp('!3d' + num + '!4d' + num, 'g'))].pop();
  if (all) { const k = sah(all[1], all[2]); if (k) return { ...k, pas: true }; }
  const q = s.match(new RegExp('(?:[?&](?:q|query|ll|destination|daddr|center|viewpoint)=(?:loc:)?|/(?:search|place)/(?:[^@]*?/)?)\\s*' + num + '\\s*,\\s*' + num));
  if (q) { const k = sah(q[1], q[2]); if (k) return { ...k, pas: true }; }
  const at = s.match(new RegExp('@' + num + ',' + num)); if (at) { const k = sah(at[1], at[2]); if (k) return { ...k, pas: false }; }
  return null;
}
export function dariHalaman(t) {
  const s = String(t).slice(0, 600000).replace(/\\u003d/g, '=').replace(/\\u0026|&amp;/g, '&');
  const m = s.match(/!3d(-?\d{1,3}\.\d+)!4d(-?\d{1,3}\.\d+)/); if (m) { const k = sah(m[1], m[2]); if (k) return { ...k, pas: true }; }
  const c = s.match(/[?&](?:center|markers)=(-?\d{1,3}\.\d+)(?:%2C|,)(-?\d{1,3}\.\d+)/i); if (c) { const k = sah(c[1], c[2]); if (k) return { ...k, pas: false }; }
  return null;
}
const ambil = (f, u, o = {}, ms = 7000) => f(u, { ...o, signal: AbortSignal.timeout(ms), headers: { 'user-agent': UA, 'accept-language': 'id', ...(o.headers || {}) } });

/** Buka link pendek. Hanya alamat Google yang boleh dibuka. */
export async function bukaLink(link, f = fetch) {
  let u = new URL(link);
  for (let i = 0; i < 7; i++) {
    if (u.protocol === 'http:') u.protocol = 'https:';
    if (u.protocol !== 'https:' || !HOST.test(u.hostname)) throw new Error('bukan-maps');
    if (u.hostname.startsWith('consent.') && u.searchParams.get('continue')) { u = new URL(u.searchParams.get('continue')); continue; }
    const k = dariUrl(u.href); if (k && k.pas) return k;
    const r = await ambil(f, u.href, { redirect: 'manual' }), ke = r.headers.get('location');
    if (r.status >= 300 && r.status < 400 && ke) { u = new URL(ke, u); continue; }
    return (r.ok && dariHalaman(await r.text())) || k || null;
  }
  return null;
}

// ── KETINGGIAN: Terrain Tiles (data terbuka di AWS), satu warna = satu ketinggian ──
export async function bacaPng(buf) {
  const d = new DataView(buf), b = new Uint8Array(buf); let p = 8, w = 0, h = 0, ch = 3; const idat = [];
  while (p < b.length) {
    const n = d.getUint32(p), t = String.fromCharCode(...b.subarray(p + 4, p + 8));
    if (t === 'IHDR') { w = d.getUint32(p + 8); h = d.getUint32(p + 12); if (b[p + 16] !== 8 || ![2, 6].includes(b[p + 17]) || b[p + 20]) throw new Error('png'); ch = b[p + 17] === 6 ? 4 : 3; }
    if (t === 'IDAT') idat.push(b.subarray(p + 8, p + 8 + n)); if (t === 'IEND') break; p += 12 + n;
  }
  const x = new Uint8Array(await new Response(new Blob(idat).stream().pipeThrough(new DecompressionStream('deflate'))).arrayBuffer()), L = w * ch, o = new Uint8Array(L * h);
  for (let y = 0; y < h; y++) {
    const ft = x[y * (L + 1)];
    for (let i = 0; i < L; i++) {
      const v = x[y * (L + 1) + 1 + i], a = i >= ch ? o[y * L + i - ch] : 0, u = y ? o[(y - 1) * L + i] : 0, c = y && i >= ch ? o[(y - 1) * L + i - ch] : 0;
      let q = 0; if (ft === 1) q = a; else if (ft === 2) q = u; else if (ft === 3) q = (a + u) >> 1; else if (ft === 4) { const e = a + u - c, A = Math.abs(e - a), B = Math.abs(e - u), C = Math.abs(e - c); q = A <= B && A <= C ? a : B <= C ? u : c; }
      o[y * L + i] = v + q;
    }
  }
  return (X, Y) => { const i = Y * L + X * ch; return o[i] * 256 + o[i + 1] + o[i + 2] / 256 - 32768; };
}
export async function tinggi(lat, lng, f = fetch) {
  const Z = 13, n = 2 ** Z, gx = (lng + 180) / 360 * n * 256, gy = (1 - Math.asinh(Math.tan(lat * Math.PI / 180)) / Math.PI) / 2 * n * 256;
  const r = 1000 / (156543.03 * Math.cos(lat * Math.PI / 180) / n), T = {}, jobs = [];
  for (let x = Math.floor((gx - r) / 256); x <= Math.floor((gx + r) / 256); x++) for (let y = Math.floor((gy - r) / 256); y <= Math.floor((gy + r) / 256); y++)
    jobs.push(ambil(f, `https://s3.amazonaws.com/elevation-tiles-prod/terrarium/${Z}/${x}/${y}.png`).then(async (q) => { if (!q.ok) throw new Error('ubin ' + q.status); T[x + '/' + y] = await bacaPng(await q.arrayBuffer()); }));
  await Promise.all(jobs);
  const g = (X, Y) => T[Math.floor(X / 256) + '/' + Math.floor(Y / 256)](Math.floor(X) % 256, Math.floor(Y) % 256), v = [];
  for (let i = -r; i <= r; i += 2) for (let j = -r; j <= r; j += 2) if (i * i + j * j <= r * r) v.push(g(gx + i, gy + j));
  v.sort((a, b) => a - b);
  // 5% terendah dan tertinggi dibuang supaya satu gedung atau jurang kecil tidak dianggap bukit
  return { mdpl: Math.round(g(gx, gy)), naik: Math.round(v[Math.floor(v.length * .95)] - v[Math.floor(v.length * .05)]) };
}

// ── ALAMAT + JALAN: OpenStreetMap ──
export async function alamat(lat, lng, f = fetch) {
  const r = await ambil(f, `https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=${lat}&lon=${lng}&zoom=18&addressdetails=1&accept-language=id`);
  if (!r.ok) throw new Error('alamat ' + r.status); const j = await r.json(); if (!j.address) throw new Error('alamat kosong'); return j.address;
}
export async function wilayah(lat, lng, f = fetch) {
  const q = `[out:json][timeout:8];is_in(${lat},${lng})->.a;area.a["boundary"="administrative"];out tags;way(around:60,${lat},${lng})["highway"];out tags;`;
  const r = await ambil(f, 'https://overpass-api.de/api/interpreter', { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' }, body: 'data=' + encodeURIComponent(q) }, 9000);
  if (!r.ok) throw new Error('wilayah ' + r.status); const e = (await r.json()).elements || [], adm = {};
  e.filter((x) => x.type === 'area').forEach((x) => { const t = x.tags || {}; if (t.admin_level && t.name) adm[t.admin_level] = t.name; });
  return { adm, jalan: e.filter((x) => x.type === 'way').slice(0, 8).map((x) => ({ nama: x.tags.name || '', kelas: x.tags.highway, lebar: parseFloat(String(x.tags.width || '').replace(',', '.')) || null })) };
}
export async function cek(b, f = fetch) {
  let k = b && b.lat != null ? sah(b.lat, b.lng) : null; if (k) k.pas = b.pas !== false;
  if (!k && b && b.link) k = dariUrl(b.link) || null;
  if ((!k || !k.pas) && b && b.link) { try { k = await bukaLink(b.link, f) || k; } catch (e) { if (!k) return { galat: e.message === 'bukan-maps' || e instanceof TypeError && /URL/.test(e.message) ? 'bukan-maps' : 'link' }; } }
  if (!k) return { galat: 'titik' };
  const [a, w, t] = await Promise.allSettled([alamat(k.lat, k.lng, f), wilayah(k.lat, k.lng, f), tinggi(k.lat, k.lng, f)]);
  [a, w, t].forEach((x) => x.status === 'rejected' && console.warn(String(x.reason)));
  return { ...k, alamat: a.value || null, adm: w.value ? w.value.adm : null, jalan: w.value ? w.value.jalan : null, tinggi: t.value || null };
}
