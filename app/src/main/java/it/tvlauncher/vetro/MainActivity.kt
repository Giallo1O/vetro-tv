package it.tvlauncher.vetro

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// Vetro "finto": pannelli semitrasparenti sopra uno sfondo già sfumato.
// Niente sfocatura calcolata dal vivo: la TV ha 1,8 GB di RAM e una GPU debole.
val Glass = Color.White.copy(alpha = 0.11f)
val GlassFocused = Color.White.copy(alpha = 0.28f)
val GlassEdge = Color.White.copy(alpha = 0.26f)
val Dim = Color.White.copy(alpha = 0.8f)

enum class Page(val label: String, val icon: String) {
    HOME("Home", "M4 5h16v11H4zM8 20h8M12 16v4"),
    CASA("Casa", "M3 10.5 12 3l9 7.5M5 9v12h14V9M10 21v-6h4v6"),
}
const val STAR = "M12 3l2.7 5.6 6.1.8-4.5 4.2 1.1 6.1L12 16.8l-5.4 2.9 1.1-6.1-4.5-4.2 6.1-.8z"
const val MAX_FAVORITES = 5 // quante app stanno nel dock della Home (con Casa, Impostazioni e 2 scene riempiono la riga)
const val SCENE_MS = 60_000L // ogni quanto cambia la scena della Home

// Per le prove via adb: am start -n it.tvlauncher.vetro/.MainActivity --es weather rainy --ei scene 2
// (weather "" torna al meteo vero, scene -1 alla rotazione)
object Force {
    var weather by mutableStateOf<String?>(null)
    var scene by mutableIntStateOf(-1)
    var casa by mutableIntStateOf(0)
    fun read(i: Intent) {
        i.getStringExtra("weather")?.let { weather = it.ifBlank { null } }
        if (i.hasExtra("scene")) scene = i.getIntExtra("scene", -1)
        if (i.hasExtra("idle_ms")) Idle.ms = i.getLongExtra("idle_ms", IDLE_MS) // prove: --el idle_ms 10000
        if (i.getStringExtra("page") == "casa") casa++ // prove: --es page casa
    }
}

// Salvaschermo dentro Vetro: dopo IDLE_MS senza tasti la Home sfuma e restano scena e orologio.
// Fatto in Vetro e non come salvaschermo di sistema (DreamService) perché quello parte sempre da una finestra nuova:
// qui il passaggio è una dissolvenza, senza nero.
const val IDLE_MS = 120_000L
object Idle {
    var lastInput by mutableLongStateOf(System.currentTimeMillis())
    var on by mutableStateOf(false)
    var ms = IDLE_MS
    fun touch() { lastInput = System.currentTimeMillis(); on = false }
}
const val PLAY = "M7 4v16l13-8z"
val VOLUME_KEYS = setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)

// Codici TCL letti dal telecomando il 2026-10-27. Gli altri tasti app (video, TCL Channel, Disney+) li gestisce TCL da sé.
val REMOTE_APP_KEYS = mapOf(
    4062 to "com.netflix.ninja",                  // Netflix
    4099 to "com.amazon.amazonvideo.livingroom",  // Prime Video
    4065 to "com.google.android.youtube.tv",      // YouTube
)
// Ingranaggio (forma dell'icona "settings" di Lucide, licenza ISC)
const val GEAR = "M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2zM12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z"

