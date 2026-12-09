package it.tvlauncher.vetro

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

// Vetro non vede né salva password: il login si fa sulla pagina ufficiale di Home Assistant.
// Qui si salva solo l'indirizzo della dashboard; la sessione la tiene la pagina di HA nella WebView.
object Prefs {
    private fun prefs(c: Context) = c.getSharedPreferences("vetro", Context.MODE_PRIVATE)
    fun haUrl(c: Context) = prefs(c).getString("ha_url", "").orEmpty()
    fun setHaUrl(c: Context, url: String) = prefs(c).edit().putString("ha_url", url.trim()).apply()

    // App preferite della Home: nomi dei pacchetti separati da virgola, nell'ordine di aggiunta
    fun favorites(c: Context) = prefs(c).getString("favorites", "").orEmpty().split(',').filter { it.isNotBlank() }
    fun setFavorites(c: Context, pkgs: List<String>) = prefs(c).edit().putString("favorites", pkgs.joinToString(",")).apply()

    // Ultima app aperta da Vetro, per la card "Riprendi"
    fun lastApp(c: Context) = prefs(c).getString("last_app", null)
    fun setLastApp(c: Context, pkg: String) = prefs(c).edit().putString("last_app", pkg).apply()
}

@Composable
fun CasaPage(ha: HaHolder, exit: () -> Unit) {
    val ctx = LocalContext.current
    var url by remember { mutableStateOf(Prefs.haUrl(ctx)) }
    var tokens by remember { mutableStateOf<String?>(null) } // solo in memoria, usati una volta
    BackHandler(onBack = exit) // la WebView ne registra uno suo, che ha la precedenza
    if (url.isBlank()) {
        QrSetup(
            onUrl = { Prefs.setHaUrl(ctx, it); url = it },
            onConnected = { dashboard, haTokens -> Prefs.setHaUrl(ctx, dashboard); tokens = haTokens; url = dashboard },
        )
    } else {
        HaWebView(url, tokens, ha, exit)
    }
}

// Una sola WebView di Home Assistant per tutta l'app: si prepara in anticipo e resta viva,
// così entrare in Casa non ricarica la plancia (sulla CPU della TV ci vogliono alcuni secondi).
// Se Android chiede memoria mentre Vetro è in background, si libera e si riprepara al ritorno in Home.
class HaHolder(private val context: Context) {
    var exit: () -> Unit = {}
    private var web: WebView? = null
    private var loadedUrl: String? = null
    private var pendingTokens: String? = null
    private val main = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled")
    private fun create() = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true // HA salva qui la sessione
        settings.offscreenPreRaster = true // disegna in anticipo tutta la pagina: scorrimento più fluido
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        // Ponte usato dalla navigazione con le frecce: sinistra dal bordo → barra di Vetro
        addJavascriptInterface(object {
            @JavascriptInterface fun toSidebar() { main.post { exit() } }
        }, "Vetro")
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.message().startsWith("vetro-kiosk")) android.util.Log.i("Vetro", m.message())
                return true
            }
        }
        // Resta dentro la WebView (niente browser esterno) e a ogni pagina mostra solo la plancia
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, loaded: String?) {
                val tk = pendingTokens
                if (tk != null) {
                    // Collegato dal telefono: salvo la sessione dove la salva HA, poi apro la dashboard
                    pendingTokens = null
                    view.evaluateJavascript(
                        "localStorage.setItem('hassTokens', ${JSONObject.quote(tk)});" +
                            "localStorage.setItem('dockedSidebar', '\"always_hidden\"');" +
                            "location.replace(${JSONObject.quote(loadedUrl)});",
                        null,
                    )
                } else {
                    view.evaluateJavascript(KIOSK_JS, null)
                }
            }
        }
    }

    private fun load(url: String, tokens: String?) {
        val w = web ?: create().also { web = it }
        loadedUrl = url
        if (tokens != null) {
            pendingTokens = tokens
            val uri = Uri.parse(url)
            w.loadUrl("${uri.scheme}://${uri.encodedAuthority}/manifest.json") // pagina leggera solo per salvare la sessione
        } else {
            w.loadUrl(url)
        }
    }

    // Prepara la plancia in background (non agganciata allo schermo)
    fun preload(url: String) {
        if (url.isNotBlank() && (web == null || loadedUrl != url)) {
            android.util.Log.i("Vetro", "vetro-kiosk: preparo la plancia in anticipo")
            load(url, null)
        }
    }

    // La WebView da mostrare in Casa: già pronta se preparata prima
    fun view(url: String, tokens: String?): WebView {
        if (tokens != null || web == null || loadedUrl != url) load(url, tokens)
        android.util.Log.i("Vetro", "vetro-kiosk: Casa aperta")
        return web!!.also { (it.parent as? ViewGroup)?.removeView(it) }
    }

    fun back(): Boolean = web?.takeIf { it.canGoBack() }?.let { it.goBack(); true } ?: false

    fun release() {
        web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        web = null
        loadedUrl = null
        pendingTokens = null
    }

    // Stato di casa per la Home, letto dagli stati che la plancia ha già in diretta.
    // ponytail: niente plancia caricata = niente stato; se serve anche senza, usare l'API REST con un token salvato.
    fun house(onResult: (House?) -> Unit) {
        val w = web ?: return onResult(null)
        w.evaluateJavascript(HOUSE_JS) { r -> onResult(runCatching { parseHouse(JSONObject(r)) }.getOrNull()) }
    }

    // Comando a Home Assistant tramite la plancia (scene, pausa/avanti della musica)
    fun call(domain: String, service: String, entityId: String) {
        web?.evaluateJavascript(
            "document.querySelector('home-assistant').hass.callService(${JSONObject.quote(domain)},${JSONObject.quote(service)},{entity_id:${JSONObject.quote(entityId)}})", null,
        )
    }
}

