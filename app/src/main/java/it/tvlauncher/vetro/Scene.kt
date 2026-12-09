package it.tvlauncher.vetro

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.sin

// --- Scene della Home: foto, orologio "di vetro", scenario ritagliato davanti all'orologio ---
// Idea e immagini da Couch TV (github.com/Seagey/couch-tv): le 5 scene sono generate per quel progetto
// e libere da usare; il font Antonio è SIL OFL (vedi third-party/ nella cartella del progetto).
// Misure in dp per lo schermo della TV (960×540): quelle di Couch TV divise per 2.
class Scene(
    val name: String,
    val top: Int,                 // dove inizia la cima delle cifre, dall'alto (misurato su Couch TV sulla TV TCL)
    val size: Int,                // altezza del carattere
    val left: Int? = null,        // null = centrato
    val fillDim: Float = 1f,      // luminosità del vetro dentro le cifre
    val fillAlpha: Float = 0.92f,
    val rim: Color = Color.White.copy(alpha = 0.55f),
    val shade: Brush? = null,     // velatura sopra la foto
    val cutout: Boolean = true,   // c'è lo scenario ritagliato da mettere davanti alle cifre
)

val SCENES = listOf(
    Scene("night", top = 120, size = 200, fillDim = 1.15f, fillAlpha = 0.9f, rim = Color(0x80FFD7E1)),
    Scene("golden", top = 105, size = 195),
    Scene(
        "water", top = 118, size = 210, cutout = false,
        shade = Brush.verticalGradient(0f to Color(0x6B000C18), 0.4f to Color(0x1F000C18), 0.52f to Color.Transparent, 1f to Color(0x80001428)),
    ),
    Scene("fog", top = 122, size = 235, left = 120, fillDim = 0.46f, fillAlpha = 0.8f, rim = Color.White.copy(alpha = 0.6f)),
    Scene("dawn", top = 125, size = 200, shade = Brush.verticalGradient(0f to Color(0x6B321C0C), 0.55f to Color.Transparent)),
)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val Antonio = FontFamily(Font(R.font.antonio, FontWeight.Light, variationSettings = FontVariation.Settings(FontVariation.weight(300))))

class SceneImages(val scene: Scene, val photo: ImageBitmap, val glass: ImageBitmap, val cutout: ImageBitmap?)

// ponytail: foto e vetro in RGB_565 (2 byte a punto), il ritaglio con trasparenza a 4: ~13 MB a scena, 26 durante il cambio.
fun loadScene(ctx: Context, s: Scene): SceneImages {
    fun read(file: String, cfg: Bitmap.Config) = ctx.assets.open("scenes/$file").use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPreferredConfig = cfg })!!.asImageBitmap()
    }
    return SceneImages(
        s,
        read("scene-${s.name}.jpg", Bitmap.Config.RGB_565),
        read("scene-${s.name}-glass.jpg", Bitmap.Config.RGB_565),
        if (s.cutout) read("scene-${s.name}-fg.webp", Bitmap.Config.ARGB_8888) else null,
    )
}

// Scena a tutto schermo. visible = false (Vetro dietro un'app) libera le immagini.
@Composable
fun SceneBackdrop(scene: Scene, time: String, night: Boolean, weather: String?, visible: Boolean, shade: Float = 1f) {
    val ctx = LocalContext.current
    val images by produceState<SceneImages?>(null, scene, visible) {
        value = if (visible) withContext(Dispatchers.IO) { runCatching { loadScene(ctx, scene) }.getOrNull() } else null
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // La scena ferma si disegna una volta in un'immagine (Offscreen) e si ridisegna solo quando cambia
        // (minuto, scena): così pioggia e neve muovono solo le gocce, non 5 strati a tutto schermo per fotogramma.
        Box(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
            Crossfade(images, animationSpec = tween(1600), label = "scena") { img ->
                if (img != null) SceneLayers(img, time)
            }
            // Dopo le 21 tutto un po' più scuro, come Couch TV
            if (night) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)))
            // In basso più scuro, per leggere le schede e le app
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.6f * shade))))
        }
        WeatherFx(weather)
    }
}

