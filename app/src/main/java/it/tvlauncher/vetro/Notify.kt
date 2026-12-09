package it.tvlauncher.vetro

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest

// --- Avvisi di Home Assistant sopra qualsiasi app ---
// HA manda: POST http://<IP_TV>:8766/notify  con  Authorization: Bearer <codice>  e corpo JSON
//   {"title": "Lavatrice", "message": "Ha finito", "duration": 10}
// Vetro mostra una scheda di vetro in alto a destra, sopra Netflix & co., poi sfuma. Non prende i tasti.
// Il codice sta solo sulla TV (impostato via adb: --es notify_token <codice>), mai nel repository.
// Serve il permesso di disegnare sopra le altre app: adb shell appops set it.tvlauncher.vetro SYSTEM_ALERT_WINDOW allow
const val NOTIFY_PORT = 8766

object Notify {
    private var server: Thread? = null
    private val main = Handler(Looper.getMainLooper())

    // ponytail: server nel processo di Vetro, senza servizio in primo piano. Android tiene vivo il processo della home;
    // se un giorno lo chiude, gli avvisi si perdono finché Vetro non riparte. Se succede: foreground service.
    fun start(ctx: Context) {
        if (server != null) return
        val app = ctx.applicationContext
        server = Thread({
            runCatching {
                ServerSocket(NOTIFY_PORT).use { socket ->
                    while (true) runCatching { socket.accept().use { handle(app, it) } }
                }
            }.onFailure { android.util.Log.w("Vetro", "avvisi: porta $NOTIFY_PORT non disponibile: ${it.message}") }
        }, "vetro-avvisi").apply { isDaemon = true; start() }
    }

    private fun handle(app: Context, s: Socket) {
        s.soTimeout = 5000
        val input = s.getInputStream().bufferedReader()
        val request = input.readLine() ?: return
        var length = 0
        var auth = ""
        while (true) {
            val h = input.readLine() ?: break
            if (h.isEmpty()) break
            when {
                h.startsWith("Content-Length:", true) -> length = h.substringAfter(':').trim().toIntOrNull() ?: 0
                h.startsWith("Authorization:", true) -> auth = h.substringAfter(':').trim()
            }
        }
        val out = s.getOutputStream()
        fun reply(code: String, text: String) {
            out.write("HTTP/1.1 $code\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${text.toByteArray().size}\r\nConnection: close\r\n\r\n$text".toByteArray())
            out.flush()
        }
        if (!request.startsWith("POST /notify ")) return reply("404 Not Found", "usa POST /notify")
        val token = Prefs.notifyToken(app)
        // confronto a tempo costante; senza codice impostato non si accetta niente
        if (token.isBlank() || !MessageDigest.isEqual(auth.toByteArray(), "Bearer $token".toByteArray())) return reply("401 Unauthorized", "codice mancante o sbagliato")
        if (length !in 1..4096) return reply("400 Bad Request", "corpo JSON mancante o troppo lungo")
        val buf = CharArray(length)
        var read = 0
        while (read < length) { val n = input.read(buf, read, length - read); if (n < 0) break; read += n }
        val j = runCatching { JSONObject(String(buf, 0, read)) }.getOrNull() ?: return reply("400 Bad Request", "JSON non valido")
        val title = j.optString("title").take(80)
        val message = j.optString("message").take(300)
        if (title.isBlank() && message.isBlank()) return reply("400 Bad Request", "servono title o message")
        val seconds = j.optInt("duration", 10).coerceIn(3, 120)
        if (!Settings.canDrawOverlays(app)) return reply("403 Forbidden", "manca il permesso SYSTEM_ALERT_WINDOW")
        main.post { show(app, title, message, seconds) }
        reply("200 OK", "ok")
    }

    private var current: LinearLayout? = null

    // Scheda in alto a destra con viste Android semplici (Compose in una finestra sopra le altre app chiede più impalcatura)
    private fun show(ctx: Context, title: String, message: String, seconds: Int) {
        val wm = ctx.getSystemService(WindowManager::class.java)
        current?.let { runCatching { wm.removeView(it) } } // un avviso nuovo sostituisce quello sullo schermo
        fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(16))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(0xD9141A1E.toInt()) // vetro scuro: deve leggersi sopra qualsiasi film
                setStroke(dp(1), 0x42FFFFFF)
            }
            if (title.isNotBlank()) addView(TextView(ctx).apply {
                text = title
                setTextColor(0xFFFFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f)
                typeface = Typeface.DEFAULT_BOLD
            })
            if (message.isNotBlank()) addView(TextView(ctx).apply {
                text = message
                setTextColor(0xCCFFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
                setPadding(0, dp(3), 0, 0)
            })
            alpha = 0f
        }
        val params = WindowManager.LayoutParams(
            dp(320), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // non prende il cursore né i tasti: il telecomando continua a comandare l'app sotto
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.END; x = dp(32); y = dp(28) }
        runCatching { wm.addView(card, params) }.onFailure { return }
        current = card
        card.animate().alpha(1f).setDuration(400).start()
        main.postDelayed({
            card.animate().alpha(0f).setDuration(600).withEndAction {
                runCatching { wm.removeView(card) }
                if (current === card) current = null
            }.start()
        }, seconds * 1000L)
    }
}