class MainActivity : ComponentActivity() {
    private val homePresses = mutableIntStateOf(0)
    private val ha by lazy { HaHolder(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Indirizzo HA impostabile anche via adb: am start -n ... --es ha_url "http://..."
        intent.getStringExtra("ha_url")?.let { Prefs.setHaUrl(this, it) }
        // Codice per gli avvisi di HA, impostabile solo via adb: am start -n ... --es notify_token "<codice>"
        intent.getStringExtra("notify_token")?.let { Prefs.setNotifyToken(this, it) }
        Notify.start(this)
        Recent.pkg = Prefs.lastApp(this)
        Force.read(intent)
        // "Continua a guardare" legge la lista Watch Next di Android: la chiede una volta sola
        if (checkSelfPermission(READ_TV) != android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(READ_TV), 2)
        setContent { App(homePresses.intValue, ha) }
    }

    // Ogni ritorno su Vetro (Home, Indietro, accensione, dopo il permesso): aggiorno ultime app e Continua a guardare
    override fun onResume() {
        super.onResume()
        Recent.refresh(this)
        WatchNext.refresh(this)
    }

    // Vetro dietro un'altra app (Netflix, Moonlight...) o TV in standby: libero subito la plancia di HA (~90 MB).
    // Al ritorno si va sulla Home, che la riprepara dopo 3 s (homePresses). Sulla pagina Casa non resta una plancia vuota.
    private var released = false
    override fun onStop() {
        super.onStop()
        ha.release()
        released = true
    }
    override fun onStart() {
        super.onStart()
        if (released) { released = false; homePresses.intValue++ }
    }

    // Android chiede memoria mentre Vetro è in background (es. durante un film): libero la plancia.
    // Si riprepara da sola al ritorno in Home.
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) ha.release()
    }

    // Tasti app del telecomando TCL che gestiva la home di Google (ora disattivata).
    // Arrivano solo all'app in primo piano, quindi funzionano quando si è in Vetro.
    private var swallowUp = false

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Il volume passa sempre e non sveglia la Home
        if (event.keyCode in VOLUME_KEYS) return super.dispatchKeyEvent(event)
        // Salvaschermo acceso: il primo tasto riaccende solo la Home (anche il suo rilascio e la ripetizione si ignorano)
        if (Idle.on && event.action == KeyEvent.ACTION_DOWN) { Idle.touch(); swallowUp = true; return true }
        if (swallowUp) { if (event.action == KeyEvent.ACTION_UP) swallowUp = false; return true }
        Idle.touch()
        val pkg = REMOTE_APP_KEYS[event.keyCode] ?: return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) launch(this, pkg)
        return true
    }

    // Tasto Home premuto mentre Vetro è già aperto: torna alla pagina Home
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Force.read(intent)
        Idle.touch()
        if (intent.hasCategory(Intent.CATEGORY_HOME)) homePresses.intValue++
    }
}

