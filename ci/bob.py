"""A scripted second phone ("Notch") for the in-game test. Talks to the relay like the mod does."""
import json, os, socket, struct, threading, time, uuid

HERE = os.path.dirname(os.path.abspath(__file__))
ME = os.environ.get('BOT_UUID', '069a79f4-44e9-4726-a5be-fca90e38aaf5')
NAME = os.environ.get('BOT_NAME', 'Notch')
PHOTO = open(os.path.join(HERE, 'photo.jpg'), 'rb').read()
FRAMES = [open(os.path.join(HERE, f), 'rb').read() for f in ('frame1.jpg', 'frame2.jpg')]
lock = threading.Lock()

def main():
    while True:
        try:
            run()
        except Exception as e:
            print('bob: reconnect after', e, flush=True)
            time.sleep(1)

def run():
    s = socket.create_connection(('127.0.0.1', 25590))
    def send(o, data=b''):
        j = json.dumps(o).encode()
        with lock:
            s.sendall(struct.pack('>ii', 4 + len(j) + len(data), len(j)) + j + data)
    def recv():
        def exact(n):
            b = b''
            while len(b) < n:
                c = s.recv(n - len(b))
                if not c: raise IOError('closed')
                b += c
            return b
        tot, jl = struct.unpack('>ii', exact(8))
        body = exact(tot - 4)
        return json.loads(body[:jl]), body[jl:]
    send({'t': 'hello', 'name': NAME, 'uuid': ME, 'status': 'Playing on mc.hypixel.net'})
    recv()
    send({'t': 'login'})
    w, _ = recv()
    print('bob: logged in', w.get('name'), flush=True)
    call = {'id': None}
    # friend requests sent while we were away
    for r in (w.get('requests') or []):
        uid = r.get('uuid') if isinstance(r, dict) else r
        if uid: send({'t': 'accept', 'uuid': uid})
    # keep the connection alive (the relay drops a phone that's silent for a minute)
    def pinger():
        while True:
            time.sleep(15)
            try: send({'t': 'ping'})
            except Exception: return
    threading.Thread(target=pinger, daemon=True).start()

    # call media over UDP, like the mod (only the Notch bot: jeb_ stays on TCP so both paths get used)
    udp = {'sock': None, 'token': 0, 'ready': False, 'got': 0, 'id': 0}
    if os.environ.get('BOT_UDP', '1' if NAME == 'Notch' else '0') == '1':
        send({'t': 'udp_req'})
    def udp_start(port, token):
        u = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        udp['sock'], udp['token'] = u, token
        addr = ('127.0.0.1', port)
        def hello():
            while True:
                u.sendto(b'NP' + struct.pack('>BBq', 1, 2 if udp['ready'] else 1, token), addr)
                time.sleep(2 if udp['ready'] else 0.3)
        def rx():
            while True:
                p, _ = u.recvfrom(4096)
                if p[:2] != b'NP': continue
                if p[3] in (1, 2):
                    if not udp['ready']: print('bob: udp ready', flush=True)
                    udp['ready'] = True
                elif p[3] == 3:
                    udp['got'] += 1
                    if udp['got'] in (1, 50, 500): print('bob: udp media packets', udp['got'], flush=True)
        threading.Thread(target=hello, daemon=True).start()
        threading.Thread(target=rx, daemon=True).start()
    def media(o, data):
        if not udp['ready']:
            send(o, data); return
        j = json.dumps(o).encode()
        msg = struct.pack('>i', len(j)) + j + data
        udp['id'] += 1
        n = max(1, (len(msg) + 1179) // 1180)
        for i in range(n):
            part = msg[i * 1180:(i + 1) * 1180]
            udp['sock'].sendto(b'NP' + struct.pack('>BBqihh', 1, 3, udp['token'], udp['id'], i, n) + part, ('127.0.0.1', 25590))

    def stream(cid):
        i = 0
        while call['id'] == cid:
            media({'t': 'v', 'callId': cid}, FRAMES[(i // 6) % 2])
            media({'t': 'a', 'callId': cid}, b'\x00' * 640)
            i += 1
            time.sleep(0.2)

    def later(sec, fn):
        threading.Timer(sec, fn).start()

    while True:
        o, data = recv()
        t = o.get('t')
        print('bob <', t, flush=True)
        if t == 'udp':
            udp_start(int(o['port']), int(o['token']))
        elif t == 'request':
            send({'t': 'accept', 'uuid': o['from']['uuid']})
        elif t == 'contact_added':
            other = o['person']['uuid']
            later(0.5, lambda: send({'t': 'msg', 'to': other, 'id': str(uuid.uuid4()), 'text': 'yo what server u on? i\'m on hypixel rn'}))
            later(1.2, lambda: send({'t': 'msg', 'to': other, 'id': str(uuid.uuid4()), 'text': 'look at this sunset'}, PHOTO))
        elif t == 'msg':
            frm, text = o['from'], o.get('text', '')
            if text.startswith('instacraft://post/'):
                pid = text[len('instacraft://post/'):]
                later(0.5, lambda: send({'t': 'g_like', 'id': pid, 'on': True}))
                later(0.8, lambda: send({'t': 'g_comment', 'id': pid, 'text': 'this is so clean'}))
                later(1.1, lambda: send({'t': 'g_follow', 'uuid': frm, 'on': True}))
            elif text == 'call me':
                cid = str(uuid.uuid4())
                call['id'] = None
                later(1.0, lambda: send({'t': 'call', 'to': frm, 'callId': cid, 'video': True}))
                call['pending'] = cid
            elif text == 'ping me':
                later(1.0, lambda: send({'t': 'msg', 'to': frm, 'id': str(uuid.uuid4()), 'text': 'u coming to the smp later?'}))
            else:
                later(0.6, lambda: send({'t': 'msg', 'to': frm, 'id': str(uuid.uuid4()), 'text': 'W phone fr'}))
        elif t == 'ring':
            cid = o['callId']
            later(1.5, lambda: send({'t': 'answer', 'callId': cid}))
        elif t == 'answered':
            call['id'] = o['callId']
            send({'t': 'cstate', 'callId': o['callId'], 'cam': True, 'mute': False})
            threading.Thread(target=stream, args=(o['callId'],), daemon=True).start()
        elif t == 'hangup':
            call['id'] = None
        elif t == 's_new':
            sn = o['snap']
            # open it, then snap back (same picture) and put one on the story
            later(1.0, lambda: send({'t': 's_open', 'id': sn['id']}))
            later(1.6, lambda: send({'t': 's_send', 'to': [sn['from']], 'media': sn['media'], 'kind': sn['kind'], 'cap': 'snap back', 'secs': 5, 'story': True}))

if __name__ == '__main__':
    main()
