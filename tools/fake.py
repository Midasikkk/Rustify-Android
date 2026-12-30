"""A made-up Spotify for the trial copy of the phone app: lists, search, lyrics, friends and a player without any sound.

    python tools/fake.py            then: adb reverse tcp:8990 tcp:8990
Prints every command that changes something, so that a test can read what was asked."""
import base64, colorsys, hashlib, io, json, random, re, sys, threading, time, urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from PIL import Image, ImageDraw

HERE = "http://127.0.0.1:8990"
# --flow 6000: songs flow into each other, the next one begins so many milliseconds before the end, as with the crossfade of Spotify
FLOW = int(sys.argv[sys.argv.index("--flow") + 1]) if "--flow" in sys.argv else 0
NAMES = ["Полночный трамвай", "Записано на кухне", "Маяк", "Paper Planets", "Снег в наушниках", "Slow Motion Rain", "Дом у воды", "Над облаками", "Тёплый свет", "Northern Line (Extended Night Version)", "Две минуты до лета", "Glass Harbour"]
BANDS = ["Северный ветер", "Low Tide", "Тихий час", "Anna & The Lamps"]
LONG = 129000
def named(n): return {"name": BANDS[n % 4], "uri": f"spotify:artist:{n % 4:022d}", "id": f"{n % 4:022d}"}
def images(n): return [{"url": f"{HERE}/cover/{n % 12}.png?{w}", "width": w} for w in (640, 300, 64)]
def album(n): return {"type": "album", "name": f"Альбом {n % 12 + 1}", "uri": f"spotify:album:{n % 12:022d}", "images": images(n), "release_date": f"20{10 + n % 12}-04-01", "artists": [named(n)], "album_type": "album"}
# episodes are the numbers from 50000 on: 25 of each of three podcasts
SHOWS = ["Ночные разговоры", "Tech Weekly", "Истории из поезда"]
def show(n): return {"type": "show", "name": SHOWS[n % 3], "uri": f"spotify:show:{n % 3:022d}", "publisher": BANDS[n % 4], "images": images(n + 6), "description": "Разговоры обо всём, что не успели обсудить днём"}
def episode(n):
    k = n - 50000; s = k // 100; i = k % 100
    point = {"resume_position_ms": 600000, "fully_played": False} if i == 1 else {"resume_position_ms": 0, "fully_played": i == 2}
    return {"type": "episode", "uri": f"spotify:episode:{n:022d}", "name": f"Выпуск {75 - i}: про дороги и огни", "duration_ms": 1800000 + i * 60000, "images": images(s + 6), "release_date": time.strftime("%Y-%m-%d", time.gmtime(time.time() - i * 3 * 86400)), "is_playable": True, "explicit": False, "resume_point": point, "show": show(s)}
def song(n): return episode(n) if n >= 50000 else {"type": "track", "uri": f"spotify:track:{n:022d}", "name": NAMES[n % 12] + (" (Super Slowed)" if n >= 9000 else f" {n // 12 + 1}" if n >= 12 else ""), "artists": [named(n)] + ([named(n + 1)] if n % 5 == 0 else []), "album": album(n), "duration_ms": 20000 if 2000 <= n < 9000 else LONG + n * 1000, "explicit": n % 7 == 3, "is_playable": n != 5}
def artist(n): return {"type": "artist", "name": BANDS[n % 4], "uri": f"spotify:artist:{n % 4:022d}", "id": f"{n % 4:022d}", "images": images(n + 4)}
CHANGED = {}; BORN = int(time.time())
def plist(n): return {"type": "playlist", "name": ["Ночная дорога", "Для работы", "Spring 2026", "Тренировка", "Дождь"][n % 5], "uri": f"spotify:playlist:{n:022d}", "images": images(n + 2), "owner": {"id": "anna", "display_name": "Аня"}, "snapshot_id": f"{BORN}-{CHANGED.get(n, 0)}", "description": "Когда едешь и никуда не спешишь"}
OWN = [0, 1, 2, 3, 4]; NEW = {}
def shown(n): return {**plist(n), "images": [] if n > 4 else images(n + 2), **NEW.get(n, {})}
def page(rows, q): o, l = int(q.get("offset", 0)), int(q.get("limit", 50)); return {"total": len(rows), "items": rows[o:o + l]}
def when(n): return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(time.time() - n * 7200))
LIKED = [{"added_at": when(n), "track": song(n)} for n in range(0, 120, 2)]
LISTS = {}
def rows(n):
    if n not in LISTS: LISTS[n] = made(n)
    return LISTS[n]
