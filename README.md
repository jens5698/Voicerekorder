# Voicerekorder

Einfache Voicerekorder-App für Android (ab Android 8.0), geschrieben in Kotlin mit Jetpack Compose.

- Aufnehmen mit Pause, Zeit- und Pegelanzeige, auch bei ausgeschaltetem Bildschirm
- Aufnahmen abspielen, spulen, umbenennen, teilen, als Kopie speichern und löschen
- Format: AAC in `.m4a`, mono, 44,1 kHz, 96 kbit/s (etwa 0,7 MB pro Minute)
- Kein Internetzugriff: Aufnahmen bleiben auf dem Gerät

Die Aufnahmen liegen im privaten Speicher der App und werden **beim Deinstallieren mitgelöscht**.
Wichtige Aufnahmen vorher über „Teilen“ oder „Kopie speichern unter …“ sichern.

## Bauen

Benötigt JDK 17 oder neuer und das Android SDK 36. In Android Studio öffnen oder:

    ./gradlew testDebugUnitTest assembleRelease

Die APK liegt danach unter `app/build/outputs/apk/release/`.

## Signieren

Android installiert Updates nur, wenn sie mit demselben Schlüssel signiert sind. Dafür im
Projektordner eine `keystore.properties` anlegen (wird nicht eingecheckt):

    storeFile=/pfad/zu/release.jks
    storePassword=…
    keyAlias=voicerekorder
    keyPassword=…

Ohne diese Datei wird mit dem Debug-Schlüssel signiert.
