#!/usr/bin/env python3
"""Parity test worker Space kita vs worker asli pada kasus tepi.
Membandingkan status, Content-Type penuh, header CORS, dan body ternormalisasi.
Tidak pernah mencetak client key atau token room."""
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
ROOM_C = 'ms-cmp-' + rand(8)
TOKEN = rand(20)
TOKEN_B = rand(20)


def sub(value):
    if isinstance(value, str):
        return value.replace('<ROOM>', ROOM_A).replace('<ROOMB>', ROOM_B).replace('<ROOMC>', ROOM_C)
    if isinstance(value, dict):
        return {k: sub(v) for k, v in value.items()}
    if isinstance(value, list):
        return [sub(v) for v in value]
    return value


def call(base, method, path, body=None, key=KEY, token=TOKEN, raw=None, ctype='application/json'):
    url = base + sub(path)
    req = urllib.request.Request(url, method=method)
    req.add_header('User-Agent', 'MuseMulti-Probe/1.0')
    if key is not None:
        req.add_header('X-Muse-Client', key)
    if token is not None:
        req.add_header('Authorization', 'Bearer ' + token)
    data = None
    if raw is not None:
        data = raw.encode()
        req.add_header('Content-Type', ctype)
    elif body is not None:
        data = json.dumps(sub(body)).encode()
        req.add_header('Content-Type', ctype)
    try:
        with urllib.request.urlopen(req, data, timeout=25) as r:
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()
    except Exception as e:
        return None, {}, str(e).encode()


CORS_KEYS = ('access-control-allow-origin', 'access-control-allow-methods', 'access-control-allow-headers')


def summarize(status, headers, raw, html=False):
    lower = {k.lower(): v for k, v in headers.items()}
    ctype = lower.get('content-type', '')
    cors = tuple(sorted((k, lower.get(k, '')) for k in CORS_KEYS))
    text = raw.decode('utf-8', 'replace')
    if html and 'text/html' in ctype:
        body = f'<html {len(text)} bytes>'
    else:
        text = re.sub(r'ms-cmp-[a-z0-9]+', '<ROOM>', text)
        text = re.sub(r'"(createdAt|timestamp)"\s*:\s*"?[0-9T:\-.Z]+"?', r'"\1":0', text)
        try:
            data = json.loads(text)
        except Exception:
            body = text[:160]
        else:
            if isinstance(data, dict):
                if 'room' in data:
                    data['room'] = '<ROOM>'
                m = data.get('message')
                if isinstance(m, dict) and 'id' in m:
                    m['id'] = '<ID>'
                for m in data.get('messages') or []:
                    if isinstance(m, dict) and 'id' in m:
                        m['id'] = '<ID>'
                    if isinstance(m, dict) and 'text' in m:
                        m['text'] = f'<TEXT {len(m["text"])}>'
            body = json.dumps(data, sort_keys=True)
    return status, ctype, cors, body


LONG = 'x' * 25000
MANY_MENTIONS = [f'@m{i}' for i in range(30)]
SCENARIOS = [
    # (nama, method, path, body, kwargs, html?)
    ('root GET', 'GET', '/', None, {}, True),
    ('root HEAD', 'HEAD', '/', None, {}, True),
    ('root POST', 'POST', '/', None, {}, False),
    ('OPTIONS root', 'OPTIONS', '/', None, {'token': None, 'key': None}, False),
    ('OPTIONS health', 'OPTIONS', '/api/health', None, {'token': None, 'key': None}, False),
    ('HEAD health', 'HEAD', '/api/health', None, {}, False),
    ('post JSON rusak', 'POST', '/api/messages', None, {'raw': '{rusak'}, False),
    ('post body kosong', 'POST', '/api/messages', None, {'raw': ''}, False),
    ('post bukan object', 'POST', '/api/messages', None, {'raw': '[1,2,3]'}, False),
    ('post mentions string', 'POST', '/api/messages', {'room': '<ROOMB>', 'sender': 'p', 'role': 'user', 'text': 'm1', 'mentions': '@x'}, {'token': TOKEN_B}, False),
    ('post mentions 30 item', 'POST', '/api/messages', {'room': '<ROOMB>', 'sender': 'p', 'role': 'user', 'text': 'm2', 'mentions': MANY_MENTIONS}, {'token': TOKEN_B}, False),
    ('post role aneh', 'POST', '/api/messages', {'room': '<ROOMB>', 'sender': 'p', 'role': 'admin', 'text': 'm3'}, {'token': TOKEN_B}, False),
    ('post sender kosong', 'POST', '/api/messages', {'room': '<ROOMB>', 'role': 'user', 'text': 'm4'}, {'token': TOKEN_B}, False),
    ('post unicode', 'POST', '/api/messages', {'room': '<ROOMB>', 'sender': 'p', 'role': 'agent', 'text': 'halo — ünïcode 日本語\nbaris dua', 'mentions': []}, {'token': TOKEN_B}, False),
    ('post text 25000', 'POST', '/api/messages', {'room': '<ROOMB>', 'sender': 'p', 'role': 'user', 'text': LONG}, {'token': TOKEN_B}, False),
    ('get after=-5', 'GET', '/api/messages?room=<ROOMB>&after=-5', None, {'token': TOKEN_B}, False),
    ('get after=abc', 'GET', '/api/messages?room=<ROOMB>&after=abc', None, {'token': TOKEN_B}, False),
    ('get limit=0', 'GET', '/api/messages?room=<ROOMB>&limit=0', None, {'token': TOKEN_B}, False),
    ('get limit=-1', 'GET', '/api/messages?room=<ROOMB>&limit=-1', None, {'token': TOKEN_B}, False),
    ('get limit=abc', 'GET', '/api/messages?room=<ROOMB>&limit=abc', None, {'token': TOKEN_B}, False),
    ('delete id=abc', 'DELETE', '/api/messages?room=<ROOMB>&id=abc', None, {'token': TOKEN_B}, False),
    ('delete tanpa room', 'DELETE', '/api/messages?id=1', None, {}, False),
    ('health room unicode', 'GET', '/api/health?room=%C3%BCn%C3%AF', None, {}, False),
    ('health room 300 char', 'GET', '/api/health?room=' + 'a' * 300, None, {}, False),
    ('transcribe base64 rusak', 'POST', '/api/transcribe', {'audio': '!!bukan-base64!!', 'language': 'id'}, {}, False),
    ('transcribe tanpa body', 'POST', '/api/transcribe', None, {'raw': '{rusak'}, False),
    ('delete clear ROOMB', 'DELETE', '/api/messages?room=<ROOMB>', None, {'token': TOKEN_B}, False),
    ('delete clear ROOMC', 'DELETE', '/api/messages?room=<ROOMC>', None, {}, False),
]

diffs = 0
for name, method, path, body, kw, html in SCENARIOS:
    o = summarize(*call(ORIGINAL, method, path, body, **kw), html=html)
    u = summarize(*call(OURS, method, path, body, **kw), html=html)
    same = o == u
    if not same:
        diffs += 1
    print(('SAMA ' if same else 'BEDA ') + name)
    if not same:
        print('   asli:', o)
        print('   kita:', u)

print(f'\n{diffs} perbedaan dari {len(SCENARIOS)} skenario')
