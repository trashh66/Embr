package app.embr.watch

/** The page the phone opens after scanning the QR code on the TV. */
object PhonePage {
    val html = """
<!DOCTYPE html>
<html lang="en"><head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>embr setup</title>
<style>
  :root { color-scheme: dark; }
  body { margin:0; font:16px/1.5 system-ui,-apple-system,Segoe UI,Roboto,sans-serif; background:#0D0A09; color:#F5EDE8; }
  main { max-width:560px; margin:0 auto; padding:20px 16px 48px; }
  h1 { font-size:26px; margin:4px 0 2px; } h1 span { color:#FF8A1F; }
  h2 { font-size:18px; margin:0 0 8px; }
  .sub { color:#A8978F; margin:0 0 20px; }
  details { margin:6px 0; } summary { cursor:pointer; padding:4px 0; } details p { margin:4px 0 8px 16px; color:#B8ACA4; }
  section { background:#1A1311; border:1px solid #2E2420; border-radius:14px; padding:16px; margin:0 0 16px; }
  ol { padding-left:20px; margin:0 0 12px; color:#E6D9D2; } li { margin:4px 0; }
  label { display:block; font-weight:600; margin:12px 0 4px; }
  input[type=text], input[type=password] { width:100%; box-sizing:border-box; padding:12px; border-radius:10px; border:1px solid #3A2D27; background:#0D0A09; color:#fff; font-size:16px; }
  input[type=file] { width:100%; margin:6px 0 10px; }
  button, .btn { display:inline-block; background:linear-gradient(135deg,#FFB547,#FF8A1F,#FF0F7B); color:#140E0C; font-weight:700; border:0; border-radius:10px; padding:12px 18px; font-size:16px; text-decoration:none; }
  .hint { color:#A8978F; font-size:14px; }
  #log div { padding:6px 0; border-top:1px solid #2E2420; font-size:14px; }
  .ok { color:#7CE3A6; } .err { color:#FF8A8A; }
  code { background:#0D0A09; padding:1px 5px; border-radius:5px; }
</style></head>
<body><main>
  <h1><span>embr</span> setup</h1>
  <p class="sub">This page talks to your Fire TV over your home Wi-Fi.</p>
  <p id="status" class="hint">Loading status…</p>

  <section>
    <h2>1. VPN configs</h2>
    <p class="hint">embr uses WireGuard <code>.conf</code> files from your VPN provider, one per server. Get one for each country you want. Two per country is better: if a streaming service blocks one, embr tries the other.</p>
    <details><summary><b>Proton VPN</b></summary><p>account.protonvpn.com ▸ Downloads ▸ WireGuard configuration. Platform Android, pick a server, download.</p></details>
    <details><summary><b>Mullvad</b></summary><p>mullvad.net ▸ Account ▸ WireGuard configuration. Generate a key, pick the countries, download. Unzip and send the <code>.conf</code> files.</p></details>
    <details><summary><b>Surfshark</b></summary><p>my.surfshark.com ▸ VPN ▸ Manual setup ▸ Router ▸ WireGuard. Make a key pair, pick a location, download.</p></details>
    <details><summary><b>PureVPN</b></summary><p>Member Area ▸ Manual Configuration. Pick a country, choose WireGuard, download.</p></details>
    <details><summary><b>TorGuard</b></summary><p>Config generator ▸ tunnel type WireGuard, pick a server, Generate Config. TorGuard's configs expire, so make new ones if a country stops connecting.</p></details>
    <details><summary><b>IVPN, Windscribe, AirVPN, PrivadoVPN</b></summary><p>Each has a WireGuard config generator in its account pages.</p></details>
    <details><summary><b>Your own server</b></summary><p>A WireGuard server you run abroad (a friend's place, a Raspberry Pi, a rented server) works too. Streaming services rarely block these.</p></details>
    <details><summary><b>Others</b></summary><p>Any provider that lets you download WireGuard files works. For NordVPN and PIA, use the sign-in below instead. ExpressVPN, CyberGhost, hide.me, IPVanish and others without WireGuard files: use "My VPN app" mode in embr's Settings ▸ VPN.</p></details>
    <p class="hint">embr reads the country from the file. If it can't, it checks where the server is.</p>
    <input id="files" type="file" accept=".conf,text/plain" multiple>
    <button onclick="upload()">Send to TV</button>
    <div id="log"></div>
  </section>

  <section>
    <h2>NordVPN or PIA</h2>
    <p class="hint">No files needed. embr sets up servers in every country for you.</p>
    <label for="nord">NordVPN access token</label>
    <input id="nord" type="password" autocomplete="off" placeholder="nordaccount.com ▸ NordVPN ▸ Set up NordVPN manually">
    <p class="hint">Make a token there, paste it here. embr uses it once to fetch your servers and doesn't keep it.</p>
    <label for="piaUser">PIA username</label>
    <input id="piaUser" type="text" autocomplete="off" placeholder="p1234567">
    <label for="piaPass">PIA password</label>
    <input id="piaPass" type="password" autocomplete="off">
    <p class="hint">PIA gives out a new key each time you connect, so embr keeps this sign-in, encrypted on the TV. <a href="#" onclick="piaOut();return false">Sign out of PIA</a></p>
    <p><button onclick="vpnSave()">Set up</button> <span id="vpnsaved" class="hint"></span></p>
  </section>

  <section>
    <h2>2. Keys and settings</h2>
    <label for="tmdb">TMDB API key or read access token</label>
    <input id="tmdb" type="password" placeholder="leave empty to keep the current key" autocomplete="off">
    <p class="hint" id="tmdbhint">Free at themoviedb.org ▸ Settings ▸ API. Either the API key or the API read access token works.</p>
    <label for="home">Home country (2 letters)</label>
    <input id="home" type="text" maxlength="2" placeholder="e.g. US, GB">
    <label for="audio">Preferred audio language (2 letters)</label>
    <input id="audio" type="text" maxlength="2" placeholder="en">
    <p><button onclick="save()">Save</button> <span id="saved" class="hint"></span></p>
  </section>

  <section>
    <h2>3. Test report</h2>
    <p class="hint">What embr has logged on this TV (connections, launches), as one JSON file. Handy for bug reports.</p>
    <a class="btn" id="report" href="#">Download report</a>
  </section>
</main>
<script>
const t = new URLSearchParams(location.search).get('t');
document.getElementById('report').href = '/report.json?t=' + t;
function line(text, ok) { const d = document.createElement('div'); d.className = ok ? 'ok' : 'err'; d.textContent = text; document.getElementById('log').prepend(d); }
async function status() {
  try {
    const s = await (await fetch('/status?t=' + t)).json();
    document.getElementById('status').textContent = 'TV has ' + s.configs + ' config(s) for ' + (s.countries.join(', ') || 'no countries') + '. TMDB key: ' + (s.tmdbKey || (s.tmdbKeySet ? 'set' : 'not set')) + '. Home country: ' + (s.home || 'not set') + '.' + (s.pia ? ' PIA: signed in.' : '') + (s.import ? ' ' + s.import + '.' : '');
    if (s.tmdbKey === 'built in') { document.getElementById('tmdb').placeholder = 'built in, nothing needed (optional: your own key)'; document.getElementById('tmdbhint').textContent = 'embr has a TMDB key built in. Only add one here to use your own instead.'; }
    if (s.home) document.getElementById('home').placeholder = s.home;
    document.getElementById('audio').placeholder = s.audio;
  } catch (e) { document.getElementById('status').textContent = 'Could not reach the TV. Is the Phone setup screen still open?'; }
}
async function upload() {
  const files = document.getElementById('files').files;
  if (!files.length) return line('Choose one or more .conf files first.', false);
  for (const f of files) {
    try {
      const r = await fetch('/upload?t=' + t + '&name=' + encodeURIComponent(f.name), { method: 'POST', body: await f.text() });
      const msg = await r.text();
      line(f.name + ': ' + msg, r.ok && !msg.startsWith('Error'));
    } catch (e) { line(f.name + ': ' + e, false); }
  }
  status();
}
async function vpnSave() {
  const body = new URLSearchParams({ nord: document.getElementById('nord').value, piaUser: document.getElementById('piaUser').value, piaPass: document.getElementById('piaPass').value });
  const r = await fetch('/settings?t=' + t, { method: 'POST', body });
  document.getElementById('vpnsaved').textContent = await r.text();
  for (const id of ['nord', 'piaPass']) document.getElementById(id).value = '';
  setTimeout(status, 4000); setTimeout(status, 30000); setTimeout(status, 70000);
}
async function piaOut() {
  const r = await fetch('/settings?t=' + t, { method: 'POST', body: new URLSearchParams({ piaOut: '1' }) });
  document.getElementById('vpnsaved').textContent = await r.text(); status();
}
async function save() {
  const body = new URLSearchParams({ tmdb: document.getElementById('tmdb').value, home: document.getElementById('home').value, audio: document.getElementById('audio').value });
  const r = await fetch('/settings?t=' + t, { method: 'POST', body });
  document.getElementById('saved').textContent = await r.text();
  document.getElementById('tmdb').value = '';
  status();
}
status();
</script>
</body></html>
""".trimIndent()
}
