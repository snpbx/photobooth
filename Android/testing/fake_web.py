"""Stand-ins for Cloudinary's upload API and GitHub's contents API on port 8800.

Saves what arrives under <output>/cloudinary and <output>/github, and serves the
GitHub side back at /site/... so a published page can be opened in a browser.
Tell the booth to use it by pushing an endpoints file to the tablet:

    {"cloudinaryApi":"http://10.0.2.2:8800","githubApi":"http://10.0.2.2:8800"}
    adb push endpoints.json /sdcard/Android/data/com.snapbox.photobooth/files/

The GitHub token it accepts is `test-token`; the Cloudinary preset is whatever
the booth sends.

    python3 fake_web.py <output folder>
"""
import sys, os, json, re, base64, hashlib
from http.server import HTTPServer, BaseHTTPRequestHandler
from urllib.parse import urlparse, unquote

OUT = sys.argv[1]


class H(BaseHTTPRequestHandler):
    def reply(self, code, obj, ctype="application/json"):
        body = obj if isinstance(obj, bytes) else json.dumps(obj).encode()
        self.send_response(code); self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)

    def body(self):
        return self.rfile.read(int(self.headers.get("Content-Length", 0)))

    def gh_path(self):
        m = re.match(r"/repos/([^/]+)/([^/]+)/contents/(.*)", urlparse(self.path).path)
        return m and os.path.join(OUT, "github", unquote(m.group(3)))

    def do_GET(self):
        p = urlparse(self.path).path
        if p.startswith("/site/"):
            f = os.path.join(OUT, "github", unquote(p[6:]))
            if f.endswith("/"): f += "index.html"
            if os.path.isfile(f):
                ext = f.rsplit(".", 1)[-1]
                ct = {"html": "text/html", "gif": "image/gif", "mp4": "video/mp4"}.get(ext, "image/jpeg")
                return self.reply(200, open(f, "rb").read(), ct)
            return self.reply(404, {"message": "Not Found"})
        if re.match(r"^/repos/[^/]+/[^/]+$", p):
            return self.reply(200, {"full_name": p[7:], "permissions": {"push": True}})
        f = self.gh_path()
        if f and os.path.isfile(f):
            data = open(f, "rb").read()
            return self.reply(200, {"sha": hashlib.sha1(data).hexdigest(), "content": base64.encodebytes(data).decode()})
        self.reply(404, {"message": "Not Found"})

    def do_PUT(self):
        f = self.gh_path(); j = json.loads(self.body())
        if self.headers.get("Authorization") != "Bearer test-token":
            return self.reply(401, {"message": "Bad credentials"})
        os.makedirs(os.path.dirname(f), exist_ok=True)
        existed = os.path.isfile(f)
        if existed and j.get("sha") != hashlib.sha1(open(f, "rb").read()).hexdigest():
            return self.reply(409, {"message": "sha mismatch"})
        open(f, "wb").write(base64.b64decode(j["content"]))
        print(f"GITHUB PUT {f[len(OUT):]} {'update' if existed else 'create'} '{j['message']}'", flush=True)
        self.reply(200 if existed else 201, {"content": {"path": f}})

    def do_POST(self):
        m = re.match(r"/v1_1/([^/]+)/(\w+)/upload", self.path)
        raw = self.body()
        b = self.headers["Content-Type"].split("boundary=")[1].encode()
        fields, names = {}, {}
        for part in raw.split(b"--" + b)[1:-1]:
            head, _, val = part.partition(b"\r\n\r\n"); val = val[:-2]
            name = re.search(rb'name="([^"]+)"', head).group(1).decode()
            fields[name] = val
            fn = re.search(rb'filename="([^"]+)"', head)
            if fn: names[name] = fn.group(1).decode()
        pid = fields["public_id"].decode()
        ext = names.get("file", "x.bin").rsplit(".", 1)[-1]
        f = os.path.join(OUT, "cloudinary", m.group(1), m.group(2), pid + "." + ext)
        os.makedirs(os.path.dirname(f), exist_ok=True); open(f, "wb").write(fields["file"])
        print(f"CLOUDINARY {m.group(2)} {pid}.{ext} {len(fields['file'])} bytes preset={fields.get('upload_preset', b'').decode()}", flush=True)
        self.reply(200, {"secure_url": f"https://res.cloudinary.com/{m.group(1)}/{m.group(2)}/upload/{pid}"})

    def log_message(self, *a):
        pass


HTTPServer(("0.0.0.0", 8800), H).serve_forever()
