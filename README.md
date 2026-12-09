# TV Launcher - Vetro Pannelli

Launcher Android TV personalizzato, con pagina Casa per Home Assistant in WebView.

## Ambiente portabile
Aprire PowerShell in questa cartella ed eseguire:

```powershell
. .\env.ps1
java -version
adb version
```

Le variabili valgono solo per la sessione PowerShell corrente.

- app/: codice dell'app (progetto Gradle, pacchetto `it.tvlauncher.vetro`).
- tools/jdk/: Temurin JDK 17.
- tools/android-sdk/: command-line tools, ADB, Android 35, build-tools 35.0.0.
- tools/android-user/: configurazione Android e future chiavi ADB locali.
- tools/gradle/: Gradle 8.11.1 (SHA-256 verificato), aggiunto al PATH da env.ps1.
- tools/gradle-home/: cache Gradle e librerie scaricate dalla build.
- downloads/: archivi, checksum verificati e log installazione.

Licenza Android SDK accettata con autorizzazione esplicita del proprietario il 2026-10-27.

## Compilare e installare
```powershell
. .\env.ps1
cd app; gradle --no-daemon assembleRelease; cd ..
adb connect <IP_TV>:5555
adb install -r app\build\outputs\apk\release\tv-launcher-release.apk
adb shell pm grant it.tvlauncher.vetro android.permission.READ_TV_LISTINGS
adb shell cmd package compile -f -m speed-profile it.tvlauncher.vetro
adb shell am start -S -n it.tvlauncher.vetro/.MainActivity
```
Usare la build **release** (R8): 4,3 MB (immagini delle scene comprese), avvio ~1 s, ~120 MB di RAM con la plancia HA pronta (~90 MB senza scene). La debug (`assembleDebug`) pesa 19 MB, ci mette ~2,1 s ad avviarsi e usa ~103 MB: serve solo per fare debug.
Il comando `compile` fa compilare subito il codice dell'app sulla TV (altrimenti lo fa Android da solo più tardi). Va ripetuto dopo ogni installazione.
La release è firmata con la chiave di debug locale (`tools/android-user`): va bene per un'app installata a mano e si aggiorna sopra la versione di prova senza perdere l'indirizzo HA.
Indirizzo della dashboard HA senza digitarlo sulla TV:
`adb shell am start -S -n it.tvlauncher.vetro/.MainActivity --es ha_url "http://<IP_HA>:8123/<dashboard>"`

App preferite della Home: nella griglia di tutte le app (giù dal dock) tenere premuto OK su un'app per aggiungerla o toglierla (max 5, nell'ordine di aggiunta). Sono salvate nell'app; `adb shell pm clear it.tvlauncher.vetro` azzera preferite e indirizzo HA.