@Composable
fun App(homePresses: Int, ha: HaHolder) {
    val ctx = LocalContext.current
    val apps by produceState(emptyList<TvApp>()) { value = withContext(Dispatchers.IO) { loadApps(ctx) } }
    var page by remember { mutableStateOf(Page.HOME) }
    var appsOpen by remember { mutableStateOf(false) } // griglia di tutte le app: si apre premendo giù dal dock
    var favorites by remember { mutableStateOf(Prefs.favorites(ctx)) }
    var casaKey by remember { mutableIntStateOf(0) } // cambia per ricreare la pagina Casa da zero
    val homeFocus = remember { FocusRequester() } // prima scheda di Continua a guardare (o prima app)
    val firstDock = remember { FocusRequester() } // prima voce del dock
    // All'accensione (e tornando da Casa) app e Continua a guardare arrivano dopo: quando compaiono il cursore ci va
    val hasWatch = WatchNext.items.isNotEmpty()
    LaunchedEffect(hasWatch, apps.isNotEmpty(), page, Recent.pkg) { // Recent.pkg: tornando da Moonlight il cursore va su STEAM
        if (page == Page.HOME && !appsOpen) { delay(100); runCatching { homeFocus.requestFocus() } }
    }
    LaunchedEffect(Force.casa) { if (Force.casa > 0) { delay(300); page = Page.CASA } }
    // Stato di casa (meteo, luci, musica) letto dalla plancia già pronta in background, ogni 10 s mentre si è in Home
    var house by remember { mutableStateOf<House?>(null) }
    LaunchedEffect(page) {
        // una lettura a vuoto non cancella lo stato; finché non arriva il primo, si riprova ogni 2 s
        while (page == Page.HOME) { ha.house { if (it != null) house = it }; delay(if (house == null) 2_000 else 10_000) }
    }
    // La scena cambia ogni minuto, solo con Vetro davanti; dietro a un'app le immagini si liberano
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val lifeState by lifecycle.currentStateFlow.collectAsState()
    val visible = lifeState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    var sceneIndex by remember { mutableIntStateOf((System.currentTimeMillis() / SCENE_MS % SCENES.size).toInt()) }
    LaunchedEffect(visible, page) {
        while (visible && page == Page.HOME) { delay(SCENE_MS); sceneIndex = (sceneIndex + 1) % SCENES.size }
    }
    // Salvaschermo: dopo Idle.ms senza tasti, solo con la Home davanti (non a griglia aperta né su Casa)
    LaunchedEffect(Idle.lastInput, page, appsOpen, visible) {
        if (page == Page.HOME && !appsOpen && visible) { delay(Idle.ms); Idle.on = true }
    }
    // Con la Home davanti lo schermo resta acceso (sennò parte il salvaschermo della TV, con il nero),
    // ma solo fino al tempo di standby impostato nella TV: dopo, la TV si spegne come prima.
    LaunchedEffect(Idle.lastInput, page, visible) {
        val w = (ctx as android.app.Activity).window
        val keep = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (page != Page.HOME || !visible) { w.clearFlags(keep); return@LaunchedEffect }
        val sleep = Settings.Secure.getInt(ctx.contentResolver, "sleep_timeout", 20 * 60_000)
        w.addFlags(keep)
        if (sleep > 0) { delay(sleep.toLong()); w.clearFlags(keep) }
    }
    // Dissolvenza: lenta quando si spegne, veloce quando si riaccende
    val uiAlpha by animateFloatAsState(if (Idle.on) 0f else 1f, tween(if (Idle.on) 1500 else 300), label = "salvaschermo")
    val toggleFavorite: (TvApp) -> Unit = { app ->
        val message = when {
            app.pkg in favorites -> { favorites = favorites - app.pkg; "${app.label} tolta dalla Home" }
            favorites.size >= MAX_FAVORITES -> "In Home ci stanno $MAX_FAVORITES app: togline una prima"
            else -> { favorites = favorites + app.pkg; "${app.label} aggiunta alla Home" }
        }
        Prefs.setFavorites(ctx, favorites)
        Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
    }
    var closes by remember { mutableIntStateOf(0) }
    val closeApps = { appsOpen = false; closes++; Unit }
    // Chiusa la griglia il cursore torna sul dock, dopo l'animazione (prima la griglia ha ancora il cursore)
    LaunchedEffect(closes) { if (closes > 0) { delay(400); runCatching { firstDock.requestFocus() } } }
    val dock = Dock(
        openApps = { appsOpen = true },
        openCasa = { page = Page.CASA },
        // Pressione lunga su Casa: collega un'altra dashboard (ricompare il QR)
        resetCasa = {
            Prefs.setHaUrl(ctx, "")
            ha.release()
            casaKey++
            page = Page.CASA
            Toast.makeText(ctx, "Inquadra il QR per collegare una dashboard", Toast.LENGTH_SHORT).show()
        },
        openSettings = { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) },
    )

    MaterialTheme(colorScheme = darkColorScheme(surface = Color.Transparent, onSurface = Color.White)) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            val now by rememberNow()
            Box(Modifier.fillMaxSize().wallpaper(isDay(now.hour))) {
                when (page) {
                    Page.HOME -> {
                        // Scena a tutto schermo con l'orologio grande (idea di Couch TV)
                        SceneBackdrop(
                            scene = SCENES[Force.scene.takeIf { it in SCENES.indices } ?: sceneIndex],
                            time = now.format(TIME),
                            night = now.hour >= 21 || now.hour < 6,
                            weather = Force.weather ?: house?.condition,
                            visible = visible,
                            shade = uiAlpha, // la velatura in basso serve solo a leggere schede e dock
                        )
                        // A griglia aperta la Home sparisce (resta solo la scena dietro)
                        Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (appsOpen) 0f else uiAlpha }.padding(start = 48.dp, top = 32.dp, end = 48.dp, bottom = 12.dp)) {
                            HomePage(apps, favorites, house, ha, homeFocus, firstDock, now, dock)
                        }
                        AppsDrawer(appsOpen, apps, favorites, toggleFavorite, close = closeApps)
                    }
                    // Indietro dalla plancia torna alla Home
                    Page.CASA -> Box(Modifier.fillMaxSize().padding(24.dp)) { key(casaKey) { CasaPage(ha, exit = { page = Page.HOME }) } }
                }
            }
        }
    }
    // All'avvio e a ogni pressione del tasto Home: pagina Home, griglia chiusa, cursore sulla prima scheda
    LaunchedEffect(homePresses) {
        page = Page.HOME
        appsOpen = false
        delay(100)
        runCatching { homeFocus.requestFocus() }
        // Qualche secondo dopo la Home (quando la TV è libera) preparo la plancia di Casa
        delay(3000)
        ha.preload(Prefs.haUrl(ctx))
    }
    // Un launcher non si chiude con Indietro: chiude la griglia delle app o torna alla prima scheda (su Casa decide la pagina Casa)
    BackHandler(enabled = page != Page.CASA) {
        if (appsOpen) closeApps() else runCatching { homeFocus.requestFocus() }
    }
}

// Azioni del dock in basso
class Dock(val openApps: () -> Unit, val openCasa: () -> Unit, val resetCasa: () -> Unit, val openSettings: () -> Unit)

