// Muse Space worker — backend kompatibel dengan Muse Multi (CloudflareSpaceClient.kt).
//
// Kontrak:
//   GET    /api/health?room=<room>                  -> { ok:true, service, room }
//   GET    /api/messages?room=&after=&limit=        -> { ok:true, messages:[...] }
//   POST   /api/messages  { room, sender, role, text, mentions } -> { ok:true, message }
//   DELETE /api/messages?room=&id=<id>              -> hapus satu pesan
//   DELETE /api/messages?room=                      -> bersihkan semua pesan room
//   POST   /api/transcribe { audio:<base64>, language } -> { ok:true, text }   (Workers AI Whisper)
//
// Auth:
//   - Header X-Muse-Client harus sama dengan secret CLIENT_KEY bila secret itu diset.
//   - Room privat: Bearer token pertama yang menyentuh room mengklaimnya (hash disimpan di KV);
//     request berikutnya wajib Bearer yang sama. Token jangan disimpan sebagai plaintext.
const MAX_MESSAGES = 500;
const MAX_TEXT_CHARS = 8000;
const MIN_AUDIO_CHARS = 100;

function jsonResponse(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Allow-Methods': 'GET, POST, DELETE, OPTIONS',
      'Access-Control-Allow-Headers': 'Content-Type, Authorization, X-Muse-Client',
    },
  });
}

function errorResponse(message, status = 400, room = null) {
  const payload = room === null ? { ok: false, error: message } : { ok: false, room, error: message };
  return jsonResponse(payload, status);
}

function normalizeRoom(raw) {
  const room = String(raw || '')
    .toLowerCase()
    .replace(/[^a-z0-9_-]+/g, '-')
    .replace(/^-+|-+$/g, '');
  return room || 'main';
}

async function sha256Hex(value) {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('');
}

function bearerToken(request) {
  const auth = request.headers.get('Authorization') || '';
  return auth.startsWith('Bearer ') ? auth.slice(7).trim() : '';
}

function checkClientKey(request, env) {
  const expected = env.CLIENT_KEY || '';
  if (!expected) return null; // gate client-key hanya aktif bila secret diset
  const presented = request.headers.get('X-Muse-Client') || '';
  if (presented !== expected) return errorResponse('Forbidden', 403);
  return null;
}

async function authorizeRoom(request, env, room, { echoRoom = true } = {}) {
  const clientError = checkClientKey(request, env);
  if (clientError) return clientError;
  const kv = env.SPACE_KV;
  const tokenKey = `room:${room}:token`;
  const storedHash = await kv.get(tokenKey);
  const presented = bearerToken(request);
  if (!presented) {
    // Jangan pernah mengklaim room dengan hash token kosong: sentuhan
    // pertama tanpa Bearer akan mengunci room untuk semua token asli.
    return errorResponse('Token room diperlukan', 401, echoRoom ? room : null);
  }
  const presentedHash = await sha256Hex(presented);
  if (!storedHash) {
    // Provision-on-first-touch: room baru diklaim oleh Bearer pertama yang menyentuhnya.
    await kv.put(tokenKey, presentedHash);
    return null;
  }
  if (storedHash !== presentedHash) {
    // Worker asli tidak menyertakan room pada error health, tapi menyertakannya di messages.
    return errorResponse('Token room tidak cocok', 401, echoRoom ? room : null);
  }
  return null;
}