// --- Stato di casa nella Home ---

class Chip(val icon: String?, val text: String, val color: Color = Color.White)
class Playing(val id: String, val title: String, val subtitle: String, val playing: Boolean)
class House(val chips: List<Chip>, val weather: Chip?, val scenes: List<Pair<String, String>>, val playing: Playing?)

const val BULB = "M9 18h6M10 21h4M12 3a6 6 0 0 0-3.5 10.9c.6.4 1 1.1 1 1.8V16h5v-.3c0-.7.4-1.4 1-1.8A6 6 0 0 0 12 3z"
const val SHIELD = "M12 3l8 3v6c0 4.5-3.4 8.3-8 9-4.6-.7-8-4.5-8-9V6z"
const val THERMO = "M14 14.8V5a2 2 0 0 0-4 0v9.8a4 4 0 1 0 4 0z"
const val CLOUD = "M17.5 19H8a5 5 0 1 1 1.2-9.85A6 6 0 0 1 20 11.5 3.75 3.75 0 0 1 17.5 19z"
const val SUN = "M12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"
const val MOON = "M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z"
const val NOTE = "M9 18V5l12-2v13M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0zM21 16a3 3 0 1 1-6 0 3 3 0 0 1 6 0z"
const val PAUSE = "M7 5v14M17 5v14"
const val NEXT = "M5 5l10 7-10 7zM19 5v14"
const val DOOR = "M5 21V4a1 1 0 0 1 1-1h9v18M15 3l4 1.5V21M3 21h18M11.5 12h.01"
// Scene in Home, nell'ordine in cui compaiono: di giorno "Esco di casa" per prima, di sera "Buonanotte"
val DAY_SCENES = listOf("script.esco_di_casa", "script.film")
val NIGHT_SCENES = listOf("script.buonanotte", "script.film")
// Scene in Home: gli script creati con ha/scene-script.yaml (compaiono solo se esistono)
val SCENE_ICONS = mapOf(
    "script.film" to "M4 5h16v14H4zM4 9h16M8 5v4M16 5v4",
    "script.buonanotte" to MOON,
    "script.esco_di_casa" to DOOR,
)

// Le entità si trovano da sole: tutte le luci, il primo meteo, il sensore di temperatura con "soggiorno" nel nome
val HOUSE_JS = """
(function(){
  var el = document.querySelector('home-assistant'), h = el && el.hass;
  if (!h) return null;
  var s = h.states, ids = Object.keys(s);
  var lights = ids.filter(function(i){ return i.indexOf('light.') == 0 && s[i].state == 'on' }).length;
  var w = ids.filter(function(i){ return i.indexOf('weather.') == 0 })[0];
  var t = ids.filter(function(i){ var a = s[i].attributes;
    return i.indexOf('sensor.') == 0 && a.device_class == 'temperature' && /soggiorno/i.test(i + ' ' + (a.friendly_name || '')) })[0];
  var d = s['binary_sensor.porte_e_finestre'];
  // musica: un media_player che suona, o in pausa da meno di 10 minuti
  var m = ids.filter(function(i){ return i.indexOf('media_player.') == 0 && s[i].state == 'playing' })[0] ||
    ids.filter(function(i){ return i.indexOf('media_player.') == 0 && s[i].state == 'paused' &&
      Date.now() - new Date(s[i].last_changed).getTime() < 600000 })[0];
  var ma = m ? s[m].attributes : null;
  return {
    lights: lights,
    doors: d ? d.state : '',
    temp: t ? s[t].state : '',
    weather: w ? s[w].state : '',
    weatherTemp: w && s[w].attributes.temperature != null ? s[w].attributes.temperature : '',
    playing: m ? { id: m, state: s[m].state, title: ma.media_title || '', artist: ma.media_artist || '', name: ma.friendly_name || m } : null,
    scenes: ${SCENE_ICONS.keys.joinToString(",", "[", "]") { "'$it'" }}.filter(function(i){ return s[i] })
      .map(function(i){ return [i, s[i].attributes.friendly_name || i] })
  };
})()
"""

