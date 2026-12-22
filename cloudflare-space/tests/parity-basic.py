#!/usr/bin/env python3
"""Bandingkan perilaku worker Space milik penulis vs worker kita sendiri.
Request identik ke kedua base; respons dinormalisasi (room/id/timestamp)
lalu di-diff. Tidak pernah mencetak client key atau token room."""
import json
import os
import random
import re
import string
import urllib.error
import urllib.request

ORIGINAL = os.environ.get('MUSE_SPACE_ORIGINAL', 'https://muse-space.mlbbsoppeng.workers.dev')
OURS = os.environ.get('MUSE_SPACE_URL', 'https://muse-space.ticklab-91.workers.dev')
KEY = os.environ.get('MUSE_CLIENT_KEY', '')
if not KEY:
    props = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', 'space.properties')
    for line in open(props):
        if line.startswith('space.clientKey='):
            KEY = line.split('=', 1)[1].strip()

rand = lambda n: ''.join(random.choices(string.ascii_lowercase + string.digits, k=n))
ROOM_A = 'ms-cmp-' + rand(8)
ROOM_B = 'ms-cmp-' + rand(8)
TOKEN = rand(20)
TOKEN_B = rand(20)


def sub(value):
    if isinstance(value, str):
        return value.replace('<ROOM>', ROOM_A).replace('<ROOMB>', ROOM_B)
    if isinstance(value, dict):
        return {k: sub(v) for k, v in value.items()}
    if isinstance(value, list):
        return [sub(v) for v in value]
    return value


def call(base, method, path, body=None, key=KEY, token=TOKEN):
    url = base + sub(path)
    req = urllib.request.Request(url, method=method)
    req.add_header('User-Agent', 'MuseMulti-Probe/1.0')
    if key is not None:
        req.add_header('X-Muse-Client', key)
    if token is not None:
        req.add_header('Authorization', 'Bearer ' + token)
    data = None
    if body is not None:
        data = json.dumps(sub(body)).encode()
        req.add_header('Content-Type', 'application/json')
    try:
        with urllib.request.urlopen(req, data, timeout=25) as r:
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()
    except Exception as e:
        return None, {}, str(e).encode()


def summarize(status, headers, raw, full_html=False):
    ctype = (headers.get('Content-Type') or headers.get('content-type') or '').split(';')[0]
    text = raw.decode('utf-8', 'replace')
    if ctype == 'text/html' and not full_html:
        return status, ctype, f'<html {len(text)} bytes>'
    text = re.sub(r'ms-cmp-[a-z0-9]+', '<ROOM>', text)
    text = re.sub(r'"(createdAt|timestamp)"\s*:\s*"?[0-9T:\-.Z]+"?', r'"\1":0', text)
    try:
        data = json.loads(text)
    except Exception:
        return status, ctype, text[:200]
    if isinstance(data, dict):
        if 'room' in data:
            data['room'] = '<ROOM>'
        for k in ('message', 'deletedId'):
            m = data.get(k)
            if isinstance(m, dict) and 'id' in m:
                m['id'] = '<ID>'
        for m in data.get('messages') or []:
            if isinstance(m, dict) and 'id' in m:
                m['id'] = '<ID>'
    return status, ctype, json.dumps(data, sort_keys=True)


SCENARIOS = [
    ('GET /', 'GET', '/', None, {}, {}),
    ('health room baru', 'GET', '/api/health?room=<ROOM>', None, {}, {}),
    ('health tanpa room', 'GET', '/api/health', None, {}, {}),
    ('health room aneh (spasi & kapital)', 'GET', '/api/health?room=AB%20cd', None, {}, {}),
    ('health key salah', 'GET', '/api/health?room=<ROOM>', None, {'key': 'salah'}, {}),
    ('health token salah', 'GET', '/api/health?room=<ROOM>', None, {}, {'token': 'token-salah'}),
    ('health tanpa token', 'GET', '/api/health?room=<ROOM>', None, {}, {'token': None}),
    ('messages kosong', 'GET', '/api/messages?room=<ROOMB>&after=0', None, {}, {'token': TOKEN_B}),
    ('post pesan', 'POST', '/api/messages', {'room': '<ROOM>', 'sender': 'probe', 'role': 'user', 'text': 'halo dunia', 'mentions': ['@m']}, {}, {}),
    ('post tanpa text', 'POST', '/api/messages', {'room': '<ROOM>', 'sender': 'probe', 'role': 'user', 'mentions': []}, {}, {}),
    ('post text spasi', 'POST', '/api/messages', {'room': '<ROOM>', 'sender': 'probe', 'role': 'user', 'text': '   ', 'mentions': []}, {}, {}),
    ('post tanpa auth', 'POST', '/api/messages', {'room': '<ROOM>', 'sender': 'probe', 'role': 'user', 'text': 'x', 'mentions': []}, {'token': None}, {}),
    ('post tanpa room', 'POST', '/api/messages', {'sender': 'probe', 'role': 'user', 'text': 'x', 'mentions': []}, {}, {}),
    ('messages after=0', 'GET', '/api/messages?room=<ROOM>&after=0', None, {}, {}),
    ('messages limit=1', 'GET', '/api/messages?room=<ROOM>&limit=1', None, {}, {}),
    ('messages limit=1000', 'GET', '/api/messages?room=<ROOM>&limit=1000', None, {}, {}),
    ('messages after=999', 'GET', '/api/messages?room=<ROOM>&after=999', None, {}, {}),
    ('messages tanpa room param', 'GET', '/api/messages', None, {}, {}),
    ('delete id ada', 'DELETE', '/api/messages?room=<ROOM>&id=1', None, {}, {}),
    ('delete id tidak ada', 'DELETE', '/api/messages?room=<ROOM>&id=999', None, {}, {}),
    ('delete clear', 'DELETE', '/api/messages?room=<ROOM>', None, {}, {}),
    ('transcribe audio kosong', 'POST', '/api/transcribe', {'audio': '', 'language': 'id'}, {}, {}),
    ('path tak dikenal', 'GET', '/api/tidak-ada', None, {}, {}),
    ('post ke health', 'POST', '/api/health', {}, {}, {}),
    ('delete ke health', 'DELETE', '/api/health', None, {}, {}),
    ('preflight OPTIONS', 'OPTIONS', '/api/messages', None, {'token': None, 'key': None}, {}),
]

diffs = 0
for name, method, path, body, kw, _ in SCENARIOS:
    o = summarize(*call(ORIGINAL, method, path, body, **kw))
    u = summarize(*call(OURS, method, path, body, **kw))
    same = o == u
    if not same:
        diffs += 1
    print(('SAMA ' if same else 'BEDA ') + name)
    if not same:
        print('   asli:', o)
        print('   kita:', u)

print(f'\n{diffs} perbedaan dari {len(SCENARIOS)} skenario')