def made(n): return [{"added_at": when(i), "added_by": {"id": "anna"}, "item": song((i * 7 + n) % 457)} for i in range(457 if n == 0 else 30)] if n != 1 else [local("track01", ""), {"added_at": when(0), "added_by": {"id": "anna"}, "item": song(8)}, local("Туман", "Ёж"), local("Only at home", "Nobody")] + [{"added_at": when(i), "added_by": {"id": "anna"}, "item": song(i * 7 + 1)} for i in range(2, 13)]
def local(name, by): return {"added_at": when(0), "added_by": {"id": "anna"}, "is_local": True, "item": {"type": "track", "uri": f"spotify:local:{by}::{name}:14", "name": name, "artists": [{"name": by, "uri": None}] if by else [], "album": {"name": "", "images": []}, "duration_ms": 14000, "is_local": True}}

lock = threading.RLock()
STALE = [False]  # /stale?on=1: as after a lost net, Spotify does not find the device; only one song started by itself still plays, as the app on the phone can
P = {"line": list(range(0, 12)), "at": 7, "ms": 9000, "since": time.time(), "playing": "--paused" not in sys.argv, "shuffle": False, "repeat": "off", "context": f"spotify:playlist:{0:022d}", "extra": [], "on": "ph"}
DEVICES = {"ph": ("V2329A", "Smartphone"), "pc": ("Rustify", "Computer")}
def device(d): return {"id": d, "name": DEVICES[d][0], "type": DEVICES[d][1], "is_active": P["on"] == d}
saved, limit = {song(n)["uri"] for n in range(0, 120, 2)} | {artist(n)["uri"] for n in range(3)} | {show(n)["uri"] for n in range(2)}, False
def number(uri): n = uri.split(":")[-1]; return int(n) if n.isdigit() else 0
def now():
    with lock:
        ms = P["ms"] + ((time.time() - P["since"]) * 1000 if P["playing"] else 0)
        s = song(P["line"][P["at"]])
        if ms >= s["duration_ms"] - FLOW: move(1); return now()
        return s, int(ms)
def put(ms): P["ms"], P["since"] = ms, time.time()
def move(by):
    if by > 0 and P["extra"]: P["line"].insert(P["at"] + 1, P["extra"].pop(0))
    P["at"] = (P["at"] + by) % len(P["line"]); put(0)

LYRICS = [("Every window holds a light", 6000, 9500), ("И пока дорога тянется до самого рассвета, никуда не нужно торопиться", 15000, 22000), ("Просто едем", 22500, 24500), ("дальше", 24800, 26500), ("сквозь ночной туман", 27000, 30000), ("туда, где тихо", 30500, 33500), ("и видно каждую звезду", 34000, 38500), ("Просто едем", 52000, 54500), ("дальше", 55000, 57000), ("La la la", 70000, 74000), ("사랑해", 75000, 77000), ("しずむ", 77000, 79000), ("Every window holds a light", 80000, 85000), ("Просто едем", 100000, 103000)]
def lyricsfile():
    out = ["version: 1", "lines:"]
    for text, a, b in LYRICS:
        out += [f"- text: {json.dumps(text, ensure_ascii=False)}", f"  start_ms: {a}", f"  end_ms: {b}", "  words:"]
        words = re.findall(r"\S+\s*", text)
        for i, w in enumerate(words): out += [f"  - text: {json.dumps(w, ensure_ascii=False)}", f"    start_ms: {a + (b - a) * i // len(words)}"]
    return "\n".join(out) + "\n"