fun parseHouse(j: JSONObject): House {
    fun deg(v: String, decimals: Int) = v.toDoubleOrNull()?.let { String.format(java.util.Locale.ITALIAN, "%.${decimals}f°", it) }
    val lights = j.optInt("lights")
    val chips = mutableListOf(Chip(BULB, when (lights) { 0 -> "Luci spente"; 1 -> "1 luce accesa"; else -> "$lights luci accese" }, Color(0xFFFFD38A)))
    when (j.optString("doors")) {
        "off" -> chips += Chip(SHIELD, "Porte chiuse", Color(0xFF8BE0A4))
        "on" -> chips += Chip(SHIELD, "Qualcosa è aperto", Color(0xFFFF8A7A))
    }
    deg(j.optString("temp"), 1)?.let { chips += Chip(THERMO, "Soggiorno $it", Color(0xFFFFB27A)) }
    val condition = j.optString("weather")
    val weather = deg(j.optString("weatherTemp"), 0)?.let {
        Chip(when (condition) { "sunny" -> SUN; "clear-night" -> MOON; else -> CLOUD }, it)
    }
    val list = j.optJSONArray("scenes")
    val scenes = (0 until (list?.length() ?: 0)).map { list!!.getJSONArray(it).let { a -> a.getString(0) to a.getString(1) } }
    val playing = j.optJSONObject("playing")?.let { p ->
        val title = p.optString("title").ifBlank { "In riproduzione" }
        val sub = listOf(p.optString("artist"), p.optString("name")).filter { it.isNotBlank() }.joinToString(" · ")
        Playing(p.getString("id"), title, sub, p.optString("state") == "playing")
    }
    return House(chips, weather, scenes, playing)
}

// --- Prima configurazione: barra dell'indirizzo + QR per collegarsi dal telefono ---

const val SETUP_PORT = 8765

@Composable
fun QrSetup(onUrl: (String) -> Unit, onConnected: (dashboard: String, tokens: String) -> Unit) {
    val ctx = LocalContext.current
    val token = remember { randomToken() }
    val ip = remember { lanIp() }
    val link = "http://$ip:$SETUP_PORT/?t=$token"
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<String?>(null) }

    DisposableEffect(token) {
        val main = Handler(Looper.getMainLooper())
        val server = runCatching {
            SetupServer(token, "http://$ip:$SETUP_PORT/") { d, t -> main.post { onConnected(d, t) } }.also { it.start() }
        }.onFailure { error = "Non riesco ad aprire la porta $SETUP_PORT: ${it.message}" }.getOrNull()
        val stopDiscovery = discoverHomeAssistant(ctx) { ha -> server?.haBase = ha; main.post { found = ha } }
        onDispose { stopDiscovery(); server?.close() }
    }

    var text by remember { mutableStateOf("http://") }
    var focused by remember { mutableStateOf(false) }
    val fieldShape = RoundedCornerShape(14.dp)
    val save = { if (text.startsWith("http://") || text.startsWith("https://")) onUrl(text.trim()) }

    Column(
        Modifier.width(640.dp).glass(RoundedCornerShape(24.dp)).padding(26.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Collega Home Assistant", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("Indirizzo della dashboard, ad esempio http://192.168.1.x:8123/dashboard-tv/0", fontSize = 14.sp, color = Dim)
        // Barra di inserimento dell'indirizzo, scritto con la tastiera della TV
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 17.sp),
                cursorBrush = SolidColor(Color.White),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { focused = it.isFocused }
                    .glass(fieldShape)
                    .border(2.dp, if (focused) Color.White else Color.Transparent, fieldShape)
                    .padding(13.dp),
            )
            GlassTile(onClick = save, shape = CircleShape) {
                Text("Salva", Modifier.padding(horizontal = 20.dp, vertical = 10.dp), fontWeight = FontWeight.SemiBold)
            }
        }
        // Sotto la barra: il QR per fare tutto dal telefono
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            QrCode(link, Modifier.size(150.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Oppure dal telefono", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("Inquadra il QR, accedi a Home Assistant e scegli la dashboard: si apre qui, con l'accesso già fatto.", fontSize = 14.sp, color = Dim)
                Text(
                    error ?: found?.let { "Home Assistant trovato: $it" } ?: "Cerco Home Assistant in rete…",
                    fontSize = 12.sp, color = if (error != null) Color(0xFFFFB4A8) else Dim,
                )
            }
        }
    }
}

