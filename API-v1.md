# Heimnetz Remote HTTPS-API v1

Stand: 1.6.0 (weiterhin API v1). Basispfad `/api/v1`, ausschließlich HTTPS; alle Requests/Responses UTF-8-JSON mit `Content-Type: application/json`. Abwärtsinkompatible Änderungen erhalten einen neuen Basispfad. Clients müssen zusätzliche Antwortfelder tolerieren. Requestfelder sind exakt festgelegt; zusätzliche Felder, doppelte JSON-Schlüssel und nicht-stringförmige Werte werden abgelehnt. Keine Cookies, Redirects, CORS oder WebSockets erforderlich. Keine Token in URL-Parametern.

## Vertrauensaufbau

1. Administrator wählt in der Web-Verwaltung die freizugebenden Aktionen und erzeugt einen QR-Code. Alternativ lokal: `sudo heimnetz-remote-admin pair --actions diagnose,upgrade`.
2. App erhält die Bootstrap-Daten vertrauenswürdig. Beispiel (Platzhalter):

```json
{
  "api_version": "v1",
  "server_name": "arnold",
  "url": "https://arnold:8743",
  "certificate_sha256": "64-kleine-hexzeichen-des-sha256-hashes",
  "pairing_secret": "zufaelliger-einmalcode",
  "expires_in": 300
}
```

3. App baut TLS mit mindestens TLS 1.2 auf. `certificate_sha256` ist SHA-256 über das komplette DER-kodierte Serverzertifikat, **kein SPKI-Pin**. Vor jeglicher HTTP-Übertragung muss dieser Wert geprüft werden. Keine automatische Annahme eines abweichenden Zertifikats. Der Bootstrap berechtigt zur Bindung genau dieses selbstsignierten Zertifikats. Bei Nutzung des übertragenen öffentlichen Zertifikats als Trust-Anker ist zusätzlich der Hostname/IP-SAN zu prüfen.
4. App übermittelt den Einmalcode. Antworttoken genau einmal aus der erfolgreichen Antwort sicher speichern. Bei Verlust dieser Antwort lokal einen neuen Code erzeugen und ungenutzten Geräteeintrag widerrufen; der Code ist bereits verbraucht.

Für curl das öffentliche Zertifikat vertrauenswürdig als `arnold.crt` kopieren. Beispiele verwenden Umgebungsvariablen mit Platzhaltern, keine echten Geheimnisse. In der App das Token nicht in Logs oder unverschlüsselte Backups schreiben.

```bash
export BASE='https://arnold:8743'
export CERT='./arnold.crt'
read -r -s -p 'Kopplungscode: ' PAIRING_SECRET; echo
# JSON-Erstellung statt ungesicherter String-Interpolation:
export PAIRING_SECRET
python3 -c 'import json,os; print(json.dumps({"pairing_secret":os.environ["PAIRING_SECRET"],"device_name":"Galaxy S25"}))' |
  curl --cacert "$CERT" -sS "$BASE/api/v1/pair" \
    -H 'Content-Type: application/json' --data-binary @-
unset PAIRING_SECRET
```

`POST /api/v1/pair`, kein Authorization-Header:

```json
{"pairing_secret":"zufaelliger-einmalcode","device_name":"Galaxy S25"}
```

201:

```json
{"device_id":"cf3ca5a3-4f06-4532-8980-7da027bc4354","token":"individuelles-zufaelliges-bearer-token","api_version":"v1"}
```

Gerätename 1–80 Zeichen, Requestbody maximal 4096 Bytes. Der Code gilt 300 Sekunden, genau einmal. Ein lokaler neuer Code ersetzt den alten; 20 Fehlversuche sperren ihn. 403 `pairing_denied` verrät nicht, welcher Teil ungültig ist. Höchstens 64 aktive Geräte.

## Aktionsliste

Alle weiteren Endpunkte erfordern `Authorization: Bearer TOKEN`. Ein Gerät sieht bei jeder Abfrage seine aktuell freigegebenen Aktionen. Lokale Administratoren können nachträglich mit `heimnetz-remote-admin grant-actions UUID --actions aktionskennung` Freigaben hinzufügen und mit `revoke-actions` entziehen; Token und Geräte-ID bleiben gültig. Keine erneute Kopplung erforderlich. Die App sollte die Liste beim Öffnen der Aktionsansicht und nach `action_denied` neu laden. Neue Aktionen zunächst lokal in der Konfiguration registrieren und beide Dienste neu laden; anschließend den gewünschten Geräten freigeben. Registrierung und Privilegienverwaltung erfolgen ausschließlich lokal.