// Tutte le app: sale da sotto sopra la scena. Su dalla prima fila (o Indietro) la richiude.
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun AppsDrawer(open: Boolean, apps: List<TvApp>, favorites: List<String>, toggleFavorite: (TvApp) -> Unit, close: () -> Unit) {
    AnimatedVisibility(open, enter = slideInVertically(tween(250)) { it / 4 } + fadeIn(tween(250)), exit = slideOutVertically(tween(250)) { it / 4 } + fadeOut(tween(250))) {
        val first = remember { FocusRequester() }
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))
                // il cursore resta nella griglia: non scappa sulle schede della Home che stanno sotto
                .focusGroup().focusProperties { exit = { FocusRequester.Cancel } }
                .padding(start = 48.dp, top = 28.dp, end = 48.dp),
        ) {
            AppsPage(apps, favorites, toggleFavorite, first, onTop = close)
        }
        LaunchedEffect(Unit) { delay(50); runCatching { first.requestFocus() } }
    }
}

@Composable
fun HomePage(apps: List<TvApp>, favorites: List<String>, house: House?, ha: HaHolder, homeFocus: FocusRequester, firstDock: FocusRequester, now: LocalDateTime, dock: Dock) {
    val ctx = LocalContext.current
    val day = isDay(now.hour)
    // Le preferite nell'ordine in cui sono state aggiunte; se non ce ne sono, le prime in ordine alfabetico
    val shown = if (favorites.isEmpty()) apps.take(MAX_FAVORITES) else favorites.mapNotNull { pkg -> apps.find { it.pkg == pkg } }
    val watch = WatchNext.items
    // Usciti da poco da Moonlight (Home durante lo stream chiude la connessione, Big Picture resta aperto sul PC):
    // il cursore va su STEAM, così con OK si rientra subito nella stessa sessione
    val resumePkg = Recent.pkg?.takeIf { pkg ->
        pkg in LAUNCH_OVERRIDES && System.currentTimeMillis() - Recent.at < 3 * 3600_000L && shown.any { it.pkg == pkg }
    }
    // Senza Continua a guardare: le ultime app usate al suo posto
    val recents = (listOfNotNull(Recent.pkg?.let { it to Recent.at }) + Recent.others)
        .mapNotNull { (pkg, at) -> apps.find { it.pkg == pkg }?.let { it to at } }.distinctBy { it.first.pkg }.take(3)
    val shadow = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 2f), 14f))
    Column(Modifier.fillMaxSize()) {
        // In alto una riga sola, come Couch TV: data, meteo e stato di casa; la musica a destra
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            val date = now.format(DATE).replaceFirstChar { it.uppercase() }
            val rest = listOfNotNull(house?.weather?.text) + (house?.chips?.map { it.text } ?: emptyList())
            Text(date, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, style = shadow, maxLines = 1)
            // tutto lo spazio libero al testo (la musica sta a destra); se non basta, puntini
            Text(if (rest.isEmpty()) "" else "  ·  " + rest.joinToString("  ·  "), fontSize = 16.sp, color = Dim, style = shadow, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            house?.playing?.let { NowPlaying(it, ha) }
        }
        Spacer(Modifier.weight(1f))
        val title = if (watch.isNotEmpty()) "Continua a guardare" else if (recents.isNotEmpty()) "Usate di recente" else null
        title?.let { Text(it, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, style = shadow, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)) }
        if (watch.isNotEmpty()) {
            // Margine attorno alle schede: la scheda selezionata si ingrandisce e col bordo uscirebbe dalla fila (tagliata a sinistra)
            LazyRow(
                Modifier.offset(x = (-8).dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                itemsIndexed(watch) { i, item ->
                    val first = if (i == 0 && resumePkg == null) Modifier.focusRequester(homeFocus) else Modifier
                    WatchCard(item, apps.find { it.pkg == item.pkg }, first.focusProperties { down = firstDock })
                }
            }
        } else if (recents.isNotEmpty()) {
            Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                recents.forEachIndexed { i, (app, at) ->
                    val first = if (i == 0 && resumePkg == null) Modifier.focusRequester(homeFocus) else Modifier
                    RecentTile(app, ago(at, now), Modifier.width(240.dp).then(first).focusProperties { down = firstDock })
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        // In basso: app preferite, Casa, Impostazioni, scene di casa (la più adatta all'ora per prima).
        // Giù dal dock apre tutte le app.
        Row(
            Modifier.glass(RoundedCornerShape(22.dp)).padding(10.dp).onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) { dock.openApps(); true } else false
            },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            shown.forEachIndexed { i, app ->
                var m = if (i == 0) Modifier.focusRequester(firstDock) else Modifier
                if ((resumePkg == null && i == 0 && title == null) || app.pkg == resumePkg) m = m.focusRequester(homeFocus)
                // pressione lunga: apre l'app nel modo normale (es. Moonlight con la scelta dell'host invece di Big Picture)
                AppTile(app, Modifier.height(54.dp).then(m), onLongClick = if (app.pkg in LAUNCH_OVERRIDES) {{ launch(ctx, app.pkg, plain = true) }} else null)
            }
            DockButton(Page.CASA.icon, "Casa", onClick = dock.openCasa, onLongClick = dock.resetCasa, modifier = if (shown.isEmpty()) Modifier.focusRequester(firstDock) else Modifier)
            DockButton(GEAR, "Impostazioni", onClick = dock.openSettings)
            house?.let { h ->
                val order = if (day) DAY_SCENES else NIGHT_SCENES
                h.scenes.filter { it.first in order }.sortedBy { order.indexOf(it.first) }.forEach { (id, name) ->
                    DockButton(SCENE_ICONS[id] ?: PLAY, name, onClick = {
                        ha.call("script", "turn_on", id)
                        Toast.makeText(ctx, "Scena $name avviata", Toast.LENGTH_SHORT).show()
                    })
                }
            }
        }
        Row(Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(remember { strokeIcon("M6 9l6 6 6-6") }, null, tint = Dim, modifier = Modifier.size(14.dp))
            Text("Tutte le app", fontSize = 12.sp, color = Dim, style = shadow)
        }
    }
}

