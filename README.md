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
adb connect 192.168.1.107:5555
adb install -r app\build\outputs\apk\release\tv-launcher-release.apk
adb shell cmd package compile -f -m speed-profile it.tvlauncher.vetro
adb shell am start -S -n it.tvlauncher.vetro/.MainActivity
```
Usare la build **release** (R8): 1,7 MB, avvio ~0,5 s, ~27 MB di RAM. La debug (`assembleDebug`) pesa 19 MB, ci mette ~2,1 s ad avviarsi e usa ~103 MB: serve solo per fare debug.
Il comando `compile` fa compilare subito il codice dell'app sulla TV (altrimenti lo fa Android da solo più tardi). Va ripetuto dopo ogni installazione.
La release è firmata con la chiave di debug locale (`tools/android-user`): va bene per un'app installata a mano e si aggiorna sopra la versione di prova senza perdere l'indirizzo HA.
Indirizzo della dashboard HA senza digitarlo sulla TV:
`adb shell am start -S -n it.tvlauncher.vetro/.MainActivity --es ha_url "http://<IP_HA>:8123/<dashboard>"`

App preferite della Home: nella pagina App tenere premuto OK su un'app per aggiungerla o toglierla (max 5, nell'ordine di aggiunta). Sono salvate nell'app; `adb shell pm clear it.tvlauncher.vetro` azzera preferite e indirizzo HA.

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
- Collegamento: `adb connect 192.168.1.107:5555` (basta Debug USB attivo; PC gia autorizzato).
- Modifiche alla TV: installata l'app "Vetro" (`it.tvlauncher.vetro`) come home; disattivati `com.google.android.apps.tv.launcherx` e `com.google.android.tungsten.setupwraith` (vedi ripristino sopra).