```bash
read -r -s -p 'Geräte-Token: ' TOKEN; echo
curl --cacert "$CERT" -sS "$BASE/api/v1/actions" -H "Authorization: Bearer $TOKEN"
```

`GET /api/v1/actions`, 200:

```json
{
  "api_version":"v1",
  "server_name":"arnold",
  "actions":[
    {"id":"diagnose","name":"Diagnose","description":"Harmloser Funktionstest ohne Systemänderungen","privileged":false,"timeout_seconds":30},
    {"id":"upgrade","name":"System-Upgrade","description":"Unveränderte freigegebene Kopie des vorhandenen Upgrade-Skripts","privileged":true,"timeout_seconds":14400}
  ]
}
```

`id` ist eine stabile, serverseitig kontrollierte Kennung, nicht der Titel. Keine Pfade oder ausführbaren Argumente werden an die App geliefert.

## Auftrag starten

`PUT /api/v1/jobs/{job_id}`, Body ausschließlich `{"action_id":"diagnose"}`. `job_id` ist eine vom Client erzeugte kanonische UUID (klein, mit Bindestrichen). Vor Übertragung persistent speichern; für alle Wiederholungen beibehalten.

```bash
JOB_ID=$(python3 -c 'import uuid; print(uuid.uuid4())')
curl --cacert "$CERT" -sS -X PUT "$BASE/api/v1/jobs/$JOB_ID" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  --data '{"action_id":"diagnose"}'
```

202 beim erstmaligen dauerhaften Annehmen, 200 bei identischer Wiederholung:

```json
{"job_id":"6b60d474-4b9b-461e-841d-e27ecb0d1ea2","status_url":"/api/v1/jobs/6b60d474-4b9b-461e-841d-e27ecb0d1ea2"}
```

Eine Antwort bedeutet angenommen, nicht bereits gestartet oder erfolgreich. Die ID ist serverweit eindeutig, dauerhaft gespeichert und an die Aktion gebunden. Das ursprünglich auslösende Gerät bleibt als Herkunft gespeichert. Jedes aktiv gekoppelte Gerät erhält bei derselben ID und Aktion 200, auch nach Abschluss, Entzug seiner Ausführungsfreigabe oder Entfernung der Aktion. Dies startet nichts erneut. Eine andere Aktion mit gleicher ID ergibt 409 `id_conflict`. Auch parallele Anfragen können nur einen Start bewirken. Keine benutzerdefinierten Argumente. Die Verbindung muss für die Ausführung nicht offen bleiben. Bei Timeout oder Verbindungsverlust exakt denselben Request erneut senden und Status abfragen. Keine neue ID automatisch erzeugen. Kein automatischer Retry innerhalb des Workers.

Zusätzlich darf **jede Aktionskennung pro Rechner höchstens einen offenen Auftrag** (`queued` oder `running`) haben, geräteübergreifend. Prüfung und Annahme erfolgen in derselben SQLite-Schreibtransaktion. Neue ID für eine bereits offene Aktion: 409, beispielsweise:

```json
{
  "error":"action_in_progress",
  "api_version":"v1",
  "active_job_id":"6b60d474-4b9b-461e-841d-e27ecb0d1ea2",
  "active_state":"running",
  "status_url":"/api/v1/jobs/6b60d474-4b9b-461e-841d-e27ecb0d1ea2"
}
```

Die App öffnet den genannten vorhandenen Auftrag und zeigt dessen Status. Sie soll nach diesem Fehler keinen neuen Start automatisch vormerken. Die abgewiesene ID wurde nicht gespeichert: Ein späterer ausdrücklicher Start nach Abschluss ist wieder erlaubt, mit neuer oder zuvor abgewiesener ID. Eine bereits angenommene ID bleibt dagegen dauerhaft idempotent. Verschiedene Aktionen dürfen gleichzeitig warten; der einzelne Worker führt sie nacheinander aus. Die Sperre gilt für Aktionskennungen; zwei separat registrierte Kennungen desselben Skripts sind verschiedene Aktionen. Für neue Aufträge ist weiterhin eine aktuelle Ausführungsfreigabe erforderlich.

## Gemeinsamer Auftragsverlauf