// Scheda di Continua a guardare: locandina a sinistra, app e titolo a destra, barra di avanzamento
@Composable
fun WatchCard(item: WatchItem, app: TvApp?, modifier: Modifier) {
    val ctx = LocalContext.current
    val art by produceState<ImageBitmap?>(null, item.art) { value = item.art?.let { withContext(Dispatchers.IO) { loadArt(ctx, it) } } }
    GlassTile(onClick = { WatchNext.open(ctx, item) }, modifier = modifier.width(270.dp).height(76.dp), shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.fillMaxSize().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.fillMaxHeight().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.3f))) {
                (art ?: app?.banner ?: app?.icon)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                item.progress?.let { p ->
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.3f)))
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(p).height(3.dp).background(Color.White))
                }
            }
            Column {
                Text((app?.label ?: item.pkg).uppercase(), fontSize = 10.sp, letterSpacing = 1.5.sp, color = Dim, maxLines = 1)
                Text(item.title.ifBlank { app?.label ?: "" }, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                if (item.subtitle.isNotBlank()) Text(item.subtitle, fontSize = 11.sp, color = Dim, maxLines = 1)
            }
        }
    }
}

// Pulsante quadrato del dock (Tutte le app, scene di casa)
@Composable
fun DockButton(icon: String, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null) {
    GlassTile(onClick = onClick, onLongClick = onLongClick, modifier = modifier.size(54.dp), shape = RoundedCornerShape(14.dp)) {
        Icon(remember(icon) { strokeIcon(icon) }, label, modifier = Modifier.align(Alignment.Center).size(24.dp))
    }
}

// Scheda piccola: banner + nome + "2 ore fa"
@Composable
fun RecentTile(app: TvApp, whenText: String?, modifier: Modifier) {
    val ctx = LocalContext.current
    GlassTile(onClick = { launch(ctx, app.pkg) }, modifier = modifier.height(48.dp), shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.fillMaxSize().padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val art = app.banner ?: app.icon
            art?.let { Image(it, null, Modifier.fillMaxHeight().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop) }
            Column {
                Text(app.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                whenText?.let { Text(it, fontSize = 11.sp, color = Dim, maxLines = 1) }
            }
        }
    }
}

// Pillola "in riproduzione" con Pausa/Play e Avanti, comandati via Home Assistant
@Composable
fun NowPlaying(p: Playing, ha: HaHolder) {
    Row(
        Modifier.glass(CircleShape).padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(Color(0xFF1DB954)), contentAlignment = Alignment.Center) {
            Icon(remember { strokeIcon(NOTE) }, null, modifier = Modifier.size(16.dp))
        }
        Column(Modifier.width(220.dp)) {
            Text(p.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(p.subtitle, fontSize = 11.sp, color = Dim, maxLines = 1)
        }
        RoundButton(if (p.playing) PAUSE else PLAY, if (p.playing) "Pausa" else "Riprendi") { ha.call("media_player", "media_play_pause", p.id) }
        RoundButton(NEXT, "Avanti") { ha.call("media_player", "media_next_track", p.id) }
    }
}