@Composable
fun QrCode(text: String, modifier: Modifier) {
    val matrix = remember(text) {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
    }
    Canvas(modifier.clip(RoundedCornerShape(12.dp)).background(Color.White)) {
        val cell = size.width / matrix.width
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

fun randomToken(): String {
    val chars = "abcdefghjkmnpqrstuvwxyz23456789"
    val rnd = SecureRandom()
    return (1..8).map { chars[rnd.nextInt(chars.length)] }.joinToString("")
}

// Primo indirizzo IPv4 di casa (Wi-Fi o cavo)
fun lanIp(): String = NetworkInterface.getNetworkInterfaces().toList()
    .flatMap { it.inetAddresses.toList() }
    .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
    ?.hostAddress ?: "IP-della-TV"

// Cerca Home Assistant in rete come fa l'app ufficiale (servizio mDNS _home-assistant._tcp)
fun discoverHomeAssistant(ctx: Context, onFound: (String) -> Unit): () -> Unit {
    val nsd = ctx.getSystemService(NsdManager::class.java) ?: return {}
    val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) {
            @Suppress("DEPRECATION")
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onServiceResolved(r: NsdServiceInfo) {
                    // HA annuncia il suo indirizzo interno; se manca o è un nome .local uso l'IPv4.
                    // Gli IPv6 "fe80::" non sono raggiungibili dal telefono: scartati.
                    val announced = listOf("internal_url", "base_url")
                        .mapNotNull { r.attributes[it]?.let(::String)?.trimEnd('/') }
                        .firstOrNull { it.startsWith("http") && ".local" !in it }
                    val ipv4 = (r.host as? Inet4Address)?.hostAddress?.let { "http://$it:${r.port}" }
                    (announced ?: ipv4)?.let(onFound)
                }
                override fun onResolveFailed(i: NsdServiceInfo, code: Int) {}
            })
        }
        override fun onDiscoveryStarted(type: String) {}
        override fun onDiscoveryStopped(type: String) {}
        override fun onServiceLost(info: NsdServiceInfo) {}
        override fun onStartDiscoveryFailed(type: String, code: Int) {}
        override fun onStopDiscoveryFailed(type: String, code: Int) {}
    }
    runCatching { nsd.discoverServices("_home-assistant._tcp", NsdManager.PROTOCOL_DNS_SD, listener) }
    return { runCatching { nsd.stopServiceDiscovery(listener) } }
}