**Alle aktiv gekoppelten Geräte sehen sämtliche gespeicherten Aufträge dieses Rechners**, auch ältere Aufträge anderer oder inzwischen widerrufener Geräte. Dies umfasst Status, Ausgabe und Exit-Code. Aktionsfreigaben begrenzen neue Starts; sie filtern den Verlauf und dessen Ausgaben nicht. Ein widerrufenes Gerät erhält 401. Die Ausgaben sollten deshalb nur Inhalte enthalten, die alle gekoppelten Geräte sehen dürfen.

`GET /api/v1/jobs?limit=50` liefert die neuesten Aufträge zuerst, ohne Ausgabeblöcke. Beispiel 200:

```json
{
  "api_version":"v1",
  "server_name":"arnold",
  "jobs":[{
    "job_id":"6b60d474-4b9b-461e-841d-e27ecb0d1ea2",
    "sequence":42,
    "device_id":"cf3ca5a3-4f06-4532-8980-7da027bc4354",
    "device_name":"Galaxy S25",
    "action":"diagnose",
    "action_name":"Diagnose",
    "state":"running",
    "created":1797422400.0,
    "started":1797422400.2,
    "finished":null,
    "exit_code":null,
    "reason":null,
    "output_size":23,
    "output_truncated":false
  }],
  "next_before":null
}
```

`limit` ist optional, Standard 50, erlaubt 1–100. Wenn weitere ältere Aufträge existieren, ist `next_before` eine dezimale Zeichenfolge, andernfalls `null`. Unverändert an die nächste Seite übergeben, z. B. `GET /api/v1/jobs?limit=50&before=42`. Der Cursor bezeichnet eine exklusive Sequenzgrenze; neu hinzugekommene Aufträge verschieben ältere Seiten nicht. `sequence` dient nur der stabilen Reihenfolge, ist kein Fortschrittswert. Unbekannte, doppelte oder ungültige Query-Parameter ergeben 400 `invalid_query`.

Beim Öffnen der App die erste Seite laden und ältere Seiten bei Bedarf nachladen. Beim Aktualisieren nach `job_id` zusammenführen. Bereits bekannte offene Aufträge zusätzlich direkt abfragen, damit sie auch dann aktualisiert werden, wenn sie nicht mehr auf der ersten Seite liegen. Ausgabe-Cursor lokal pro Rechner und Auftrags-ID speichern; auf einem anderen Gerät ab Offset 0 beginnen. `device_id`/`device_name` bezeichnen die Herkunft, nicht den Zugriffsschutz. `action_name` wird bei neuen Aufträgen gespeichert; bei älteren Aufträgen wird der aktuelle Name oder die Kennung verwendet. Die Datenbankmigration erhält Aufträge, Kopplungen und Ausgaben.

## Status und Ausgabe

`GET /api/v1/jobs/{job_id}?offset=0`, für jedes aktiv gekoppelte Gerät. Polling beispielsweise alle 1–2 Sekunden, bei Netzfehlern mit wachsendem Abstand. 200:

```json
{
  "job_id":"6b60d474-4b9b-461e-841d-e27ecb0d1ea2",
  "sequence":42,
  "device_id":"cf3ca5a3-4f06-4532-8980-7da027bc4354",
  "device_name":"Galaxy S25",
  "action":"diagnose",
  "action_name":"Diagnose",
  "state":"succeeded",
  "created":1797422400.0,
  "started":1797422400.2,
  "finished":1797422402.3,
  "exit_code":0,
  "reason":null,
  "output_base64":"RGlhZ25vc2UgYWJnZXNjaGxvc3Nlbgo=",
  "offset":0,
  "next_offset":23,
  "output_size":23,
  "output_truncated":false
}
```

Zeitwerte sind Unix-Sekunden (UTC, mit Nachkommastellen). `started`, `finished`, `exit_code` und `reason` können `null` sein. `output_base64` sind maximal 65536 Bytes kombinierte stdout/stderr ab dem angeforderten Byteoffset. Reihenfolge entspricht dem gemeinsamen Prozessausgabestrom. `next_offset` für die nächste Abfrage übernehmen; `output_size` bezeichnet aktuell gespeicherte Bytes. Bis `next_offset == output_size` nachladen, auch bei abgeschlossenem Auftrag. Text streamend mit UTF-8-Decoder anzeigen, da Seiten mitten in einem Zeichen enden können; beliebige Binärdaten sind möglich. Die ersten 1048576 Bytes bleiben erhalten, danach `output_truncated=true`. Vorherige Seiten sind erneut abrufbar.