@Composable
fun RoundButton(icon: String, label: String, onClick: () -> Unit) = Surface(
    onClick = onClick,
    modifier = Modifier.size(30.dp),
    shape = ClickableSurfaceDefaults.shape(CircleShape),
    colors = ClickableSurfaceDefaults.colors(
        containerColor = Color.White.copy(alpha = 0.18f), contentColor = Color.White,
        focusedContainerColor = Color.White, focusedContentColor = Color.Black,
    ),
    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.12f),
) {
    Icon(remember(icon) { strokeIcon(icon) }, label, modifier = Modifier.align(Alignment.Center).size(14.dp))
}

// Etichetta non selezionabile (meteo, ora, stato di casa)
@Composable
fun Pill(c: Chip) = Row(
    Modifier.glass(CircleShape).padding(horizontal = 14.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    c.icon?.let { Icon(remember(it) { strokeIcon(it) }, null, tint = c.color, modifier = Modifier.size(17.dp)) }
    Text(c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
}

// Pulsante a pillola: bianco se principale, vetro gli altri; selezionato diventa bianco
@Composable
fun PillButton(label: String, icon: String?, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) Color.White.copy(alpha = 0.9f) else Glass,
            contentColor = if (primary) Color.Black else Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color.Black,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, if (primary) Color.Transparent else GlassEdge), shape = CircleShape),
            focusedBorder = Border(BorderStroke(4.dp, Color.White.copy(alpha = 0.3f)), shape = CircleShape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            icon?.let { Icon(remember(it) { strokeIcon(it) }, null, modifier = Modifier.size(16.dp)) }
            Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

// "20 minuti fa" dall'ultimo utilizzo; null se non si sa
fun ago(at: Long, now: LocalDateTime): String? {
    if (at == 0L) return null
    val min = (now.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() - at) / 60_000
    return when {
        min < 1 -> "adesso"
        min < 60 -> "$min minuti fa"
        min < 120 -> "un'ora fa"
        else -> "${min / 60} ore fa"
    }
}

@Composable
fun AppsPage(apps: List<TvApp>, favorites: List<String>, toggleFavorite: (TvApp) -> Unit, first: FocusRequester, onTop: () -> Unit) {
    // Su dalla prima fila: si torna alla Home
    val up = Modifier.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp) { onTop(); true } else false }
    Column {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Tutte le app", fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("Tieni premuto OK per aggiungere o togliere un'app dalla Home  ·  Su per tornare", fontSize = 14.sp, color = Dim)
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            apps.chunked(5).forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEachIndexed { i, app ->
                        var m = if (r == 0) up else Modifier
                        if (r == 0 && i == 0) m = m.focusRequester(first)
                        AppTile(
                            app, Modifier.weight(1f).then(m),
                            favorite = app.pkg in favorites,
                            onLongClick = { toggleFavorite(app) },
                        )
                    }
                    repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
fun AppTile(app: TvApp, modifier: Modifier = Modifier, favorite: Boolean = false, onLongClick: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    GlassTile(
        onClick = { launch(ctx, app.pkg) },
        onLongClick = onLongClick,
        modifier = modifier.aspectRatio(16f / 9f),
        shape = RoundedCornerShape(14.dp),
    ) {
        if (app.banner != null) {
            Image(app.banner, app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                app.icon?.let { Image(it, null, Modifier.size(40.dp)) }
                Text(app.label, fontSize = 13.sp, maxLines = 1)
            }
        }
        if (favorite) {
            val star = remember { strokeIcon(STAR) }
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(26.dp).clip(CircleShape).background(Color.White)) {
                Icon(star, contentDescription = "In Home", tint = Color.Black, modifier = Modifier.align(Alignment.Center).size(16.dp))
            }
        }
    }
}

@Composable
fun GlassTile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(24.dp),
    content: @Composable BoxScope.() -> Unit,
) = Surface(
    onClick = onClick,
    onLongClick = onLongClick,
    modifier = modifier,
    shape = ClickableSurfaceDefaults.shape(shape),
    colors = ClickableSurfaceDefaults.colors(
        containerColor = Glass, contentColor = Color.White,
        focusedContainerColor = GlassFocused, focusedContentColor = Color.White,
    ),
    border = ClickableSurfaceDefaults.border(
        border = Border(BorderStroke(1.dp, GlassEdge), shape = shape),
        focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape),
    ),
    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    content = content,
)

fun Modifier.glass(shape: Shape) = clip(shape).background(Glass).border(1.dp, GlassEdge, shape)

// Di giorno sfondo più chiaro e caldo, di sera scuro
fun isDay(hour: Int) = hour in 6..17