// --- Il server della TV per il telefono ---
// Passi: /  →  /login (rimanda al login ufficiale di HA)  →  /auth_callback (HA torna qui con un codice)
// → elenco dashboard  →  /choose (la TV apre quella scelta).
// Acceso solo mentre è visibile la schermata di configurazione; ogni passo richiede il codice del QR.
// ponytail: server HTTP minimo, una richiesta alla volta. Basta per un telefono.
class SetupServer(
    private val token: String,
    private val clientId: String, // per HA la TV è un "client" identificato dal suo indirizzo
    private val onConnected: (dashboard: String, tokens: String) -> Unit,
) : Thread("vetro-setup") {
    @Volatile var haBase: String? = null
    private var haTokens: JSONObject? = null
    private var dashboards: List<Pair<String, String>> = emptyList()
    private val socket = ServerSocket(SETUP_PORT)
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()

    fun close() = runCatching { socket.close() }

    override fun run() {
        while (!socket.isClosed) {
            runCatching { socket.accept().use { handle(it) } }
        }
    }

    private fun handle(s: Socket) {
        s.soTimeout = 5000
        val input = s.getInputStream().bufferedReader()
        val request = input.readLine() ?: return
        var length = 0
        while (true) {
            val header = input.readLine() ?: break
            if (header.isEmpty()) break
            if (header.startsWith("Content-Length:", ignoreCase = true)) length = header.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        val method = request.substringBefore(' ')
        val target = request.split(' ').getOrElse(1) { "/" }
        val path = target.substringBefore('?')
        val body = if (method == "POST" && length in 1..4096) {
            val buf = CharArray(length)
            var read = 0
            while (read < length) { val n = input.read(buf, read, length - read); if (n < 0) break; read += n }
            String(buf, 0, read)
        } else ""
        val params = parseForm(target.substringAfter('?', "")) + parseForm(body)
        val out = s.getOutputStream()

        // HA rimanda il codice con "state" = codice del QR
        val ok = params["t"] == token || (path == "/auth_callback" && params["state"] == token)
        if (!ok) return reply(out, page("Codice non valido", "<p>Inquadra di nuovo il QR che vedi sulla TV.</p>"))

        when (path) {
            "/login" -> {
                val ha = params["ha"].orEmpty().trim().trimEnd('/')
                if (!ha.startsWith("http://") && !ha.startsWith("https://")) return reply(out, start("L'indirizzo deve iniziare con http:// o https://"))
                haBase = ha
                val auth = "$ha/auth/authorize?response_type=code" +
                    "&client_id=${enc(clientId)}&redirect_uri=${enc(clientId + "auth_callback")}&state=$token"
                redirect(out, auth)
            }
            "/auth_callback" -> {
                val ha = haBase ?: return reply(out, start(null))
                val code = params["code"] ?: return reply(out, start("Accesso annullato."))
                val result = runCatching {
                    haTokens = exchangeCode(ha, code)
                    dashboards = listOf("lovelace" to "Panoramica") + fetchDashboards(ha, haTokens!!.getString("access_token"))
                }
                if (result.isFailure) return reply(out, start("Home Assistant non ha accettato l'accesso: ${esc(result.exceptionOrNull()?.message ?: "")}"))
                reply(out, choose())
            }
            "/choose" -> {
                val ha = haBase
                val tk = haTokens
                val dash = params["d"]
                if (ha == null || tk == null || dashboards.none { it.first == dash }) return reply(out, start(null))
                onConnected("$ha/$dash", sessionJson(ha, tk))
                reply(out, page("Fatto!", "<p>La dashboard si sta aprendo sulla TV. Puoi chiudere questa pagina.</p>"))
            }
            else -> reply(out, start(null))
        }
    }

    private fun exchangeCode(ha: String, code: String): JSONObject {
        val form = FormBody.Builder().add("grant_type", "authorization_code").add("code", code).add("client_id", clientId).build()
        http.newCall(Request.Builder().url("$ha/auth/token").post(form).build()).execute().use { r ->
            check(r.isSuccessful) { "errore ${r.code}" }
            return JSONObject(r.body!!.string())
        }
    }

    // Elenco delle dashboard con l'API websocket di HA (non esiste un equivalente REST)
    private fun fetchDashboards(ha: String, accessToken: String): List<Pair<String, String>> {
        val messages = LinkedBlockingQueue<String>()
        val ws = http.newWebSocket(
            Request.Builder().url(ha.replaceFirst("http", "ws") + "/api/websocket").build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) { messages.put(text) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { messages.put("""{"type":"failure"}""") }
            },
        )
        try {
            fun next() = JSONObject(messages.poll(10, TimeUnit.SECONDS) ?: error("nessuna risposta"))
            next() // auth_required
            ws.send(JSONObject().put("type", "auth").put("access_token", accessToken).toString())
            check(next().optString("type") == "auth_ok") { "accesso rifiutato" }
            ws.send("""{"id":1,"type":"lovelace/dashboards/list"}""")
            val list = next().getJSONArray("result")
            return (0 until list.length()).map { list.getJSONObject(it) }
                .map { it.getString("url_path") to it.optString("title", it.getString("url_path")) }
        } finally {
            ws.close(1000, null)
        }
    }

    // Formato in cui il frontend di HA tiene la sessione (localStorage "hassTokens")
    private fun sessionJson(ha: String, tk: JSONObject) = JSONObject()
        .put("hassUrl", ha)
        .put("clientId", clientId)
        .put("access_token", tk.getString("access_token"))
        .put("refresh_token", tk.getString("refresh_token"))
        .put("token_type", "Bearer")
        .put("expires_in", tk.getInt("expires_in"))
        .put("expires", System.currentTimeMillis() + tk.getInt("expires_in") * 1000L)
        .toString()

    private fun start(error: String?): String {
        val ha = haBase
        val intro = if (ha != null) "<p>Ho trovato Home Assistant in rete. Accedi con il tuo account: la password la scrivi sulla pagina di Home Assistant, Vetro non la vede.</p>"
        else "<p>Non ho trovato Home Assistant da solo: scrivi il suo indirizzo, poi accedi con il tuo account.</p>"
        return page(
            "Collega Home Assistant",
            """$intro
            <form method="get" action="/login">
              <input type="hidden" name="t" value="$token">
              <input type="url" name="ha" value="${esc(ha ?: "")}" placeholder="http://192.168.1.x:8123" required>
              ${if (error != null) "<p class=\"err\">$error</p>" else ""}
              <button>Accedi a Home Assistant</button>
            </form>""",
        )
    }

    private fun choose() = page(
        "Scegli la dashboard",
        "<p>Tocca quella da vedere sulla TV.</p>" + dashboards.joinToString("") { (path, title) ->
            """<form method="post" action="/choose"><input type="hidden" name="t" value="$token">
            <input type="hidden" name="d" value="${esc(path)}"><button class="dash">${esc(title)}</button></form>"""
        },
    )

    private fun reply(out: java.io.OutputStream, html: String) {
        val bytes = html.toByteArray()
        out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(bytes)
        out.flush()
    }

    private fun redirect(out: java.io.OutputStream, location: String) {
        out.write("HTTP/1.1 302 Found\r\nLocation: $location\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        out.flush()
    }

    private fun parseForm(s: String) = s.split('&').filter { '=' in it }.associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun page(title: String, content: String) = """<!doctype html><html lang="it"><head>
        <meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
        <title>Vetro · $title</title><style>
        body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;font-family:system-ui,sans-serif;
             color:#fff;background:#0d1214 radial-gradient(circle at 40% 0%,#1aa59a88,transparent 60%)}
        main{width:min(440px,calc(100% - 32px));padding:24px;border-radius:24px;background:rgba(255,255,255,.11);border:1px solid rgba(255,255,255,.26)}
        h1{margin:0 0 8px;font-size:24px} p{color:rgba(255,255,255,.85);line-height:1.4}
        input[type=url]{width:100%;box-sizing:border-box;padding:14px;border-radius:14px;border:1px solid rgba(255,255,255,.4);
             background:rgba(0,0,0,.25);color:#fff;font-size:16px}
        button{margin-top:14px;width:100%;padding:14px;border:0;border-radius:999px;background:#fff;color:#0d1214;font-size:17px;font-weight:600}
        .dash{margin-top:10px;background:rgba(255,255,255,.14);color:#fff;border:1px solid rgba(255,255,255,.3);text-align:left;border-radius:16px}
        .err{color:#ffb4a8}
        </style></head><body><main><h1>$title</h1>$content</main></body></html>"""
}

// Solo la plancia, come un kiosk:
// - barra laterale: impostazione ufficiale di HA "nascondi sempre la barra laterale" (per dispositivo, in localStorage)
// - intestazione (titolo, menu, modifica): uno stile dentro la plancia (hui-root), riapplicato se HA ridisegna.
// ponytail: dipende dalla struttura interna del frontend di HA; se un aggiornamento la cambia ricompare
// l'intestazione (niente si rompe). Alternativa robusta: kiosk-mode da HACS.
val KIOSK_JS = """(function(){
  try {
    if (localStorage.getItem('dockedSidebar') !== '"always_hidden"') {
      localStorage.setItem('dockedSidebar', '"always_hidden"'); location.reload(); return;
    }
  } catch (e) {}
  if (window.__vetroKiosk) return;
  window.__vetroKiosk = setInterval(function(){
    try {
      var main = document.querySelector('home-assistant').shadowRoot.querySelector('home-assistant-main').shadowRoot;
      var panel = main.querySelector('ha-panel-lovelace');
      var root = panel && panel.shadowRoot && panel.shadowRoot.querySelector('hui-root');
      var sr = root && root.shadowRoot;
      if (sr && !sr.querySelector('#vetro-kiosk')) {
        var st = document.createElement('style');
        st.id = 'vetro-kiosk';
        st.textContent = '.header{display:none!important} :host{--header-height:0px!important}';
        sr.appendChild(st);
        console.log('vetro-kiosk: intestazione nascosta');
      }
    } catch (e) {}
  }, 1000);
  console.log('vetro-kiosk: attivo, barra laterale nascosta');
})();""" + NAV_JS

// Frecce del telecomando come su un'app TV: si salta al pulsante più vicino in quella direzione
// (cercando anche dentro i componenti di HA), con un bordo bianco e lo scorrimento solo se serve.
// Sinistra senza niente a sinistra: torna alla barra di Vetro. Su/giù senza niente: scorre come prima.
// L'elenco dei pulsanti si ricalcola in background ogni 3 s (esplorare tutta la plancia è lento
// sulla CPU della TV); a ogni tasto restano solo i confronti tra i pulsanti già trovati.
const val NAV_JS = """(function(){
  if (window.__vetroNav) return;
  window.__vetroNav = true;
  var SEL = 'a[href],button,input,select,textarea,[tabindex]:not([tabindex="-1"]),[role="button"],[role="switch"],[role="checkbox"],[role="slider"],.cursor-pointer,[role="link"]';
  function viewRoot() {
    try {
      var main = document.querySelector('home-assistant').shadowRoot.querySelector('home-assistant-main').shadowRoot;
      return main.querySelector('ha-panel-lovelace').shadowRoot.querySelector('hui-root').shadowRoot;
    } catch (e) { return document.querySelector('home-assistant') ? null : document; }
  }
  function collect(root, out) {
    var all = root.querySelectorAll('*');
    for (var i = 0; i < all.length; i++) {
      var el = all[i];
      if (el.matches(SEL) && !el.disabled) out.push(el);
      if (el.shadowRoot) collect(el.shadowRoot, out);
    }
    return out;
  }
  var cache = [], logged = false;
  function refresh() {
    var root = viewRoot();
    if (!root) return;
    var t = performance.now();
    cache = collect(root, []);
    if (!logged) { logged = true; console.log('vetro-kiosk: esplorazione plancia ' + Math.round(performance.now() - t) + ' ms'); }
  }
  setInterval(function () { if (!document.hidden) refresh(); }, 3000);
  function visible() {
    if (!cache.length || cache.some(function (el) { return !el.isConnected; })) refresh();
    return cache.filter(function (el) {
      var r = el.getBoundingClientRect();
      return r.width > 4 && r.height > 4;
    });
  }
  function active() {
    var a = document.activeElement;
    while (a && a.shadowRoot && a.shadowRoot.activeElement) a = a.shadowRoot.activeElement;
    return a;
  }
  var last = null;
  function mark(el) {
    if (last) { last.style.outline = ''; last.style.outlineOffset = ''; }
    el.style.outline = '3px solid #fff';
    el.style.outlineOffset = '2px';
    last = el;
  }
  window.addEventListener('keydown', function (e) {
    // OK su una locandina (div role=link): se ha già il suo link lo segue, altrimenti la apre (compare il link) e poi lo segue.
    // Altri riquadri cliccabili che non sono veri pulsanti (cursor-pointer): clic diretto.
    if (e.key === 'Enter') {
      var f = active();
      if (f && !f.matches('a,button,input,select,textarea')) {
        if (f.matches('[role="link"]')) {
          e.preventDefault();
          var go = function () { var a = f.querySelector('a[href]'); if (a) a.click(); return !!a; };
          if (!go()) setTimeout(function () { if (!go()) { f.click(); setTimeout(go, 250); } }, 150);
        } else if (f.matches('.cursor-pointer')) { e.preventDefault(); f.click(); }
      }
      return;
    }
    var dir = { ArrowUp: [0, -1], ArrowDown: [0, 1], ArrowLeft: [-1, 0], ArrowRight: [1, 0] }[e.key];
    if (!dir) return;
    var t0 = performance.now();
    var items = visible();
    if (!items.length) return;
    var cur = active();
    var best = null, bestScore = 1e9;
    if (items.indexOf(cur) < 0) {
      // Primo tasto: il pulsante più in alto a sinistra
      items.forEach(function (el) {
        var r = el.getBoundingClientRect();
        var s = r.top * 2 + r.left;
        if (s < bestScore) { bestScore = s; best = el; }
      });
    } else {
      var c = cur.getBoundingClientRect(), cx = c.left + c.width / 2, cy = c.top + c.height / 2;
      items.forEach(function (el) {
        if (el === cur || el.contains(cur) || cur.contains(el)) return;
        var r = el.getBoundingClientRect();
        var dx = r.left + r.width / 2 - cx, dy = r.top + r.height / 2 - cy;
        var along = dx * dir[0] + dy * dir[1];
        if (along <= 4) return;
        var across = Math.abs(dir[0] ? dy : dx);
        var s = along + across * 2;
        if (s < bestScore) { bestScore = s; best = el; }
      });
    }
    if (best) {
      e.preventDefault(); e.stopPropagation();
      if (best.tabIndex < 0 && !best.hasAttribute('tabindex')) best.setAttribute('tabindex', '-1'); // i div cliccabili non prendono il focus senza
      best.focus({ preventScroll: true });
      mark(best);
      // Scorre solo se il pulsante è fuori schermo, e subito (l'animazione sulla TV si sente)
      var b = best.getBoundingClientRect();
      if (b.top < 0 || b.bottom > window.innerHeight || b.left < 0 || b.right > window.innerWidth) best.scrollIntoView({ block: 'nearest', inline: 'nearest' });
      var calc = Math.round(performance.now() - t0), wait = Math.round(t0 - e.timeStamp);
      // Misura: attesa del tasto, calcolo, e tempo fino al fotogramma disegnato
      requestAnimationFrame(function () { requestAnimationFrame(function () {
        console.log('vetro-kiosk: freccia ' + e.key + ' attesa ' + wait + ' ms, calcolo ' + calc + ' ms, disegno ' + Math.round(performance.now() - t0) + ' ms');
      }); });
    } else if (e.key === 'ArrowLeft' && window.Vetro) {
      e.preventDefault();
      window.Vetro.toSidebar();
    }
  }, true);
})();"""

@Composable
fun HaWebView(url: String, tokens: String?, ha: HaHolder, exit: () -> Unit) {
    ha.exit = exit
    // Indietro: prima naviga all'indietro dentro HA, poi torna alla barra laterale
    BackHandler { if (!ha.back()) exit() }
    // La WebView non viene distrutta all'uscita: resta pronta per il prossimo ingresso
    AndroidView(
        factory = { ha.view(url, tokens) },
        onRelease = { CookieManager.getInstance().flush() },
        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp)),
    )
}