## Home a scene (dal 2026-12-09)
Ispirata a [Couch TV](https://github.com/Seagey/couch-tv): scena a tutto schermo con un grande orologio "di vetro", lo scenario ritagliato davanti alle cifre, la scena che cambia ogni minuto (`SCENE_MS`) e dopo le 21 tutto un po' più scuro.
- **Continua a guardare**: la lista Watch Next di Android TV (Netflix, Prime, Moonfin, Jellyfin...), massimo 4 per app; lo stesso episodio da due app compare una volta sola. Serve il permesso `READ_TV_LISTINGS` (chiesto al primo avvio, o con `pm grant` come sopra). Senza elementi compaiono le ultime app usate.
- **Pioggia e neve** sullo schermo quando il meteo di Home Assistant dice pioggia/temporale/neve. La scena ferma è disegnata una volta in un livello a parte: con le gocce si resta a 60 fotogrammi al secondo.
- Niente barra laterale (dal 2026-12-09): tutto nel dock in basso, cioè app preferite, Casa (plancia HA; pressione lunga = collega un'altra dashboard), Impostazioni della TV, scene di casa (script HA).
- **Salvaschermo** (dentro Vetro): dopo 2 minuti senza tasti (`IDLE_MS`) la Home sfuma e restano scena e orologio, che continuano a cambiare; il primo tasto riaccende la Home senza fare altro (il volume passa sempre). Mentre la Home è davanti lo schermo resta acceso, così non parte il salvaschermo della TV con il passaggio dal nero, ma solo fino al tempo di standby della TV (`sleep_timeout` nelle impostazioni). Prova: `--el idle_ms 10000`.
- **Steam (Moonlight)**: OK sul banner STEAM apre direttamente lo stream di "Steam Big Picture" sul PC (attività `com.limelight/.ShortcutTrampoline` con UUID e nome del PC presi dalla scorciatoia che Moonlight pubblica, nessun dato del PC nel codice). Pressione lunga nel dock: Moonlight normale, con la scelta dell'host. Moonlight chiude la connessione quando va in secondo piano (tasto Home). Sul PC (Apollo) l'app "Steam Big Picture" ha **Terminate On Pause** attivo: alla disconnessione Apollo chiude Big Picture (`steam://close/bigpicture`) e toglie lo schermo virtuale dopo 5 s. Tornando alla Home il cursore è già su STEAM (ultima app usata nelle ultime 3 ore) e con OK Big Picture riparte da capo.
- **Avvisi di Home Assistant** sopra qualsiasi app (`Notify.kt`): `POST http://<IP_TV>:8766/notify` con `Authorization: Bearer <codice>` e JSON `{"title": "...", "message": "...", "duration": 10}` (durata 3-120 s). Scheda di vetro in alto a destra, non prende i tasti; un avviso nuovo sostituisce il precedente. Il codice sta solo sulla TV: `am start -S -n it.tvlauncher.vetro/.MainActivity --es notify_token "<codice>"`. Permesso: `adb shell appops set it.tvlauncher.vetro SYSTEM_ALERT_WINDOW allow`. In HA: un `rest_command` con il codice in `secrets.yaml`.
- **Tutte le app**: premendo giù dal dock sale la griglia; su dalla prima fila o Indietro la richiude e il cursore torna sul dock. Da Casa si torna alla Home con Indietro.
- Prove: `adb shell am start -n it.tvlauncher.vetro/.MainActivity --ei scene 2 --es weather rainy` (scena 0-4, meteo `rainy`/`pouring`/`snowy`; `--ei scene -1 --es weather ""` torna normale). Pagina Casa: `--es page casa`.

Codice: `Scene.kt` (scene, meteo, Watch Next), `MainActivity.kt` (pagine e Home), `Casa.kt` (Home Assistant).

## Crediti
- Scene `app/src/main/assets/scenes/`: generate per Couch TV (licenza MIT), libere da usare secondo i suoi CREDITS.
- Font Antonio (`res/font/antonio.ttf`): SIL Open Font License 1.1, testo in `third-party/OFL-Antonio.txt`.

## Vetro come home (tasto Home)
Dal 2026-10-27 Vetro e la home di sistema. Su Google TV `set-home-activity` da solo non basta, quindi:
```powershell
adb shell cmd package set-home-activity it.tvlauncher.vetro/.MainActivity
adb shell pm disable-user --user 0 com.google.android.apps.tv.launcherx
adb shell pm disable-user --user 0 com.google.android.tungsten.setupwraith
```
Ripristino della home di Google:
```powershell
adb shell pm enable com.google.android.tungsten.setupwraith
adb shell pm enable com.google.android.apps.tv.launcherx
adb shell cmd package set-home-activity com.google.android.apps.tv.launcherx/.home.HomeActivity
```
Prima di disinstallare Vetro, riattivare la home di Google.

## TV
- TCL "Smart TV Pro" (G10_4K_GB), Android TV 12 / API 31, CPU 32 bit armeabi-v7a, RAM 1,8 GB.
- Interfaccia 1920x1080, densita 320 (960x540 dp). WebView 155.
- Collegamento: `adb connect <IP_TV>:5555` (Debug USB attivo; la prima volta va confermato "Consenti debug USB" sulla TV).
- Salvaschermo Google disattivato (2026-12-09) e schermo spento allineato allo standby (19 min), così resta solo il salvaschermo di Vetro:
  `adb shell settings put secure screensaver_enabled 0` e `adb shell settings put system screen_off_timeout 1139000`.
  Ripristino: `settings put secure screensaver_enabled 1` e `settings put system screen_off_timeout 600000`.
- App preinstallate disattivate (2026-12-09, scelte con l'utente): elenco e motivi in `scripts/app-disattivate.txt`; `scripts/debloat.ps1 -Tv <IP_TV>:5555` le disattiva, `scripts/ripristina-app.ps1 -Tv <IP_TV>:5555` le riattiva tutte.
- Animazioni di finestre e passaggi tra app a 0,5x (`settings put global window_animation_scale 0.5` e `transition_animation_scale 0.5`); la durata animatore resta 1x, perché a 0,5x accelererebbe anche pioggia e dissolvenze di Vetro.
- Memoria: con Vetro dietro un'altra app la plancia HA viene chiusa del tutto, renderer di Chromium compreso (~180 MB liberati), e si riprepara tornando alla Home.
- Modifiche alla TV: installata l'app "Vetro" (`it.tvlauncher.vetro`) come home; disattivati `com.google.android.apps.tv.launcherx` e `com.google.android.tungsten.setupwraith` (vedi ripristino sopra).
