package br.com.paliodash.pro.data.mirror

import br.com.paliodash.pro.data.ai.diagnosticJson
import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
internal data class WebCarState(
    val speedKmh: Int? = null,
    val speedSource: String = "ECU",
    val rpm: Int? = null,
    val coolantC: Int? = null,
    val voltageV: Double? = null,
    val instantKmL: Double? = null,
    val hourlyLh: Double? = null,
    val averageKmL: Double? = null,
    val tripKm: Double? = null,
    val level: String = "UNKNOWN",
    val levelLabel: String = "Sem dados",
    val reason: String = "Aguardando dados do veículo",
    val simulation: Boolean = false,
    val radarText: String? = null,
    val radarOverLimit: Boolean = false,
)

internal class WebCarServer(
    private val bindAddress: InetAddress,
    private val pin: String,
    private val stateProvider: () -> WebCarState,
    private val port: Int = DEFAULT_PORT,
) : Closeable {
    private val closed = AtomicBoolean(false)
    @Volatile private var listener: ServerSocket? = null
    private var job: Job? = null

    val localPort: Int
        get() = listener?.localPort ?: port

    fun start(scope: CoroutineScope): Job {
        val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(bindAddress, port))
            soTimeout = 800
        }
        listener = server
        val launched = scope.launch(Dispatchers.IO) {
            try {
                while (currentCoroutineContext().isActive && !closed.get()) {
                    try {
                        server.accept().use { peer ->
                            runCatching { handle(peer) }
                        }
                    } catch (_: SocketTimeoutException) {
                        // Poll cancellation periodically.
                    } catch (_: java.io.IOException) {
                        if (closed.get() || !currentCoroutineContext().isActive) break
                    }
                }
            } finally {
                close()
            }
        }
        job = launched
        return launched
    }

    private fun handle(socket: Socket) {
        if (!socket.inetAddress.isSiteLocalAddress && !socket.inetAddress.isLoopbackAddress) return
        socket.soTimeout = 1_500
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
        val requestLine = reader.readLine()?.trim().orEmpty()
        var headerCount = 0
        while (headerCount < 64) {
            val line = reader.readLine()
            if (line.isNullOrEmpty()) break
            headerCount++
        }
        val parts = requestLine.split(' ')
        if (parts.size < 2 || (parts[0] != "GET" && parts[0] != "HEAD")) {
            writeResponse(socket, "405 Method Not Allowed", "text/plain; charset=utf-8", "Method Not Allowed")
            return
        }
        val target = parts[1]
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "")
        val queryPin = extractQueryParam(query, "pin")
        when (path) {
            "/api/state" -> {
                if (!pinMatches(queryPin)) {
                    writeResponse(
                        socket,
                        "401 Unauthorized",
                        "application/json; charset=utf-8",
                        """{"error":"PIN invalido"}""",
                    )
                    return
                }
                val body = diagnosticJson.encodeToString(WebCarState.serializer(), stateProvider())
                writeResponse(socket, "200 OK", "application/json; charset=utf-8", body)
            }
            "/", "/index.html" -> {
                writeResponse(socket, "200 OK", "text/html; charset=utf-8", dashboardHtml())
            }
            else -> {
                writeResponse(socket, "404 Not Found", "text/plain; charset=utf-8", "Not Found")
            }
        }
    }

    private fun pinMatches(candidate: String?): Boolean {
        if (candidate == null) return false
        return MessageDigest.isEqual(
            candidate.toByteArray(Charsets.UTF_8),
            pin.toByteArray(Charsets.UTF_8),
        )
    }

    private fun extractQueryParam(query: String, name: String): String? {
        if (query.isEmpty()) return null
        return query.split('&').firstNotNullOfOrNull { pair ->
            val key = pair.substringBefore('=')
            if (key != name || '=' !in pair) return@firstNotNullOfOrNull null
            runCatching { URLDecoder.decode(pair.substringAfter('='), "UTF-8") }.getOrNull()
        }
    }

    private fun writeResponse(socket: Socket, status: String, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.ISO_8859_1)
        socket.getOutputStream().apply {
            write(header)
            write(bytes)
            flush()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { listener?.close() }
        listener = null
        job?.cancel()
        job = null
    }

    companion object {
        const val DEFAULT_PORT = 45880

        internal fun dashboardHtml(): String = """
<!doctype html>
<html lang="pt-BR">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<title>Dado Inteligente Dash · Car View</title>
<style>
  :root{--bg:#070f19;--card:#101f2e;--line:#22384c;--tx:#f3f9ff;--mut:#9bb3c8;--ok:#50f2c2;--warn:#ffca72;--crit:#ff7a70;}
  *{box-sizing:border-box;margin:0;padding:0;-webkit-tap-highlight-color:transparent;}
  html,body{height:100%;background:var(--bg);color:var(--tx);font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;overflow:hidden;}
  .wrap{height:100%;display:flex;flex-direction:column;padding:12px;gap:10px;}
  .top{display:flex;align-items:center;justify-content:space-between;gap:8px;min-height:40px;}
  .brand{font-weight:800;font-size:16px;color:var(--ok);letter-spacing:.3px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;}
  .status{font-size:14px;color:var(--mut);white-space:nowrap;overflow:hidden;text-overflow:ellipsis;flex:1;text-align:center;}
  .status.warn{color:var(--warn);font-weight:700;}
  .status.crit{color:var(--crit);font-weight:800;}
  .btn{background:#182f44;color:var(--tx);border:1px solid var(--line);border-radius:10px;padding:8px 12px;font-size:13px;font-weight:600;cursor:pointer;}
  .radar{display:none;background:#3a280e;border:1px solid var(--warn);color:var(--warn);border-radius:12px;padding:8px 14px;font-size:16px;font-weight:700;text-align:center;}
  .radar.over{background:#4b161b;border-color:var(--crit);color:var(--crit);}
  .grid{flex:1;display:grid;grid-template-columns:1.25fr 1fr;gap:10px;min-height:0;}
  @media(max-width:600px){.grid{grid-template-columns:1fr;}}
  .card{background:var(--card);border:1px solid var(--line);border-radius:18px;padding:14px;display:flex;flex-direction:column;justify-content:center;align-items:center;min-height:0;}
  .spd-val{font-size:clamp(56px,15vw,132px);font-weight:900;line-height:.95;font-variant-numeric:tabular-nums;}
  .spd-unit{font-size:20px;color:var(--ok);font-weight:700;margin-top:6px;letter-spacing:.5px;}
  .side{display:flex;flex-direction:column;gap:10px;min-height:0;}
  .rpm-box{background:var(--card);border:1px solid var(--line);border-radius:16px;padding:12px 16px;flex:1;display:flex;flex-direction:column;justify-content:center;gap:8px;}
  .row-lbl{display:flex;justify-content:space-between;align-items:baseline;}
  .lbl{font-size:13px;color:var(--mut);text-transform:uppercase;letter-spacing:.8px;font-weight:600;}
  .val-lg{font-size:clamp(28px,5vw,44px);font-weight:800;font-variant-numeric:tabular-nums;}
  .bar-bg{height:16px;background:#1a2e42;border-radius:99px;overflow:hidden;}
  .bar-fg{height:100%;width:0%;background:linear-gradient(90deg,#50f2c2 0%,#77c5ff 55%,#ffca72 80%,#ff7a70 100%);transition:width .25s ease;}
  .metrics{display:grid;grid-template-columns:1fr 1fr;gap:10px;flex:1;}
  .mcard{background:var(--card);border:1px solid var(--line);border-radius:16px;padding:12px;display:flex;flex-direction:column;justify-content:center;align-items:center;}
  .mcard.warn{border-color:var(--warn);background:#332610;}
  .mcard.crit{border-color:var(--crit);background:#42181c;}
  .eco{background:#103130;border:1px solid #1e5754;border-radius:14px;padding:10px 16px;display:flex;justify-content:space-around;gap:10px;flex-wrap:wrap;font-size:16px;font-weight:700;color:var(--ok);font-variant-numeric:tabular-nums;}
  .eco span small{color:var(--mut);font-weight:600;margin-right:4px;font-size:12px;}
  #gate{position:fixed;inset:0;background:rgba(7,15,25,.97);display:flex;flex-direction:column;align-items:center;justify-content:center;gap:14px;padding:20px;z-index:20;}
  #gate h1{font-size:24px;color:var(--ok);}
  #gate p{color:var(--mut);font-size:15px;text-align:center;}
  #pinDisplay{font-size:38px;letter-spacing:14px;min-height:54px;padding:6px 20px;background:var(--card);border:2px solid var(--line);border-radius:14px;font-weight:800;font-variant-numeric:tabular-nums;}
  .pad{display:grid;grid-template-columns:repeat(3,76px);gap:10px;}
  .pad button{height:58px;border-radius:14px;border:1px solid var(--line);background:#152a3d;color:var(--tx);font-size:24px;font-weight:700;cursor:pointer;}
  .pad button.ok{background:var(--ok);color:#0b241f;}
  #err{color:var(--crit);font-size:14px;min-height:18px;}
</style>
</head>
<body>
<div class="wrap">
  <div class="top">
    <div class="brand">Dado Inteligente Dash</div>
    <div id="status" class="status">Conectando…</div>
    <button id="fsBtn" class="btn" type="button">Tela cheia</button>
  </div>
  <div id="radar" class="radar"></div>
  <div class="grid">
    <div class="card">
      <div id="spd" class="spd-val">—</div>
      <div id="spdSrc" class="spd-unit">km/h</div>
    </div>
    <div class="side">
      <div class="rpm-box">
        <div class="row-lbl"><span class="lbl">Rotação</span><span id="rpm" class="val-lg">— rpm</span></div>
        <div class="bar-bg"><div id="rpmBar" class="bar-fg"></div></div>
      </div>
      <div class="metrics">
        <div id="ectCard" class="mcard">
          <div class="lbl">Motor</div>
          <div id="ect" class="val-lg">— °C</div>
        </div>
        <div id="voltCard" class="mcard">
          <div class="lbl">Tensão</div>
          <div id="volt" class="val-lg">— V</div>
        </div>
      </div>
    </div>
  </div>
  <div class="eco">
    <span><small>AGORA</small><b id="ecoNow">—</b></span>
    <span><small>MÉDIA</small><b id="ecoAvg">—</b></span>
    <span><small>VIAGEM</small><b id="ecoKm">—</b></span>
  </div>
</div>

<div id="gate">
  <h1>Dado Inteligente Dash</h1>
  <p>Digite o PIN de 4 dígitos exibido no celular Galaxy</p>
  <div id="pinDisplay">----</div>
  <div id="err"></div>
  <div class="pad">
    <button type="button" data-k="1">1</button><button type="button" data-k="2">2</button><button type="button" data-k="3">3</button>
    <button type="button" data-k="4">4</button><button type="button" data-k="5">5</button><button type="button" data-k="6">6</button>
    <button type="button" data-k="7">7</button><button type="button" data-k="8">8</button><button type="button" data-k="9">9</button>
    <button type="button" data-k="C">C</button><button type="button" data-k="0">0</button><button type="button" class="ok" data-k="OK">OK</button>
  </div>
</div>

<script>
(function(){
  const qs = new URLSearchParams(location.search);
  let pin = (qs.get('pin') || '').replace(/\D/g,'').slice(0,4);
  let draft = pin;
  let timer = null;
  const gate = document.getElementById('gate');
  const pinDisplay = document.getElementById('pinDisplay');
  const errEl = document.getElementById('err');
  const statusEl = document.getElementById('status');
  const radarEl = document.getElementById('radar');
  const fmt = (n,d) => (n === null || n === undefined || !isFinite(n)) ? '—' : n.toFixed(d).replace('.',',');

  function updateDraft(){
    pinDisplay.textContent = draft.padEnd(4,'-');
  }

  function setFullscreen(){
    if (!document.fullscreenElement && document.documentElement.requestFullscreen) {
      document.documentElement.requestFullscreen().catch(()=>{});
    } else if (document.exitFullscreen) {
      document.exitFullscreen().catch(()=>{});
    }
  }
  document.getElementById('fsBtn').addEventListener('click', setFullscreen);

  async function keepAwake(){
    try { if ('wakeLock' in navigator) await navigator.wakeLock.request('screen'); } catch(e){}
  }
  document.addEventListener('visibilitychange', ()=>{ if (!document.hidden) keepAwake(); });

  function render(s){
    document.getElementById('spd').textContent = s.speedKmh === null || s.speedKmh === undefined ? '—' : String(s.speedKmh);
    document.getElementById('spdSrc').textContent = 'km/h · ' + (s.speedSource || 'ECU');
    document.getElementById('rpm').textContent = s.rpm === null || s.rpm === undefined ? '— rpm' : s.rpm.toLocaleString('pt-BR') + ' rpm';
    document.getElementById('rpmBar').style.width = Math.max(0, Math.min(100, ((s.rpm || 0)/7000)*100)) + '%';
    document.getElementById('ect').textContent = s.coolantC === null || s.coolantC === undefined ? '— °C' : s.coolantC + ' °C';
    const ectCard = document.getElementById('ectCard');
    ectCard.className = 'mcard' + (s.coolantC >= 105 ? ' crit' : (s.coolantC >= 100 ? ' warn' : ''));
    document.getElementById('volt').textContent = fmt(s.voltageV,1) + ' V';
    const voltCard = document.getElementById('voltCard');
    voltCard.className = 'mcard' + (s.voltageV !== null && s.voltageV < 11.8 ? ' crit' : (s.voltageV !== null && s.voltageV < 12.2 ? ' warn' : ''));
    document.getElementById('ecoNow').textContent = s.instantKmL !== null && s.instantKmL !== undefined ? fmt(s.instantKmL,1)+' km/L' : (s.hourlyLh !== null && s.hourlyLh !== undefined ? fmt(s.hourlyLh,1)+' L/h' : '—');
    document.getElementById('ecoAvg').textContent = s.averageKmL !== null && s.averageKmL !== undefined ? fmt(s.averageKmL,1)+' km/L' : '—';
    document.getElementById('ecoKm').textContent = s.tripKm !== null && s.tripKm !== undefined ? fmt(s.tripKm,2)+' km' : '—';
    statusEl.textContent = (s.simulation ? 'SIMULAÇÃO · ' : '') + (s.reason || s.levelLabel || 'Conectado');
    statusEl.className = 'status' + (s.level === 'CRITICAL' ? ' crit' : (s.level === 'ATTENTION' ? ' warn' : ''));
    if (s.radarText) {
      radarEl.style.display = 'block';
      radarEl.textContent = s.radarText;
      radarEl.className = 'radar' + (s.radarOverLimit ? ' over' : '');
    } else {
      radarEl.style.display = 'none';
    }
  }

  async function poll(){
    if (pin.length !== 4) return;
    try {
      const r = await fetch('/api/state?pin=' + encodeURIComponent(pin), {cache:'no-store'});
      if (r.status === 401) {
        errEl.textContent = 'PIN incorreto. Confira o número no Galaxy.';
        gate.style.display = 'flex';
        pin = '';
        draft = '';
        updateDraft();
        return;
      }
      if (!r.ok) throw new Error('HTTP ' + r.status);
      const data = await r.json();
      gate.style.display = 'none';
      errEl.textContent = '';
      render(data);
    } catch(e){
      statusEl.textContent = 'Sem resposta do Galaxy…';
      statusEl.className = 'status warn';
    }
  }

  function start(){
    if (timer) clearInterval(timer);
    keepAwake();
    poll();
    timer = setInterval(poll, 600);
  }

  document.querySelectorAll('.pad button').forEach(btn => {
    btn.addEventListener('click', ()=>{
      const k = btn.getAttribute('data-k');
      if (k === 'C') { draft = ''; updateDraft(); return; }
      if (k === 'OK') {
        if (draft.length === 4) { pin = draft; start(); }
        else errEl.textContent = 'Digite os 4 dígitos do PIN.';
        return;
      }
      if (draft.length < 4) { draft += k; updateDraft(); }
      if (draft.length === 4) { pin = draft; start(); }
    });
  });

  updateDraft();
  if (pin.length === 4) {
    start();
  }
})();
</script>
</body>
</html>
""".trimIndent()
    }
}