// Seerr (richieste film/serie) in una WebView, con la stessa navigazione a frecce di Casa.
// ponytail: indirizzo fisso (LAN); sessione e login li tiene la pagina di Seerr. Se serve, metterlo nelle Prefs.
const val SEERR_URL = "http://192.168.1.118:5055"

// Pulsante "Cerca a voce" dentro la pagina di Seerr (è un button: lo raggiungono le frecce come gli altri)
const val VOICE_JS = """(function(){
  if (document.getElementById('vetro-mic') || !window.Vetro || !window.Vetro.voice) return;
  var b = document.createElement('button');
  b.id = 'vetro-mic';
  b.innerHTML = '<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" style="margin-right:8px;flex:none"><path d="M12 14a3 3 0 0 0 3-3V6a3 3 0 0 0-6 0v5a3 3 0 0 0 3 3zM6 11a6 6 0 0 0 12 0M12 17v4"/></svg>Cerca a voce';
  b.style.cssText = 'position:fixed;left:24px;bottom:24px;display:flex;align-items:center;z-index:99999;padding:12px 20px;border-radius:999px;border:1px solid rgba(255,255,255,.4);background:#4f46e5;color:#fff;font:600 18px sans-serif;white-space:nowrap';
  b.onclick = function () { window.Vetro.voice(); };
  document.body.appendChild(b);
})();"""

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SeerrPage(exit: () -> Unit) {
    val ctx = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }
    var recognizer by remember { mutableStateOf<android.speech.SpeechRecognizer?>(null) }
    val web = remember {
        WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            setBackgroundColor(android.graphics.Color.BLACK)
            addJavascriptInterface(object {
                @JavascriptInterface fun toSidebar() { post { exit() } }
                @JavascriptInterface fun voice() { main.post { listen(ctx, { recognizer }, { recognizer = it }, this@apply) } }
            }, "Vetro")
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean { if (m.message().startsWith("vetro-")) android.util.Log.i("Vetro", m.message()); return true }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    view.evaluateJavascript(NAV_JS, null)
                    view.evaluateJavascript(VOICE_JS, null)
                }
            }
            loadUrl(SEERR_URL)
        }
    }
    DisposableEffect(Unit) { onDispose { recognizer?.destroy(); CookieManager.getInstance().flush(); web.destroy() } }
    BackHandler { if (web.canGoBack()) web.goBack() else exit() }
    AndroidView(factory = { web }, modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp)))
}