```bash
curl --cacert "$CERT" -sS "$BASE/api/v1/jobs/$JOB_ID?offset=0" \
  -H "Authorization: Bearer $TOKEN"
```

| state | Bedeutung |
|---|---|
| `queued` | Dauerhaft angenommen, wartet auf den einzelnen Worker. |
| `running` | Dauerhaft reserviert, Prozess wird gestartet oder läuft. |
| `succeeded` | Prozess beendet, Exit-Code 0. |
| `failed` | Prozess beendet mit anderem Exit-Code oder Start fehlgeschlagen. |
| `timed_out` | Worker-Zeitlimit überschritten, Prozessgruppe beendet. |
| `interrupted` | Worker-/Rechnerabbruch; tatsächliche Wirkung und Exit-Code unbekannt. Keine erneute Ausführung. |
| `cancelled` | Vor Ausführung durch Gerätewiderruf abgebrochen. |

Alle Zustände außer `queued`/`running` sind terminal. Negative Exit-Codes entsprechen POSIX-Signalen, etwa -9 für SIGKILL. Privilegierte Wrapper können eigene Codes liefern (GNU timeout: 124 bei dessen Zeitlimit); dann ist der Auftrag `failed`. Ein positives/negatives Exit-Ergebnis beschreibt den gestarteten Prozess, nicht zwangsläufig jede interne Skriptanweisung. Mögliche Gründe: `spawn_failed`, `action_removed`, `timeout`, `worker_restarted`, `device_revoked`, `permission_removed`.

Worker-/Rechner-Neustarts starten reservierte Aufträge nie erneut. Ein Absturz im Fenster zwischen Reservierung und Prozessstart kann dazu führen, dass ein Auftrag gar nicht startet und trotzdem `interrupted` wird. Dies vermeidet Doppelstarts. SQLite mit synchronen Commits ist die dauerhafte Quelle; keine Garantie gegen defekte Datenträger oder zurückgespielte alte Datenbanken.

## Widerruf

`DELETE /api/v1/devices/self` widerruft das eigene Token; 200 `{"revoked":true}`. Weitere Requests erhalten 401. Lokal kann der Administrator jedes Gerät per `heimnetz-remote-admin revoke UUID` widerrufen. Noch wartende Jobs werden `cancelled`, laufende Jobs laufen weiter. Beim Entziehen einzelner Aktionsfreigaben werden nur deren wartende Aufträge dieses Geräts abgebrochen (`permission_removed`); laufende Aufträge und der Zugriff auf bisherige Ergebnisse bleiben erhalten. Kein zusätzliches interaktives Linux-Konto nötig.

## Fehler und Grenzen

Fehler sind JSON, beispielsweise `{"error":"unauthorized","api_version":"v1"}`. Kein Fehler enthält Tokens oder interne Befehle.

| HTTP | Fehler |
|---|---|
| 400 | `invalid_body`, `invalid_job_id`, `invalid_offset`, `invalid_query` |
| 401 | `unauthorized` – Token fehlt, falsch oder widerrufen |
| 403 | `pairing_denied`, `action_denied`, `network_denied` |
| 404 | `not_found`, `job_not_found` – unbekannte Auftrags-ID |
| 409 | `id_conflict` – ID für andere Aktion vergeben; `action_in_progress` – anderer Auftrag derselben Aktion wartet/läuft |
| 415 | `json_required` |
| 429 | `queue_full` – 64 offene Jobs; dieselbe ID später erneut senden |
| 500 | `internal_error` |
| 507 | `job_capacity` – 1024 gespeicherte Jobs; lokale Administration erforderlich |

Nur IPv4, private Quellnetze gemäß Konfiguration; maximal 32 gleichzeitige Verbindungen, 10 Sekunden Socket-Timeout. Bei belegten Verbindungsslots wird die zusätzliche Verbindung geschlossen. Kein HTTP auf einem zweiten Port. Kein Ablauf authentifizierter Geräte-Token; Widerruf lokal oder durch das Gerät selbst. Zertifikatserneuerung erfordert bewusste neue Vertrauensbindung. Keine öffentliche Internetfreigabe vorausgesetzt.

## Optionale Systemaktionen

