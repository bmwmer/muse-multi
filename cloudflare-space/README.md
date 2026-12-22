# Muse Space Worker

Backend ruang grup untuk Muse Multi. Terdaftar sebagai folder deploy yang dirujuk kartu setup di aplikasi (langkah 1: "Deploy folder cloudflare-space/").

## Deploy

```bash
cd cloudflare-space
npm install
npx wrangler login

# 1) Buat KV namespace, lalu salin id yang tercetak ke wrangler.toml (binding SPACE_KV)
npx wrangler kv namespace create SPACE_KV

# 2) Set client key (samakan persis dengan spaceClientKey di space.properties APK).
#    Header X-Muse-Client dari APK akan divalidasi terhadap nilai ini.
npx wrangler secret put CLIENT_KEY

# 3) Deploy
npx wrangler deploy
```

Worker akan beralamat `https://muse-space.<subdomain-kamu>.workers.dev`. Isi URL itu di aplikasi lewat **Pengaturan Space** (atau `spaceUrl` pada `space.properties` saat build).

## Konfigurasi APK

Dua cara (sama seperti yang dijelaskan di kartu setup aplikasi):

- **Lewat aplikasi:** tab Grup → gear Pengaturan Space → URL Cloudflare Worker + nama room + token absolut perangkat → Simpan & Uji.
- **Saat build:** buat `space.properties` di root proyek dengan `spaceUrl` dan `spaceClientKey`, build ulang. Keduanya terenkripsi sebagai BuildConfig di APK — nilai default yang ikut terbawa APK hanya berlaku untuk build dari komputer pembuatnya; salinan APK ke perangkat lain tetap perlu URL worker yang sama dan client key yang cocok dengan secret worker.

Room privat digenerate otomatis oleh aplikasi (`ms-...` + token). Worker menerima room baru pada sentuhan pertama (provision-on-first-touch): Bearer pertama yang menyentuh room mengklaimnya, hash-nya disimpan di KV, dan request berikutnya wajib token yang sama. Karena itu token room harus acak dan rahasia — siapa pun yang lebih dulu memakai nama room dengan token sembarang akan mengklaim room itu.

## Endpoint

| Method | Path | Keterangan |
|---|---|---|
| GET | `/api/health?room=` | Cek koneksi + validasi token room |
| GET | `/api/messages?room=&after=&limit=` | Baca pesan dengan id > `after` (maks. 200 terakhir) |
| POST | `/api/messages` | Kirim pesan `{room, sender, role, text, mentions}` → `{message}` |
| DELETE | `/api/messages?room=&id=` | Hapus satu pesan; tanpa `id` membersihkan seluruh room |
| POST | `/api/transcribe` | `{audio:<base64>, language}` → `{ok, text}` via Workers AI Whisper |

Transkripsi memakai binding Workers AI (`@cf/openai/whisper`) yang sudah dideklarasikan di `wrangler.toml`. Tanpa binding itu endpoint membalas 501 dengan pesan yang jelas, endpoint lain tetap berfungsi.

## Verifikasi

Suite uji ada di `tests/` (lihat `tests/README.md`): `node tests/smoke.mjs` untuk smoke lokal tanpa jaringan, `python3 tests/parity-basic.py` dan `python3 tests/parity-edge.py` untuk membandingkan worker yang di-deploy dengan worker referensi (54 skenario, konfigurasi lewat `MUSE_SPACE_URL` / `MUSE_SPACE_ORIGINAL` / `MUSE_CLIENT_KEY`).

## Batasan
- Maks. 500 pesan terakhir disimpan per room (KV). Urutan id tetap monoton walau room dibersihkan.
- Token room disimpan sebagai hash SHA-256, bukan plaintext.
- Akses baca/tulis pesan per room tidak memakai lock terdistribusi; cocok untuk room privat skala kecil (satu orang, banyak agen sendiri). Untuk skala besar pertimbangkan Durable Object per room.
- Header `X-Muse-Client` hanya digerbang bila secret `CLIENT_KEY` diset. Worker publik tanpa client key menerima semua klien yang tahu nama room + token — set secret-nya.