async function loadMessages(env, room) {
  const raw = await env.SPACE_KV.get(`room:${room}:messages`);
  if (!raw) return [];
  try {
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

async function saveMessages(env, room, messages) {
  await env.SPACE_KV.put(`room:${room}:messages`, JSON.stringify(messages.slice(-MAX_MESSAGES)));
}

// KV tidak punya operasi atomik: membaca seq lalu menulis bisa menghasilkan
// id dobel saat dua isolate worker berjalan bersamaan. Id dibuat unik tanpa
// read-modify-write. Catatan: daftar pesan masih satu nilai KV, jadi dua POST
// bersamaan masih bisa saling menimpa; jaminan penuh perlu Durable Object
// (serialisasi) atau satu key per pesan.
function nextMessageId() {
  return Date.now() * 1000 + Math.floor(Math.random() * 1000);
}

async function handleHealth(request, env, url) {
  // Worker asli hanya memeriksa token bila parameter room dikirim; health
  // tanpa room selalu 200 tanpa menyentuh KV.
  const rawRoom = url.searchParams.get('room');
  if (rawRoom) {
    const authError = await authorizeRoom(request, env, normalizeRoom(rawRoom), { echoRoom: false });
    if (authError) return authError;
  }
  return jsonResponse({ ok: true, service: 'muse-space', version: 2, multiUser: true, requiresToken: false });
}

async function handleFetchMessages(request, env, url) {
  const room = normalizeRoom(url.searchParams.get('room'));
  const authError = await authorizeRoom(request, env, room);
  if (authError) return authError;
  const after = parseInt(url.searchParams.get('after') || '0', 10) || 0;
  const limitRaw = parseInt(url.searchParams.get('limit') || '100', 10) || 100;
  const limit = Math.min(200, Math.max(1, limitRaw));
  const messages = (await loadMessages(env, room)).filter((m) => m.id > after).slice(0, limit);
  return jsonResponse({ ok: true, room, messages });
}

async function handlePostMessage(request, env) {
  let body;
  try {
    body = await request.json();
  } catch {
    return errorResponse('Invalid JSON body', 400);
  }
  const room = normalizeRoom(body.room);
  const authError = await authorizeRoom(request, env, room);
  if (authError) return authError;
  const text = String(body.text || '');
  if (!text.trim()) return errorResponse('Message text is required', 400, room);
  const mentions = Array.isArray(body.mentions)
    ? body.mentions.map((m) => String(m).trim()).filter(Boolean).slice(0, 20)
    : [];
  const message = {
    id: nextMessageId(),
    sender: String(body.sender || 'Anda').slice(0, 80),
    role: body.role === 'agent' ? 'agent' : 'user',
    text: text.slice(0, MAX_TEXT_CHARS),
    mentions,
    createdAt: Date.now(),
  };
  const messages = await loadMessages(env, room);
  messages.push(message);
  await saveMessages(env, room, messages);
  return jsonResponse({ ok: true, room, message }, 201);
}

async function handleDeleteMessages(request, env, url) {
  const room = normalizeRoom(url.searchParams.get('room'));
  const authError = await authorizeRoom(request, env, room);
  if (authError) return authError;
  const idParam = url.searchParams.get('id');
  const id = idParam ? parseInt(idParam, 10) : NaN;
  const messages = await loadMessages(env, room);
  if (!Number.isNaN(id)) {
    await saveMessages(env, room, messages.filter((m) => m.id !== id));
    return jsonResponse({ ok: true, room, deletedId: id });
  }
  // Bersihkan isi room; seq TIDAK direset agar id polling client tetap monoton.
  await saveMessages(env, room, []);
  return jsonResponse({ ok: true, room, cleared: true });
}

async function handleTranscribe(request, env) {
  const clientError = checkClientKey(request, env);
  if (clientError) return clientError;
  let body;
  try {
    body = await request.json();
  } catch {
    return errorResponse('Format audio tidak valid', 400);
  }
  const audioBase64 = String(body?.audio || '');
  if (audioBase64.length < MIN_AUDIO_CHARS) return errorResponse('Rekaman suara terlalu pendek', 400);
  if (!env.AI) {
    return errorResponse('Transkripsi belum dikonfigurasi: aktifkan binding Workers AI (AI) di worker ini.', 501);
  }
  try {
    const input = { audio: audioBase64, vad_filter: true };
    if (body?.language) input.language = String(body.language);
    const result = await env.AI.run('@cf/openai/whisper-large-v3-turbo', input);
    const text = String(result?.text || '').trim();
    return jsonResponse({ ok: true, text, model: 'whisper-large-v3-turbo' });
  } catch {
    return errorResponse('Gagal mengubah suara menjadi teks. Coba ulangi.', 502);
  }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname;
    const method = request.method.toUpperCase();

    if (method === 'OPTIONS') {
      return new Response(null, {
        status: 204,
        headers: {
          'Access-Control-Allow-Origin': '*',
          'Access-Control-Allow-Methods': 'GET, POST, DELETE, OPTIONS',
          'Access-Control-Allow-Headers': 'Content-Type, Authorization, X-Muse-Client',
        },
      });
    }

    if (path === '/') {
      if (method !== 'GET') return errorResponse('Endpoint tidak ditemukan', 404);
      return new Response(
        `<!doctype html>
<html lang="id">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Muse Space Relay</title>
<style>body{font-family:system-ui,sans-serif;max-width:640px;margin:40px auto;padding:0 18px;color:#141519;background:#f4f6fa}
.card{background:#fff;border:1px solid #e7ebf3;border-radius:16px;padding:20px}code{background:#eef1f7;padding:2px 6px;border-radius:6px}</style>
</head>
<body><div class="card">
<h2>Muse Space aktif</h2>
<p>Server ruang obrolan grup multi-pengguna untuk aplikasi <strong>Muse Multi</strong> dan agent <code>muse.ai</code>.</p>
<ul>
<li><code>GET /api/health</code></li>
<li><code>GET /api/messages?room=&lt;roomId&gt;&amp;after=0</code></li>
<li><code>POST /api/messages</code></li>
<li><code>DELETE /api/messages?room=&lt;roomId&gt;</code></li>
</ul>
</div></body></html>`,
        { status: 200, headers: { 'Content-Type': 'text/html; charset=utf-8' } },
      );
    }
    if (path === '/api/health') {
      if (method !== 'GET') return errorResponse('Endpoint tidak ditemukan', 404);
      return handleHealth(request, env, url);
    }
    if (path === '/api/messages') {
      if (method === 'GET') return handleFetchMessages(request, env, url);
      if (method === 'POST') return handlePostMessage(request, env);
      if (method === 'DELETE') return handleDeleteMessages(request, env, url);
      // Worker asli tetap mengotorisasi (dan mengklaim) room sebelum 404.
      const room = normalizeRoom(url.searchParams.get('room'));
      const authError = await authorizeRoom(request, env, room);
      if (authError) return authError;
      return errorResponse('Not found', 404, room);
    }
    if (path === '/api/transcribe') {
      if (method !== 'POST') return errorResponse('Endpoint tidak ditemukan', 404);
      return handleTranscribe(request, env);
    }
    return errorResponse('Endpoint tidak ditemukan', 404);
  },
};