fun Modifier.wallpaper(day: Boolean = false) = background(if (day) Color(0xFF1C2C40) else Color(0xFF0D1214)).drawBehind {
    fun blob(x: Float, y: Float, r: Float, c: Color, a: Float) {
        val center = Offset(x * size.width, y * size.height)
        val radius = r * size.width
        drawCircle(Brush.radialGradient(listOf(c.copy(alpha = a), Color.Transparent), center, radius), radius, center)
    }
    if (day) {
        blob(0.20f, -0.10f, 0.45f, Color(0xFFF2A65A), 0.50f)
        blob(1.00f, 1.05f, 0.45f, Color(0xFF4A8FD6), 0.40f)
        blob(-0.02f, 1.00f, 0.36f, Color(0xFF2B4FD6), 0.35f)
    } else {
        blob(0.42f, -0.05f, 0.42f, Color(0xFF1AA59A), 0.55f)
        blob(1.00f, 1.05f, 0.45f, Color(0xFFE07A3F), 0.40f)
        blob(-0.02f, 1.00f, 0.36f, Color(0xFF2B4FD6), 0.45f)
    }
}

fun strokeIcon(d: String) = ImageVector.Builder(
    defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
).addPath(
    pathData = PathParser().parsePathString(d).toNodes(),
    stroke = SolidColor(Color.White),
    strokeLineWidth = 1.8f,
    strokeLineCap = StrokeCap.Round,
    strokeLineJoin = StrokeJoin.Round,
).build()

// --- App installate ---

class TvApp(val label: String, val pkg: String, val banner: ImageBitmap?, val icon: ImageBitmap?)

// Banner sostituiti da Vetro (solo qui dentro, il resto della TV non cambia).
// Moonlight si usa per i giochi di Steam: banner in stile Steam col logo tondo preso dal banner di Steam Link, se installato.
val BANNER_OVERRIDES: Map<String, (Context) -> ImageBitmap?> = mapOf(
    "com.limelight" to { ctx -> steamBanner(ctx) },
)