# an update for the trial copy: python tools/fake.py 0.1.1 trial.apk
NEWEST = {"tag_name": "v" + sys.argv[-2], "assets": [{"browser_download_url": HERE + "/new.apk"}]} if sys.argv[-1].endswith(".apk") else None
pictures = {}
def cover(n, w):
    if (n, w) not in pictures:
        r = random.Random(n * 7 + 1); h = r.random()
        def c(s, v, d=0): return tuple(int(x * 255) for x in colorsys.hsv_to_rgb((h + d) % 1, s, v))
        im = Image.new("RGB", (w, w)); d = ImageDraw.Draw(im)
        for y in range(w): d.line((0, y, w, y), tuple((a * (w - y) + b * y) // w for a, b in zip(c(.8, .35), c(.6, .7, .12))))
        x, y, s = r.randint(w // 5, w // 2), r.randint(w // 6, w // 3), w // 5; d.ellipse((x, y, x + s, y + s), c(.5, 1, .5))
        for k in range(3): d.polygon([(0, w)] + [(i * w // 8, int(w * (.5 + .16 * k) + r.randint(-w // 14, w // 14))) for i in range(9)] + [(w, w)], c(.7, .5 - .15 * k, .05 * k))
        out = io.BytesIO(); im.save(out, "PNG"); pictures[n, w] = out.getvalue()
    return pictures[n, w]

# what the first friend plays; GET /friend?n=5&playing=0&ms=0&with=1 changes it, and whoever listens at the line hears of it
FRIEND = {"n": 3, "playing": 1, "ms": 20000, "at": time.time(), "with": 0, "me": "", "told": 0}

def friends(body):
    if body.get("key"): FRIEND["me"] = hashlib.sha256(body["key"].encode()).hexdigest()[:32]
    def f(i, name, n, playing, ago, ms=20000, me=""): s = song(n); return {"id": str(i), "name": name, "cover": "", "playing": playing, "ms": ms, "ago": ago, "track": json.dumps({"uri": s["uri"], "name": s["name"], "artists": s["artists"], "album": {"name": s["album"]["name"], "uri": s["album"]["uri"]}, "cover": "", "cover_large": "", "ms": s["duration_ms"], "explicit": False, "local": False, "playable": True, "added_by": "", "added_at": "", **({"with": me} if me else {})})}
    wrong = "code" if body.get("add") not in (None, "K7M29-QXP4T", "owner") else None
    return {"code": "ABCDE12345", "owner": False, "friends": [f(1, "Лёша", FRIEND["n"], bool(FRIEND["playing"]), int((time.time() - FRIEND["at"]) * 1000), FRIEND["ms"], FRIEND["me"] if FRIEND["with"] else ""), f(2, "Марина", 8, False, 900000)], "wrong": wrong}


class Spotify(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def line(self):
        accept = base64.b64encode(hashlib.sha1((self.headers["Sec-WebSocket-Key"] + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()).decode()
        self.send_response(101); self.send_header("Upgrade", "websocket"); self.send_header("Connection", "Upgrade"); self.send_header("Sec-WebSocket-Accept", accept); self.end_headers()
        self.close_connection, heard = True, -1
        try:
            while True:
                if heard != FRIEND["told"]:
                    heard = FRIEND["told"]; data = json.dumps(friends({})).encode()
                    self.wfile.write((bytes([0x81, len(data)]) if len(data) < 126 else bytes([0x81, 126]) + len(data).to_bytes(2, "big")) + data); self.wfile.flush()
                time.sleep(0.3)
        except OSError: pass
    def answer(self):
        global limit
        u = urllib.parse.urlsplit(self.path); q = dict(urllib.parse.parse_qsl(u.query)); p = u.path
        if self.headers.get("Upgrade", "").lower() == "websocket": return self.line()
        raw = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
        code, out, kind = 200, None, "application/json"
        if self.command != "GET" and p != "/api/token": print(self.command, self.path, re.sub(r'"key":"[^"]*"', '"key":"…"', raw), flush=True)
        ident = p.split("/")[2] if p.count("/") > 1 else ""
        if p == "/api/token": out = {"access_token": "a", "expires_in": 3600, "refresh_token": "demo"}
        elif p.startswith("/cover/"): out, kind = cover(int(p[7:-4]), int(u.query or 300)), "image/png"
        elif p == "/authorize": self.send_response(302); self.send_header("Location", f"{q['redirect_uri']}?code=demo&state={q['state']}"); self.send_header("Content-Length", "0"); return self.end_headers()
        elif p == "/me": out = {"id": "anna", "display_name": "Аня", "images": images(9)}
        elif p == "/me/playlists" and self.command == "POST": n = max(OWN + [4]) + 1; OWN.insert(0, n); LISTS[n] = []; NEW[n] = {"name": json.loads(raw)["name"]}; code, out = 201, shown(n)
        elif p == "/me/playlists": out = page([shown(n) for n in OWN], q)
        elif p == "/me/following": out = {"artists": {"items": [artist(n) for n in range(4) if artist(n)["uri"] in saved], "cursors": {"after": None}}}
        elif p == "/me/shows": out = page([{"show": show(n)} for n in range(3) if show(n)["uri"] in saved], q)
        elif p.startswith("/shows/"): n = int(ident); out = page([episode(50000 + n * 100 + i) for i in range(75)], q) if p.endswith("/episodes") else show(n)
        elif p == "/me/tracks": out = page(LIKED, q)
        elif p == "/me/albums": out = page([{"album": album(n)} for n in range(6)], q)
        elif p == "/me/top/artists": out = {"items": [artist(n) for n in range(4)]}
        elif p == "/me/top/tracks": out = {"items": [song(n) for n in range(10)]}
        elif p == "/me/player/recently-played": out = {"items": [{"track": song(n), "context": {"uri": ["spotify:user:anna:collection", plist(0)["uri"], plist(3)["uri"], album(n)["uri"]][n % 4]}} for n in range(20)]}
        elif p.startswith("/me/library"): 
            for uri in q["uris"].split(","):
              if p.endswith("contains"): out = [uri in saved]
              else:
                (saved.add if self.command == "PUT" else saved.discard)(uri); code = 204
                if ":playlist:" in uri: OWN[:] = [n for n in OWN if n != number(uri)] + ([number(uri)] if self.command == "PUT" else [])
                if ":track:" in uri: LIKED[:] = [r for r in LIKED if r["track"]["uri"] != uri]
                if self.command == "PUT" and ":track:" in uri: LIKED.insert(0, {"added_at": when(0), "track": song(number(uri))})
        elif p == "/me/player/devices": out = {"devices": [device(d) for d in DEVICES]}
        elif p == "/me/player/queue" and self.command == "GET": out = {"queue": [song(n) for n in P["extra"] + (P["line"][P["at"] + 1:] + P["line"])[:20]]}
        elif p == "/me/player" and self.command == "GET": s, ms = now(); out = {"device": device(P["on"]), "item": s, "is_playing": P["playing"], "progress_ms": ms, "shuffle_state": P["shuffle"], "repeat_state": P["repeat"], "context": {"uri": P["context"]}}
        elif p == "/stale": STALE[0] = q.get("on") == "1"; out = {"on": STALE[0]}
        elif p == "/me/player/play" and STALE[0] and ("device_id" in q or len(json.loads(raw or "{}").get("uris", [])) != 1): code, out = 404, {"error": {"status": 404, "message": "Device not found"}}
        elif p.startswith("/me/player"):
            with lock:
                code, what, body = 204, p[11:], json.loads(raw) if raw else {}
                s, ms = now()
                if self.command == "PUT" and "device_ids" in body: P["on"] = body["device_ids"][0]
                elif what == "play" and body:
                    if "uris" in body: P["line"], P["at"], P["context"] = [number(x) for x in body["uris"]], 0, ""
                    else:
                        c = P["context"] = body["context_uri"]; line = [number(r["track"]["uri"]) for r in LIKED] if c.endswith("collection") else [number(r["item"]["uri"]) for r in rows(number(c)) if not r.get("is_local")] if ":playlist:" in c else list(range(number(c) % 12, 120, 12))
                        P["line"] = line; at = body.get("offset", {}).get("uri"); P["at"] = line.index(number(at)) if at and number(at) in line else 0
                    put(body.get("position_ms", 0)); P["playing"] = True
                elif what == "play": put(ms); P["playing"] = True
                elif what == "pause": put(ms); P["playing"] = False
                elif what == "next": move(1)
                elif what == "previous": move(-1)
                elif what == "seek": put(int(q["position_ms"]))
                elif what == "shuffle": P["shuffle"] = q["state"] == "true"
                elif what == "repeat": P["repeat"] = q["state"]
                elif what == "queue": P["extra"].append(number(q["uri"]))
        elif p == "/search" and q.get("type") == "album": out = {"albums": {"items": [album(n) for n in range(12)]}}
        elif p == "/search":
            word = q["q"].replace("artist:", "").strip('"').lower(); every = [song(n) for n in range(60) if word in song(n)["name"].lower() or word in song(n)["artists"][0]["name"].lower()]
            every = [song(n) for n in range(2000, 2012) if q["q"].startswith("artist:") and word in song(n)["artists"][0]["name"].lower()][:3] + every  # songs that are in no playlist, 20 s long
            at = int(q.get("offset", 0)); found = every[at:at + 10]
            if not at: found = found[:2] + [song(9000 + number(s["uri"]) % 12) for s in found[:1]] + found[2:]  # another version of what is in the playlists
            def part(rows): return {"items": rows[at:at + 10], "next": "more" if at + 10 < len(rows) else None}
            out = {"tracks": {"items": found, "next": "more" if at + 10 < len(every) else None}, "artists": part([artist(n) for n in range(4) if word in BANDS[n].lower()] + [{**artist(n), "name": b, "uri": f"spotify:artist:{n:022d}", "id": f"{n:022d}"} for n, b in ((5, "Mira"), (6, "Second Moon")) if word == b.lower()]), "albums": part([album(n) for n in range(24)] if every else []), "playlists": part([None] + ([plist(1)] if every else [])), "shows": part([show(n) for n in range(3) if word in SHOWS[n].lower()])}
        elif p.startswith("/tracks/"): out = song(int(ident))
        elif p.startswith("/playlists/") and self.command != "GET":
            n, body = int(ident), json.loads(raw); CHANGED[n] = CHANGED.get(n, 0) + 1
            if self.command == "DELETE": gone = {i["uri"] for i in body["items"]}; LISTS[n] = [r for r in rows(n) if r["item"]["uri"] not in gone]
            elif not p.endswith("/items"): NEW[n] = {**NEW.get(n, {}), **body}
            elif self.command == "PUT": f, t = body["range_start"], body["insert_before"]; r = rows(n).pop(f); rows(n).insert(t - (t > f), r)
            else: at = body.get("position", len(rows(n))); rows(n)[at:at] = [{"added_at": when(0), "added_by": {"id": "anna"}, "item": song(number(x))} for x in body["uris"]]
            out = {"snapshot_id": f"{BORN}-{CHANGED[n]}"}
        elif p.startswith("/playlists/"): out = page(rows(int(ident)), q) if p.endswith("/items") else shown(int(ident))
        elif p.startswith("/albums/"): out = {**album(int(ident)), "tracks": page([song(n) for n in range(int(ident), 120, 12)], q)}
        elif p.startswith("/artists/"): out = page([album(n) for n in range(6)], q) if p.endswith("/albums") else artist(int(ident))
        elif p == "/words/get": out = {"responseData": {"translatedText": "\n".join("перевод: " + line for line in q["q"].split("\n")), "detectedLanguage": "en"}, "responseStatus": 200}
        elif p in ("/get", "/search/lyrics"): out = {"duration": float(q["duration"]), "hasWordSync": True, "lyricsfile": lyricsfile()}
        elif p == "/search/artist": out = {"data": [{"id": BANDS.index(q["q"]) if q["q"] in BANDS else 9, "name": q["q"], "nb_fan": 1}]}
        elif p.startswith("/artist/") and p.endswith("/related"): out = {"data": [{"name": b} for b in BANDS + ["Mira", "Second Moon"]]}
        elif p.startswith("/artist/") and p.endswith("/albums"): n = int(ident); out = {"data": [{"title": f"Альбом {n + 1}", "release_date": time.strftime("%Y-%m-%d", time.gmtime(time.time() - (n + 1) * 5 * 86400)), "cover_medium": f"{HERE}/cover/{n + 3}.png?300"}]}
        elif p == "/flow": out = {"flow": FLOW}
        elif p == "/releases/latest": out = NEWEST
        elif p == "/new.apk": out, kind = open(sys.argv[-1], "rb").read(), "application/vnd.android.package-archive"
        elif p == "/friend": FRIEND.update({k: int(v) for k, v in q.items()}); FRIEND["at"] = time.time(); FRIEND["told"] += 1; out = FRIEND
        elif p == "/friends": out = friends(json.loads(raw)) if raw else None; code = 200 if raw else 404
        else: code = 404
        if limit and p.startswith("/search"): code, out = 429, None
        data = out if isinstance(out, bytes) else b"" if out is None else json.dumps(out).encode()
        self.send_response(code); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(data))); self.end_headers()
        self.wfile.write(data)
    do_GET = do_PUT = do_POST = do_DELETE = answer
    def log_message(self, *a): pass

if __name__ == "__main__": ThreadingHTTPServer(("127.0.0.1", 8990), Spotify).serve_forever()
