# Heimnetz Remote

[Bedienungsanleitung](BEDIENUNG.md) · [Debug-APK](Heimnetz-Remote-debug.apk) · [API v1](API-v1.md)

Die Android-App verbindet sich über HTTPS mit gekoppelten Linux-Gegenstellen. Die Android-App verwendet native Views und Java. Die Linux-Gegenstelle wird separat gepflegt.

## Android-Build

Linux mit Bash, zip, JDK und Android SDK. Getestet mit JBR 25, Android-Plattform android-37.0 und Build-Tools 37.0.0. ANDROID_HOME und PATH für javac und keytool setzen. PLATFORM und TOOLS überschreiben die SDK-Verzeichnisnamen.

```bash
./build.sh test
./test/local.sh
ANDROID_SERIAL=<Testgerät> ./test/api.sh
```

Ohne Argument erzeugt build.sh nur build/app-debug.apk. Der Instrumentierungstest benötigt adb, Python 3 und OpenSSL und verwendet eine temporäre HTTPS-Gegenstelle auf dem Entwicklungsrechner. Der normale Betrieb benötigt ausschließlich die gekoppelte Linux-Gegenstelle im Heimnetz.

## Anzeige testen

Der Zwei-Ziele-Test benötigt einen isolierten Android-Emulator, Python, OpenSSL und das passende Serverprojekt. Nach dem Build mit `./build.sh test` startet `SERVER_CHECKOUT=/pfad/zur/gegenstelle ANDROID_SERIAL=emulator-5554 ./test/display-e2e.sh` zwei lokale Testserver und prüft Link-, Bild- und PDF-Übergabe.
