# Heimnetz Remote mit API v1

[Debug-APK installieren](Heimnetz-Remote-debug.apk). Mindestversion ist Android 8 (API 26). Beim Update der gleich signierten Debug-APK bleiben Gerätenamen, MAC-Adressen und Verlauf erhalten. Bereits gekoppelte API-v1-Profile bleiben nutzbar.

1. Im Heim-WLAN die App öffnen. Ein vorhandenes Profil antippen, um seine Aktionen und Einstellungen aufzuklappen. Über **+ Gerät** lässt sich ein Profil anlegen. Eine MAC-Adresse ist nur für **Aufwecken** erforderlich.
2. In der Linux-Webverwaltung **Gerät koppeln** öffnen. Am Tablet **Koppeln → QR-Code scannen** wählen, bei Bedarf die Kamera erlauben und den QR-Code auf dem zweiten Bildschirm scannen. Rechnername und HTTPS-Adresse prüfen und **Koppeln** tippen. Ohne Kamera kannst du im gleichen Dialog das vollständige Kopplungs-JSON einfügen.
3. Der Einmalcode gilt fünf Minuten. Bei einem abgelaufenen oder verbrauchten Code in der Webverwaltung einen neuen QR-Code erzeugen. Die App prüft HTTPS, den SHA-256-Fingerabdruck des vollständigen DER-Serverzertifikats und den Hostnamen vor dem Senden des Codes. Das Gerätetoken wird verschlüsselt gespeichert. Der Schlüssel liegt im Android Keystore.
4. Die freigegebenen Aktionen erscheinen unter dem aufgeklappten Gerät. Die App lädt sie beim Aufklappen. **Aktualisieren** lädt die Liste erneut. Tippe auf den Gerätenamen, um die Aktionen einzuklappen.
5. Eine Aktion antippen. Die App fragt vor privilegierten Aktionen nach einer Bestätigung und öffnet beim Start in **Aufträge** den passenden Rechner. Tippe auf eine Rechnerzeile, um offene Aufträge und die letzten fünf Ergebnisse zu sehen. **Ältere Aufträge** öffnet den abgeschlossenen Verlauf dieses Rechners mit 20 Einträgen pro Seite.
6. Bei einer Gegenstelle mit gemeinsamem Verlauf sehen alle mit demselben Rechner gekoppelten Geräte die Aufträge samt Herkunft, Status, Ausgabe und Exit-Code. Während dieselbe Aktion wartet oder läuft, sperrt die Gegenstelle einen zweiten Start. Längere Ausgaben lassen sich nachladen.
7. Bei Verbindungsverlust bleibt der letzte Status sichtbar. Die App fragt später erneut ab. Wenn die erste Antwort zum Start fehlt, verwendet sie dieselbe Auftragskennung erneut. Tippe erst dann noch einmal auf die Aktion, wenn du bewusst einen neuen Auftrag starten willst.
8. Unter **Bearbeiten → Kopplung widerrufen** lässt sich das Gerät serverseitig entkoppeln. Wartende Aufträge werden abgebrochen. Bereits laufende Aktionen können auf Linux weiterlaufen.

Wenn der Rechnername auf Android nicht auflösbar ist, prüfe die WLAN-DNS-Einstellungen. Lass die Linux-Verwaltung bei Bedarf Kopplungsdaten mit einer erreichbaren HTTPS-Adresse erzeugen, die genau so im Serverzertifikat steht. Bei Zertifikatswechsel neue Kopplungsdaten von der Linux-Verwaltung verwenden.

Für den ersten Test auf Arnold ausschließlich **Diagnose** starten. [Verwendeter API-Vertrag](API-v1.md).

## Auf dem großen Bildschirm öffnen

1. Einen Link, ein Bild oder eine PDF in der jeweiligen App über **Teilen → Auf dem großen Bildschirm öffnen** an Heimnetz Remote geben.
2. Inhalt prüfen, den gewünschten Bildschirm auswählen und **Öffnen** tippen. Das zuletzt verwendete Ziel wird für die nächste Übertragung vorausgewählt.
3. **Am Bildschirm geöffnet** erscheint, sobald der Desktop-Empfänger die Übergabe bestätigt.

Jeder gekoppelte Rechner mit Linux-Gegenstelle ab 1.6, laufendem Desktop-Empfänger und Gerätefreigabe erscheint als eigenes Ziel. Medien werden im Heimnetz über die bestehende Kopplung übertragen. Die erste Fassung unterstützt JPEG, PNG, GIF, WebP und PDF bis 32 MiB sowie einzelne HTTP(S)-Links. Links und Dateinamen erscheinen nicht im gemeinsamen Auftragsverlauf.
## WLAN-Erkennung

Ab App 2.6 und Linux-Server 1.8 findet die App bereits gekoppelte Rechner zusätzlich über die lokale WLAN-Suche. Die Kopplung bleibt bei IP-Wechseln gültig. App und Server müssen sich im selben lokalen Netz erreichen können. Bei älteren Servern verwendet die App weiterhin die gespeicherte HTTPS-Adresse.