@Composable
fun SceneLayers(img: SceneImages, time: String) {
    val s = img.scene
    Box(Modifier.fillMaxSize()) {
        Image(img.photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        s.shade?.let { Box(Modifier.fillMaxSize().background(it)) }
        // Cifre riempite con la copia sfocata della scena (il "vetro"): testo bianco, poi la foto solo dove c'è testo
        val dim = remember(s) { ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(s.fillDim, s.fillDim, s.fillDim, 1f) }) }
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    drawImage(img.glass, dstSize = IntSize(size.width.toInt(), size.height.toInt()), alpha = s.fillAlpha, colorFilter = dim, blendMode = BlendMode.SrcIn)
                },
        ) { ClockText(time, s, Color.White) }
        ClockText(time, s, s.rim, stroke = true)
        img.cutout?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

@Composable
fun ClockText(time: String, s: Scene, color: Color, stroke: Boolean = false) {
    val fontSize = with(LocalDensity.current) { s.size.dp.toSp() } // in dp: non cambia con la dimensione testo della TV
    val top = (s.top - s.size * 0.29f).coerceAtLeast(0f).dp // le cifre iniziano ~0,29 em sotto il bordo del testo (misurato)
    Box(Modifier.fillMaxSize()) {
        Text(
            time,
            color = color,
            style = TextStyle(
                fontFamily = Antonio,
                fontSize = fontSize,
                lineHeight = 0.82.em,
                letterSpacing = (-0.02).em,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
                drawStyle = if (stroke) Stroke(width = 2f) else null,
            ),
            maxLines = 1,
            softWrap = false,
            modifier = if (s.left != null) Modifier.align(Alignment.TopStart).padding(start = s.left.dp, top = top)
            else Modifier.align(Alignment.TopCenter).padding(top = top),
        )
    }
}

// --- Meteo sullo schermo: pioggia o neve quando fuori piove o nevica (stato del meteo di Home Assistant) ---
val RAIN = setOf("rainy", "pouring", "lightning-rainy", "snowy-rainy")

@Composable
fun WeatherFx(condition: String?) {
    val rain = condition in RAIN
    if (!rain && condition != "snowy") return
    val heavy = condition == "pouring"
    val count = if (rain) (if (heavy) 110 else 70) else 60
    // x, punto di partenza, velocità, lunghezza/raggio: fissi per ogni goccia, cambia solo il tempo
    val drops = remember(count) { val r = java.util.Random(7); List(count) { FloatArray(4) { r.nextFloat() } } }
    val t by rememberInfiniteTransition(label = "meteo").animateFloat(
        0f, 1000f, infiniteRepeatable(tween(1_000_000, easing = LinearEasing)), label = "secondi",
    )
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drops.forEach { d ->
            if (rain) {
                val len = h * (0.04f + d[3] * 0.05f)
                val y = ((d[1] + t * (1.3f + d[2] * 0.9f)) % 1f) * (h + len) - len
                val x = d[0] * (w + 80f)
                drawLine(Color.White.copy(alpha = 0.18f + d[3] * 0.2f), Offset(x, y), Offset(x - len * 0.18f, y + len), strokeWidth = 1.6f)
            } else {
                val r = 2f + d[3] * 3.5f
                val y = ((d[1] + t * (0.05f + d[2] * 0.06f)) % 1f) * (h + 2 * r) - r
                val x = d[0] * w + sin(t * (0.6f + d[2]) + d[1] * 6.28f) * 18f
                drawCircle(Color.White.copy(alpha = 0.45f + d[3] * 0.35f), r, Offset(x, y))
            }
        }
    }
}

// --- Continua a guardare: la lista "Watch Next" di Android TV (Netflix, Moonfin, YouTube, ...) ---
// Serve il permesso READ_TV_LISTINGS (lo chiede Vetro al primo avvio, oppure: adb shell pm grant it.tvlauncher.vetro android.permission.READ_TV_LISTINGS)
const val READ_TV = "android.permission.READ_TV_LISTINGS"
val WATCH_NEXT_URI: Uri = Uri.parse("content://android.media.tv/watch_next_program")
const val PER_APP = 4