// Ricerca a voce: SpeechRecognizer (su Google TV lo fornisce il servizio di ricerca di Google); il testo diventa /search?query=
// ponytail: una sola frase per volta, lingua italiana; il microfono è quello del telecomando collegato alla TV.
fun listen(ctx: Context, get: () -> android.speech.SpeechRecognizer?, set: (android.speech.SpeechRecognizer) -> Unit, web: WebView) {
    val act = ctx as? android.app.Activity ?: return
    if (act.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
        act.requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 1)
        android.widget.Toast.makeText(ctx, "Consenti il microfono, poi premi di nuovo Cerca a voce", android.widget.Toast.LENGTH_LONG).show()
        return
    }
    if (!android.speech.SpeechRecognizer.isRecognitionAvailable(ctx)) {
        android.widget.Toast.makeText(ctx, "Riconoscimento vocale non disponibile su questa TV", android.widget.Toast.LENGTH_LONG).show()
        return
    }
    val sr = get() ?: android.speech.SpeechRecognizer.createSpeechRecognizer(ctx).also(set)
    sr.setRecognitionListener(object : android.speech.RecognitionListener {
        override fun onReadyForSpeech(p: android.os.Bundle?) { android.widget.Toast.makeText(ctx, "Parla ora…", android.widget.Toast.LENGTH_SHORT).show() }
        override fun onResults(r: android.os.Bundle?) {
            val text = r?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (text.isNullOrBlank()) return
            android.widget.Toast.makeText(ctx, "Cerco: $text", android.widget.Toast.LENGTH_SHORT).show()
            web.loadUrl("$SEERR_URL/search?query=" + Uri.encode(text))
        }
        override fun onError(e: Int) { android.widget.Toast.makeText(ctx, "Non ho capito (errore $e), riprova", android.widget.Toast.LENGTH_SHORT).show() }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(v: Float) {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(b: android.os.Bundle?) {}
        override fun onEvent(t: Int, b: android.os.Bundle?) {}
    })
    sr.startListening(android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "it-IT")
    })
}
