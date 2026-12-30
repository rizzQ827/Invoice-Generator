// Dipanggil Invoice Maker (hanya akun yang sudah masuk). Koordinat tidak disimpan di sini.
import { cek } from './inti.js';
const H = { 'access-control-allow-origin': '*', 'access-control-allow-headers': 'authorization, x-client-info, apikey, content-type', 'access-control-allow-methods': 'POST, OPTIONS' };
const J = (x: unknown, s = 200) => new Response(JSON.stringify(x), { status: s, headers: { ...H, 'content-type': 'application/json' } });
const ingat = new Map<string, unknown>();
Deno.serve(async (req: Request) => {
  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: H });
  if (req.method !== 'POST') return J({ galat: 'metode' }, 405);
  try { // tanda tangan token sudah diperiksa Supabase (verify_jwt); di sini hanya dipastikan milik akun aplikasi
    const t = (req.headers.get('authorization') || '').split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    const p = JSON.parse(atob(t)); if (p.role !== 'authenticated' || !p.app_metadata?.app_user_id) throw 0;
  } catch { return J({ galat: 'masuk' }, 401); }
  let b; try { b = await req.json(); } catch { return J({ galat: 'isi' }, 400); }
  const isi = { link: b.link ? String(b.link).slice(0, 2000) : null, lat: b.lat, lng: b.lng }, k = JSON.stringify(isi);
  if (ingat.has(k)) return J(ingat.get(k));
  const r = await cek(isi) as Record<string, unknown>;
  if (r.alamat && r.adm && r.tinggi) { if (ingat.size > 200) ingat.clear(); ingat.set(k, r); }
  return J(r);
});