class WatchItem(val pkg: String, val title: String, val subtitle: String, val art: String?, val link: String?, val progress: Float?, val at: Long)

object WatchNext {
    var items by mutableStateOf<List<WatchItem>>(emptyList())

    fun refresh(ctx: Context) = Thread {
        val list = runCatching { read(ctx) }.getOrElse { emptyList() }
        Handler(Looper.getMainLooper()).post { items = list }
    }.start()

    fun read(ctx: Context): List<WatchItem> {
        if (ctx.checkSelfPermission(READ_TV) != android.content.pm.PackageManager.PERMISSION_GRANTED) return emptyList()
        val cols = arrayOf(
            "package_name", "title", "episode_title", "season_display_number", "episode_display_number",
            "poster_art_uri", "thumbnail_uri", "intent_uri", "last_playback_position_millis", "duration_millis", "last_engagement_time_utc_millis",
        )
        val out = ArrayList<WatchItem>()
        val perApp = HashMap<String, Int>()
        val seen = HashSet<String>()
        ctx.contentResolver.query(WATCH_NEXT_URI, cols, null, null, "last_engagement_time_utc_millis DESC")?.use { c ->
            while (c.moveToNext() && out.size < 12) {
                val pkg = c.getString(0) ?: continue
                // Stesso episodio da due app (Jellyfin e Moonfin sullo stesso server): resta solo il più recente
                val key = c.getString(1).orEmpty() + "|" + c.getString(3) + "|" + c.getString(4)
                if (!seen.add(key)) continue
                val n = (perApp[pkg] ?: 0) + 1
                if (n > PER_APP) continue
                perApp[pkg] = n
                val season = c.getString(3).orEmpty()
                val episode = c.getString(4).orEmpty()
                val sub = listOf(
                    if (season.isNotBlank() && episode.isNotBlank()) "S$season E$episode" else "",
                    c.getString(2).orEmpty(),
                ).filter { it.isNotBlank() }.joinToString(" · ")
                val pos = c.getLong(8)
                val dur = c.getLong(9)
                out += WatchItem(
                    pkg = pkg,
                    title = c.getString(1).orEmpty(),
                    subtitle = sub,
                    art = c.getString(6)?.takeIf { it.isNotBlank() } ?: c.getString(5)?.takeIf { it.isNotBlank() },
                    link = c.getString(7),
                    progress = if (pos > 0 && dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else null,
                    at = c.getLong(10),
                )
            }
        }
        android.util.Log.i("Vetro", "watch next: " + out.groupingBy { it.pkg }.eachCount())
        return out
    }

    // Apre il programma nell'app che lo ha messo in lista (mai in un'altra); se non si può, apre l'app
    fun open(ctx: Context, item: WatchItem) {
        val ok = item.link?.let { raw ->
            runCatching {
                val i = Intent.parseUri(raw, Intent.URI_INTENT_SCHEME)
                if (i.component?.packageName != item.pkg) i.component = null
                i.`package` = item.pkg
                i.selector = null
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
            }.isSuccess
        } ?: false
        if (!ok) launch(ctx, item.pkg) else { Prefs.setLastApp(ctx, item.pkg); Recent.pkg = item.pkg; Recent.at = System.currentTimeMillis() }
    }
}

private val artHttp by lazy { OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build() }

// Locandina piccola (larga ~320 punti) da http(s) o da un content:// dell'app
fun loadArt(ctx: Context, uri: String): ImageBitmap? = runCatching {
    val bytes = if (uri.startsWith("http")) {
        artHttp.newCall(Request.Builder().url(uri).build()).execute().use { it.body!!.bytes() }
    } else {
        ctx.contentResolver.openInputStream(Uri.parse(uri))!!.use { it.readBytes() }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 320) sample *= 2
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 })!!.asImageBitmap()
}.getOrNull()
