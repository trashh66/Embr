"""Live view and remote for the Fire TV Stick, in a browser."""
import http.server
import os
import subprocess
import sys
import threading
import time

ADB = os.environ.get("ADB", "adb")
def _connected():
    """The Fire TV adb is already connected to (embr shows its address in Settings > System)."""
    out = subprocess.run([ADB, "devices"], capture_output=True, text=True).stdout
    for line in out.splitlines()[1:]:
        parts = line.split()
        if len(parts) == 2 and parts[1] == "device":
            return parts[0]
    sys.exit("No Fire TV connected. Run: adb connect <address from embr Settings > System>")


DEVICE = os.environ.get("TV") or _connected()
PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8790
KEYS = {"up": "DPAD_UP", "down": "DPAD_DOWN", "left": "DPAD_LEFT", "right": "DPAD_RIGHT", "ok": "DPAD_CENTER",
        "back": "BACK", "home": "HOME", "menu": "MENU", "play": "MEDIA_PLAY_PAUSE"}

frame = b""
lock = threading.Lock()


def grab():
    """Keeps the latest frame ready, so any number of viewers never slow the stick down."""
    global frame
    subprocess.run([ADB, "connect", DEVICE], capture_output=True)
    while True:
        r = subprocess.run([ADB, "-s", DEVICE, "exec-out", "screencap", "-p"], capture_output=True)
        if r.returncode == 0 and r.stdout.startswith(b"\x89PNG"):
            with lock:
                frame = r.stdout
        else:
            subprocess.run([ADB, "connect", DEVICE], capture_output=True)
            time.sleep(2)
        time.sleep(0.4)


PAGE = b"""<!doctype html><html><head><meta charset=utf-8><title>Fire TV live</title><style>
body{margin:0;background:#0b0807;color:#ddd;font:14px system-ui;display:flex;flex-direction:column;align-items:center;gap:10px;padding:10px}
img{width:100%;max-width:1280px;aspect-ratio:16/9;background:#000;border-radius:8px}
.pad{display:grid;grid-template-columns:repeat(3,64px);gap:6px}.row{display:flex;gap:6px}
button{height:44px;border:0;border-radius:10px;background:#2a211d;color:#eee;font-size:15px;cursor:pointer;min-width:64px}
button:active{background:#ff8a1f;color:#000}small{opacity:.6}</style></head><body>
<img id=tv alt="Fire TV screen">
<div class=pad><span></span><button data-k=up>&#9650;</button><span></span>
<button data-k=left>&#9664;</button><button data-k=ok>OK</button><button data-k=right>&#9654;</button>
<span></span><button data-k=down>&#9660;</button><span></span></div>
<div class=row><button data-k=back>Back</button><button data-k=home>Home</button><button data-k=menu>Menu</button><button data-k=play>&#9199;</button></div>
<small>Arrow keys, Enter, Backspace and H work too. About one frame a second.</small>
<script>
const tv=document.getElementById('tv');
function next(){const i=new Image();i.onload=()=>{tv.src=i.src;setTimeout(next,150)};i.onerror=()=>setTimeout(next,1000);i.src='/frame.png?'+Date.now()}
next();
const send=k=>fetch('/key/'+k,{method:'POST'});
document.querySelectorAll('button').forEach(b=>b.onclick=()=>send(b.dataset.k));
const map={ArrowUp:'up',ArrowDown:'down',ArrowLeft:'left',ArrowRight:'right',Enter:'ok',Backspace:'back',h:'home',m:'menu',' ':'play'};
addEventListener('keydown',e=>{if(map[e.key]){e.preventDefault();send(map[e.key])}});
</script></body></html>"""


class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def reply(self, code, ctype, body):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path.startswith("/frame.png"):
            with lock:
                f = frame
            return self.reply(200, "image/png", f) if f else self.reply(503, "text/plain", b"no frame yet")
        self.reply(200, "text/html; charset=utf-8", PAGE)

    def do_POST(self):
        k = KEYS.get(self.path.rsplit("/", 1)[-1])
        if not k:
            return self.reply(404, "text/plain", b"unknown key")
        subprocess.Popen([ADB, "-s", DEVICE, "shell", "input", "keyevent", "KEYCODE_" + k])
        self.reply(204, "text/plain", b"")


if __name__ == "__main__":
    threading.Thread(target=grab, daemon=True).start()
    print(f"Fire TV live view on http://localhost:{PORT}", flush=True)
    http.server.ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
