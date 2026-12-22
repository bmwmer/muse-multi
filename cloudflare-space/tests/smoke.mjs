import { webcrypto } from 'node:crypto';
globalThis.crypto = webcrypto;
import worker from '../src/index.js';

const store = new Map();
const kv = {
  async get(k) { return store.get(k) ?? null; },
  async put(k, v) { store.set(k, v); },
};
const env = { SPACE_KV: kv, CLIENT_KEY: 'testkey' };

async function call(method, path, opts = {}) {
  const { token = 'tok123', client = 'testkey', body } = opts;
  const headers = { 'Content-Type': 'application/json' };
  if (client !== null) headers['X-Muse-Client'] = client;
  if (token !== null) headers['Authorization'] = `Bearer ${token}`;
  const res = await worker.fetch(new Request('https://worker.test' + path, {
    method, headers, body: body ? JSON.stringify(body) : undefined,
  }), env);
  return { status: res.status, json: await res.json().catch(() => null) };
}

let pass = 0, fail = 0;
function check(name, cond, extra = '') {
  if (cond) { pass++; console.log('PASS', name); }
  else { fail++; console.log('FAIL', name, extra); }
}

let r = await call('GET', '/api/health?room=Privasi-Saya');
check('health provision room baru', r.status === 200 && r.json.ok === true, JSON.stringify(r));

let id1 = 0;
let id2 = 0;
r = await call('POST', '/api/messages', { body: { room: 'privasi-saya', sender: 'Anda', role: 'user', text: 'halo', mentions: [] } });
id1 = r.json?.message?.id ?? 0;
check('post pesan pertama (id unik)', r.status === 201 && Number.isInteger(id1) && id1 > 0, JSON.stringify(r));

r = await call('POST', '/api/messages', { body: { room: 'privasi-saya', sender: 'Muse 1', role: 'agent', text: 'hai', mentions: ['anda'] } });
id2 = r.json?.message?.id ?? 0;
check('post balasan agent (id lebih baru)', r.status === 201 && id2 > id1 && r.json.message.role === 'agent', JSON.stringify(r));

r = await call('GET', '/api/messages?room=privasi-saya&after=0&limit=100');
check('fetch semua = 2 pesan', r.status === 200 && r.json.messages.length === 2, JSON.stringify(r));

r = await call('GET', `/api/messages?room=privasi-saya&after=${id1}&limit=100`);
check('fetch after=id1 = 1 pesan (id2)', r.status === 200 && r.json.messages.length === 1 && r.json.messages[0].id === id2, JSON.stringify(r));

r = await call('GET', '/api/health?room=privasi-saya', { token: 'salah' });
check('token salah ditolak 401', r.status === 401, JSON.stringify(r));

r = await call('GET', '/api/health?room=privasi-saya', { token: null });
check('tanpa token ditolak 401 (tidak mengklaim room)', r.status === 401, JSON.stringify(r));

r = await call('GET', '/api/health?room=privasi-saya', { client: 'bukan-key' });
check('client key salah ditolak 403', r.status === 403, JSON.stringify(r));

r = await call('DELETE', `/api/messages?room=privasi-saya&id=${id1}`);
check('delete satu pesan', r.status === 200 && r.json.ok === true, JSON.stringify(r));

r = await call('GET', '/api/messages?room=privasi-saya&after=0');
check('sisa 1 pesan setelah delete', r.json.messages.length === 1 && r.json.messages[0].id === id2, JSON.stringify(r));

r = await call('DELETE', '/api/messages?room=privasi-saya');
check('clear room', r.status === 200, JSON.stringify(r));

r = await call('POST', '/api/messages', { body: { room: 'privasi-saya', sender: 'Anda', role: 'user', text: 'lagi', mentions: [] } });
check('id setelah clear tetap lebih baru', r.status === 201 && r.json.message.id > id2, JSON.stringify(r));

r = await call('POST', '/api/transcribe', { body: { audio: 'A'.repeat(120), language: 'id' } });
check('transcribe tanpa AI -> 501 jelas', r.status === 501 && /belum dikonfigurasi/.test(r.json.error || ''), JSON.stringify(r));

r = await call('GET', '/api/tidakada');
check('path tak dikenal -> 404', r.status === 404, JSON.stringify(r));

console.log(`RESULT pass=${pass} fail=${fail}`);
process.exit(fail ? 1 : 0);