fun steamBanner(ctx: Context): ImageBitmap? = runCatching {
    // Logo tondo classico di Steam: sta nel banner di Steam Link (320×180, bianco su blu, nel quadrato 45-92 × 67-114).
    // Lo ritaglio e il bianco diventa un logo bianco su trasparente (opacità dal canale rosso: il blu ne ha quasi zero).
    // ponytail: coordinate fisse del banner di Steam Link; se Valve lo ridisegna, il logo esce spostato.
    val src = ctx.packageManager.getApplicationBanner("com.valvesoftware.steamlink")!!.toBitmap(320, 180)
    val logo = android.graphics.Bitmap.createBitmap(52, 52, android.graphics.Bitmap.Config.ARGB_8888)
    for (y in 0 until 52) for (x in 0 until 52) {
        val r = android.graphics.Color.red(src.getPixel(43 + x, 65 + y))
        logo.setPixel(x, y, android.graphics.Color.argb(((r - 20) * 255 / 235).coerceIn(0, 255), 255, 255, 255))
    }
    val bmp = android.graphics.Bitmap.createBitmap(320, 180, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    // blu scuro di Steam, sfumato in diagonale
    p.shader = android.graphics.LinearGradient(0f, 0f, 320f, 180f, 0xFF171A21.toInt(), 0xFF2A475E.toInt(), android.graphics.Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, 320f, 180f, p)
    p.shader = null
    p.isFilterBitmap = true
    c.drawBitmap(logo, null, android.graphics.RectF(30f, 42f, 126f, 138f), p)
    p.color = android.graphics.Color.WHITE
    p.textSize = 42f
    p.typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
    c.drawText("STEAM", 146f, 105f, p)
    bmp.asImageBitmap()
}.getOrNull()

fun loadApps(ctx: Context): List<TvApp> {
    val pm = ctx.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .filter { it.activityInfo.packageName != ctx.packageName }
        .map { ri ->
            val info = ri.activityInfo
            val banner = info.loadBanner(pm) ?: info.applicationInfo.loadBanner(pm)
            TvApp(
                label = ri.loadLabel(pm).toString(),
                pkg = info.packageName,
                banner = BANNER_OVERRIDES[info.packageName]?.invoke(ctx) ?: banner?.toBitmap(320, 180)?.asImageBitmap(),
                icon = if (banner == null) ri.loadIcon(pm).toBitmap(96, 96).asImageBitmap() else null,
            )
        }
        .distinctBy { it.pkg }
        .sortedBy { it.label.lowercase() }
}

// App che Vetro apre in un modo speciale (OK); con la pressione lunga nel dock si aprono normalmente (plain = true)
val LAUNCH_OVERRIDES: Map<String, (Context) -> Boolean> = mapOf(
    "com.limelight" to ::steamBigPicture,
)

// Moonlight dritto in Steam Big Picture sul PC, senza scegliere l'host. L'host (UUID e nome) non è scritto qui:
// Moonlight pubblica una scorciatoia per ogni PC con id = UUID e titolo = nome, e Vetro (home di sistema) la può leggere.
// L'app sul PC si cerca per nome ("Steam Big Picture", quello predefinito di Sunshine) nella lista che Moonlight tiene in memoria.
// ponytail: si usa il primo PC trovato (ce n'è uno solo); con più PC andrebbe scelto quale.
fun steamBigPicture(ctx: Context): Boolean {
    val la = ctx.getSystemService(android.content.pm.LauncherApps::class.java)
    if (!la.hasShortcutHostPermission()) return false
    val query = android.content.pm.LauncherApps.ShortcutQuery().setPackage("com.limelight").setQueryFlags(
        android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED,
    )
    val host = la.getShortcuts(query, android.os.Process.myUserHandle())
        ?.firstOrNull { it.id.matches(Regex("[0-9A-Fa-f-]{36}")) } ?: return false
    ctx.startActivity(
        Intent(Intent.ACTION_VIEW).setClassName("com.limelight", "com.limelight.ShortcutTrampoline")
            .putExtra("UUID", host.id)
            .putExtra("Name", host.shortLabel?.toString().orEmpty())
            .putExtra("AppName", "Steam Big Picture")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    return true
}

fun launch(ctx: Context, pkg: String, plain: Boolean = false) {
    val pm = ctx.packageManager
    val special = !plain && LAUNCH_OVERRIDES[pkg]?.let { runCatching { it(ctx) }.getOrDefault(false) } == true
    if (!special) {
        val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return
        ctx.startActivity(intent)
    }
    Prefs.setLastApp(ctx, pkg)
    Recent.pkg = pkg
    Recent.at = System.currentTimeMillis()
}

// Ultima app per la card "Riprendi". Con il permesso "Accesso ai dati di utilizzo" la chiede ad Android
// (vale anche per le app aperte coi tasti TCL); senza, resta l'ultima aperta da Vetro.
val SCREEN_EVENTS = setOf(UsageEvents.Event.ACTIVITY_RESUMED, UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED)

object Recent {
    var pkg by mutableStateOf<String?>(null)
    var at by mutableStateOf(0L) // ultima volta che l'app è stata in primo piano (0 = non si sa)
    var others by mutableStateOf<List<Pair<String, Long>>>(emptyList()) // altre app recenti per "Usate di recente"

    fun refresh(ctx: Context) = Thread {
        val pm = ctx.packageManager
        val tvApps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.toSet() - ctx.packageName
        val usage = ctx.getSystemService(UsageStatsManager::class.java) ?: return@Thread
        val now = System.currentTimeMillis()
        val events = runCatching { usage.queryEvents(now - 24 * 3600_000L, now) }.getOrNull() ?: return@Thread
        val e = UsageEvents.Event()
        var last: String? = null
        val seen = HashMap<String, Long>() // ultimo evento di ogni app (anche la chiusura)
        val opened = HashSet<String>() // app aperte davvero (non solo attive in background)
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.packageName !in tvApps) continue
            // solo eventi di schermo (aperta, messa in pausa, chiusa): gli altri arrivano anche ad app chiusa
            if (e.eventType !in SCREEN_EVENTS) continue
            seen[e.packageName] = e.timeStamp
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) { last = e.packageName; opened += e.packageName }
        }
        if (last != null) {
            Prefs.setLastApp(ctx, last)
            val time = seen.getValue(last)
            val rest = (seen - last).entries.filter { it.key in opened }.sortedByDescending { it.value }.take(4).map { it.key to it.value }
            Handler(Looper.getMainLooper()).post { pkg = last; at = time; others = rest }
        }
    }.start()
}

// --- Ora ---

val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN)

fun greeting(hour: Int) = when (hour) {
    in 5..12 -> "Buongiorno"
    in 13..17 -> "Buon pomeriggio"
    else -> "Buonasera"
}

@Composable
fun rememberNow() = produceState(LocalDateTime.now()) {
    while (true) {
        delay(60_000 - System.currentTimeMillis() % 60_000)
        value = LocalDateTime.now()
    }
}