Lokal können `upgrade`, `shutdown` und `reboot` registriert und einzeln pro Gerät freigegeben werden. Sie erscheinen über die normale Aktionsliste; die Start-API bleibt unverändert. Bei `shutdown`/`reboot` vor dem Start eine Benutzerbestätigung vorsehen. Der nachfolgende Systemstopp kann die Speicherung des Auftragsergebnisses unterbrechen; nach erneutem Hochfahren ist daher auch `interrupted` mit unbekanntem Exit-Code möglich. Eine unterbrochene Verbindung nicht als erfolgreichen Abschluss interpretieren und niemals automatisch erneut starten.

## Web-Verwaltung ab Linux-Version 1.2.0

Unter `/admin/` steht eine separate Browserverwaltung bereit. Sie verwendet eine eigene Passwortanmeldung und Sitzungs-Cookies; Android nutzt weiterhin ausschließlich die API-v1-Geräte-Token. Die Web-Anmeldung ist von Geräte-Token und dem gemeinsamen API-Auftragsverlauf getrennt. Eigene normal privilegierte Skriptaktionen erscheinen wie andere Aktionen in der Aktionsliste.

Der QR-Code enthält dasselbe Bootstrap-JSON aus dem Abschnitt Vertrauensaufbau als UTF-8-Text. Keine URL-Kodierung, kein eigenes QR-Protokoll. Die Webverwaltung zeigt auch die manuelle JSON-Alternative. Android-Übergabe: [ANDROID-QR.md](ANDROID-QR.md).

Linux 1.3.1 startet nach Paketinstallation automatisch und bietet eine geschützte Browser-Ersteinrichtung. Diese ist von der Android-Gerätekopplung getrennt; deren API v1 bleibt unverändert. Der 24-Stunden-Einrichtungscode ist kein fünfminütiger Android-Kopplungscode.


## Android-Änderung für Linux 1.4.0

API-Basispfad, Kopplung, TLS-Prüfung, Aktionsliste und Ausgabeübertragung bleiben v1. Gegenüber 1.3.3 kommen `GET /api/v1/jobs`, Herkunfts-/Namens-/Sequenzfelder sowie der Fehler `action_in_progress` hinzu. Status und idempotente Wiederholung sind nun geräteübergreifend zugänglich. Die Android-App muss den gemeinsamen Verlauf vom Server laden und bei `queued`/`running` einen Spinner anzeigen; bei `action_in_progress` den referenzierten Auftrag öffnen. Ein Neustart der App erfordert keinen neuen Auftrag. Linux allein ändert noch keine Android-Ansicht.


## Abrufbarer OpenAPI-Vertrag ab Linux 1.5.0

`GET /api/v1/openapi.json` liefert OpenAPI 3.1.0 als JSON einschließlich Schemata, Authentifizierung, Endpunkten, Fehlern und Beispielen. `info.version` bezeichnet die Linux-Version, der API-Basispfad bleibt v1. Relative Server- und Dokumentationsadressen beziehen sich auf denselben HTTPS-Rechner; kein fester Hostname oder Projektpfad erforderlich. Import in OpenAPI-Werkzeuge oder Abruf durch den Android-Entwicklungsagenten möglich.

`GET /api/v1/API-v1.md` liefert dieses Dokument als UTF-8-Text. Beide Endpunkte benötigen keine Anmeldung und enthalten nur statische Beschreibungen, keine Geräte, Aufträge, Tokens oder Kopplungscodes. Die konfigurierte Quellnetz-Beschränkung gilt weiterhin. Unbekannte URL-Parameter werden mit 400 `invalid_query` abgelehnt. Alle Geräte- und Auftragsendpunkte bleiben authentifiziert. Links stehen unten auf der Web-Verwaltungsseite.

Beispiel für Arnold: `https://arnold:8743/api/v1/openapi.json`. Vor Nutzung das Serverzertifikat vertrauenswürdig prüfen; keine externe Internetverbindung erforderlich. Die maschinenlesbare Beschreibung ersetzt nicht die Umsetzung neuer Ansichten im Android-Code.


## Host-/MAC-Abfrage für Wake-on-LAN ab Linux 1.5.0

`GET /api/v1/host` benötigt ein gültiges Geräte-Token, keine zusätzliche Aktionsfreigabe. Die App kann nach Kopplung oder Verbindung unkonfigurierte WoL-Felder übernehmen. Die Abfrage liest lediglich Netzwerkdaten, führt kein Skript aus und erzeugt keinen Auftrag. 200, Beispiel mit erfundenen Adressdaten:

```json
{
  "api_version":"v1",
  "server_name":"arnold",
  "wake_on_lan":{
    "mac_address":"02:11:22:33:44:55",
    "interface":"enp6s0",
    "broadcast_address":"192.168.1.255",
    "selection":"connection"
  },
  "network_interfaces":[{
    "interface":"enp6s0",
    "mac_address":"02:11:22:33:44:55",
    "kind":"ethernet",
    "state":"up",
    "ipv4_address":"192.168.1.10",
    "broadcast_address":"192.168.1.255"
  }]
}
```

`network_interfaces` enthält physische Ethernet-/WLAN-Adapter mit gültiger aktueller MAC, keine Loopback-, Docker-, veth- oder sonstigen rein virtuellen Adapter. `kind` ist `ethernet` oder `wireless`, `state` der Linux-operstate; IPv4 und Broadcast können `null` sein. Die Liste kann leer sein. MACs sind kleingeschriebene Hex-Paare mit Doppelpunkten.

Der automatische Vorschlag wird über die lokale IPv4-Adresse dieser HTTPS-Verbindung einem aktiven physischen Adapter zugeordnet. Bei Bridge/Bond/VLAN werden physische Mitglieder berücksichtigt. Ist die Zuordnung nicht eindeutig oder nicht möglich (z. B. Loopback, mehrere aktive physische Mitglieder, nicht lesbare Netzwerkdaten), liefert `selection` den Wert `manual_required`; MAC, Interface und Broadcast im Vorschlag sind dann `null`. Die App bietet eine Auswahl aus der Adapterliste oder manuelle Eingabe an und verwendet keine zufällige erste MAC. Bestehende manuelle WoL-Einstellungen nicht ungefragt ersetzen.

Die MAC ist die aktuell konfigurierte Adresse und kann etwa durch WLAN-Randomisierung wechseln. Diese Abfrage aktiviert WoL weder in Firmware noch im Betriebssystem und behauptet keine WoL-/Wake-on-WLAN-Unterstützung. Die Android-App muss automatische Übernahme, Speicherung und Senden des Wake-Pakets separat implementieren; nach dem Ausschalten ist der Server selbst nicht erreichbar. Für reine Erreichbarkeitstests keine produktiven Rechner ausschalten. 401 bei fehlendem/falschem/widerrufenem Token; Quellnetzbeschränkung gilt.

## Anzeige am MediaPC (ab Linux 1.6)

Alle drei Endpunkte verwenden das gekoppelte Bearer-Token und erfordern die zusätzliche Gerätefreigabe `display_receive`. Ohne konfigurierte Anzeige antwortet die API mit 404. Ohne Gerätefreigabe antwortet sie mit 403 `display_denied`. Die Anzeigeübergabe erscheint außerhalb des gemeinsamen Skript-Auftragsverlaufs.

- `GET /api/v1/display` liefert `api_version`, `ready`, `types` und `max_bytes`. `ready` bedeutet, dass der autorisierte lokale Desktop-Empfänger kürzlich verbunden war.
- `PUT /api/v1/display/{id}` nimmt eine vom Client erzeugte UUID mit festem `Content-Length` an. Der Body ist entweder ein HTTP(S)-Link als UTF-8 `text/uri-list` (eine Adresse, bis 4096 Byte) oder die unveränderte Datei als JPEG, PNG, GIF, WebP oder PDF (bis 32 MiB). Die Dateisignatur muss zum Typ passen. Die Antwort ist 202 oder 200 bei Wiederholung einer angenommenen eigenen ID.
- `GET /api/v1/display/{id}` liefert dem Absender `id`, `state` und `reason`. Die Zustände sind `queued`, `opening`, `opened` und `failed`. `opened` bestätigt die Übergabe an den Desktop-Öffner. Der Client erzeugt nach einer verlorenen Antwort keine neue ID automatisch.

Links und Dateien werden weder in die Skript-Auftragsdatenbank geschrieben noch protokolliert. Der API-Dienst prüft am lokalen Unix-Socket den Linux-Benutzer des Empfängers. Wartende Daten werden bei Ablauf verworfen. Ein Neustart des API-Dienstes verwirft dessen Anzeige-Warteschlange und Statusdaten. Kopien beim Empfänger werden nach spätestens 30 Minuten im laufenden Betrieb entfernt.
