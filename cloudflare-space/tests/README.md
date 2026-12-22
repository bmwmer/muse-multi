# Verifikasi Worker

Tiga alat uji, semua tanpa menyimpan rahasia di output:

| File | Menjalankan | Butuh jaringan |
|---|---|---|
| `smoke.mjs` | Unit smoke lokal terhadap `src/index.js` dengan KV tiruan (Map) | Tidak |
| `parity-basic.py` | Bandingkan kontrak dasar worker kita vs worker referensi | Ya |
| `parity-edge.py` | Bandingkan kasus tepi (input rusak, limit aneh, CORS, transcribe) | Ya |

## Pemakaian

```bash
node tests/smoke.mjs
python3 tests/parity-basic.py
python3 tests/parity-edge.py
```

Konfigurasi lewat environment variable:

- `MUSE_SPACE_URL` — worker yang diuji (default `https://muse-space.ticklab-91.workers.dev`)
- `MUSE_SPACE_ORIGINAL` — worker referensi (default worker penulis)
- `MUSE_CLIENT_KEY` — client key; bila kosong dibaca dari `../space.properties`

Script parity membuat room probe acak di kedua worker, menulis pesan uji, lalu membersihkannya di akhir. Keduanya berhenti di kode keluar 0 dan mencetak `0 perbedaan dari N skenario` bila paritas tercapai.
