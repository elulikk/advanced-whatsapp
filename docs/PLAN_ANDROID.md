# Plan Android — Advanced WhatsApp

Plan para mejorar mucho la app de Android (`android/`, Kotlin/Compose + Node embebido con `gateway/server.js`).
Directiva: **performance primero, optimizar sin sacar funciones**. Es solo el plan: nada de esto está implementado.

Base relevada: versión **0.6.9** (`versionCode 18`), ~17 000 líneas de Kotlin, `compileSdk/targetSdk 34`, Kotlin 2.0.21,
Compose BOM 2024.09, `nodejs-mobile` 18.20.4. Fecha del relevamiento: 2026-12-15.

---

## 1. Diagnóstico

### Lo que ya está bien (no tocar sin motivo)

- Gateway en proceso `:node` aparte, servicio en primer plano, watchdog que mata y reinicia Node si no responde.
- Webhook con token, cuerpo incompleto → 500 para que el gateway reintente (nada se pierde).
- Notificaciones con `MessagingStyle`, Responder, Marcar leído, accesos directos de conversación, canal silencioso para ráfagas.
- Muchas funciones de la PC ya portadas: IA (resúmenes, transcripción, pulir, psico, «lo que te perdiste»…), copias de
  seguridad, exportar chat, bloqueo de chats y de app, plantillas `/atajo`, respuestas automáticas, encuestas,
  envío masivo, programados con repetición, stickers, carpetas/pestañas, estadísticas, widget de sin leer, sincronización con la PC.
- Actualizador por GitHub Releases con verificación SHA-256 y chequeo cada 3 h.
- R8 en release, APK por ABI, base SQLite en WAL con índices básicos.

### Qué anda flojo

| Área | Problema concreto | Dónde |
|---|---|---|
| **Rendimiento** | El chat abierto recarga **todos** los mensajes cargados (hasta `limit`, que crece al paginar) y llama a `markRead` (HTTP al gateway) **por cada** evento de `Db.changes` del chat, sin debounce (`collect`, no `collectLatest`). Una ráfaga de tildes = N recargas + N POST. | `ui/ChatScreen.kt:314-322` |
| | La lista de chats se recarga entera ante cualquier cambio (también tildes de estado), recalcula «sin responder» de 60 chats, hace 1 consulta por carpeta y arranca con **dos** recargas en paralelo (dos `LaunchedEffect`). | `ui/ChatListScreen.kt:125-185` |
| | Búsqueda global con `LIKE` sobre todos los mensajes (sin FTS). Sin índice para pendientes de transcribir/leer (`media_type`) ni para no leídos (`chat_jid, from_me, status`). | `data/Db.kt` |
| | Sin Baseline Profile: el arranque y el primer scroll compilan en caliente. | `app/build.gradle.kts` |
| **Batería** | `keepCpuAwake` viene **prendido por defecto** y toma un `PARTIAL_WAKE_LOCK` sin tiempo límite. Es lo que más batería gasta. | `Prefs.kt:301`, `gateway/GatewayService.kt:applyWakeLock` |
| | Watchdog consulta `/status` por HTTP cada 30 s aunque el gateway ya avisa los cambios de conexión por webhook. | `GatewayService.watchdog` |
| | `syncFullHistory: true`: al vincular baja todo el historial; en el celu es mucho CPU, disco y batería. | `gateway/server.js:1184` |
| **Estabilidad** | `gateway.log` crece **sin límite** en la carpeta privada (se abre con `flags:'a'` y nunca rota); además todo va duplicado a logcat. | `gateway/server.js:48-57`, `cpp/node_bridge.cpp` |
| | Sin callback de red: al volver el wifi/datos el gateway espera su backoff (hasta 60 s) para reconectar. | — |
| | `libnode.so` alineada a 4 KB: en celulares con páginas de 16 KB (Android 15+, equipos nuevos) puede no arrancar. | `README.md` (limitaciones) |
| | Node 18 + polyfills para Baileys 7: una actualización de Baileys puede romper Android sin que nada lo detecte (el CI no prueba el gateway con Node 18). | `node/android_main.mjs`, `.github/workflows/android.yml` |
| | El CI compila pero **no corre** `testDebugUnitTest`. | `.github/workflows/android.yml` |
| **Errores tragados** | **142** `runCatching { … }` y 39 `getOrNull()`; solo **14** llamadas a `Log`. Los errores desaparecen; no hay archivo de log de la app ni forma de verlos sin adb. | todo `app/src/main/java` |
| **UX** | No hay «Acerca de» ni changelog (regla de Tiniebla Studio), ni «Tiniebla Studio» en ningún lado. | — |
| | El borrador de cada chat se pierde al salir del chat (`remember` en el composable). | `ui/ChatScreen.kt:164` |
| | No se puede compartir hacia la app (Compartir › Advanced WhatsApp) ni abrir enlaces `wa.me`. | `AndroidManifest.xml` |
| | El actualizador baja recién al tocar el botón, dentro de Ajustes; no hay aviso en la lista de chats ni «Novedades» al abrir la versión nueva. Con Play Protect rechazando el APK (desde 0.6.4) el botón termina en un error confuso. | `data/Updater.kt`, `ui/UpdateSettings.kt` |

### Qué le falta respecto de la PC

| Función de la PC | Android | Prioridad |
|---|---|---|
| Logs por día + consola de logs (`app/logger.py`, `ui/log_console.py`) | No | **Alta** (fase 0) |
| Borradores por chat (`app/drafts.py`, `borradores.json`) | No | Alta |
| Enlaces `wa.me` / `whatsapp://` con texto como borrador (`app/wa_links.py`) | No | Alta |
| Acerca de + changelog + actualizador estilo ERIK (`actualizador.py`, `ui/dialogo_actualizar.py`) | Parcial | Alta |
| Tags de chats (`app/tags.py`, `ui/tag_widgets.py`) | No | Media |
| Álbumes (fotos seguidas como un solo mensaje, `app/albums.py`) | No | Media |
| Publicar estados y estados programados (`ui/status_view.py`; la cola ya vive en el gateway) | Solo ver | Media |
| Registro de uso y costo de IA (la PC lo está sumando en esta tanda) | No | Media |
| Leer texto de fotos sin IA (OCR local) | Solo con IA (`ai/ImageReader.kt`) | Media |
| Panel de info de contacto / notas (`ui/contact_info_panel.py`, `notes_dialog.py`) | Parcial (`ContactEditDialog`) | Baja |
| Vista de almacenamiento (`ui/storage_view.py`) | Parcial (`MediaCleanup`) | Baja |
| Fotos de perfil de grupos | No | Baja |

---

## 2. Fases

Orden por impacto/esfuerzo. Cada fase cierra con versión nueva (subir `versionCode`/`versionName` en
`app/build.gradle.kts`), su entrada en el changelog y el APK que arma GitHub Actions **solo cuando el usuario lo pida**.

Pruebas comunes a todas las fases:

```powershell
cd android; .\gradlew.bat testDebugUnitTest
node --check gateway/server.js
```

En el celu (por adb, porque Play Protect rechaza el APK): instalar con `INSTALAR_EN_CELULAR.bat` y mirar
`adb logcat -s AWGateway GatewayService Webhook AwLog`.

---

### Fase 0 — Ver lo que pasa (logs, errores, Acerca de) · esfuerzo bajo · impacto alto

Va primero porque sin registro no se puede medir ninguna de las mejoras de rendimiento y batería que siguen.

**0.1 Logs por día con la misma estructura que la PC**
- Nuevo `data/AwLog.kt`: `AwLog.e/w/i(tag, msg, throwable?)` escribe en `filesDir/data/logs/AAAA/MM_MES/DD.txt`
  (mismo esquema que `app/logger.py`), con hora en cada línea, y también a logcat. Escritura en un hilo único con cola
  (sin bloquear la UI), mismo mensaje repetido como mucho 1 vez por minuto con la cuenta de los salteados, días de más
  de 60 se borran solos (en `GatewayService`, junto al mantenimiento que ya corre a los 60 s).
- `App.onCreate`: `Thread.setDefaultUncaughtExceptionHandler` que anota el crash (con stack) antes de pasar al handler
  original. Lo mismo en el proceso `:node` para errores de Kotlin antes de arrancar Node.
- `gateway.log`: **rotarlo desde Kotlin**, sin tocar `server.js`: en `NodeService.start()`, antes de arrancar Node, si
  `gateway.log` es de otro día o pasa de 5 MB, moverlo a `logs/AAAA/MM_MES/DD_gateway.txt`. (Si más adelante la PC rota
  el log del gateway por día dentro de `server.js`, se usa eso y se saca la rotación de Kotlin.)
- Archivos: `data/AwLog.kt` (nuevo), `App.kt`, `gateway/NodeService.kt`, `gateway/GatewayService.kt`.
- Riesgo: escribir mucho al disco con un error en bucle → lo frena el límite por minuto. Datos personales en el log →
  no anotar textos de mensajes, solo ids y errores (misma regla que la PC).
- Prueba: `AwLogTest` (ruta del día, dedupe por minuto, borrado de viejos con un `Clock` inyectable). En el celu:
  `adb shell run-as com.advancedwhatsapp.app ls files/data/logs/2026/` y forzar un error (modo avión + enviar).

**0.2 No tragar errores**
- Helper `inline fun <T> logged(where: String, block: () -> T): T?` (= `runCatching` + `AwLog.w` con el lugar) y
  reemplazar los 142 `runCatching` que hoy descartan el error. Los que son esperables y frecuentes (p. ej. borrar un
  archivo que ya no existe) quedan como están pero con comentario de por qué.
- Webhook: las conexiones fallidas, JSON inválido y errores de `handle` ya usan `Log`; pasarlos a `AwLog`.
- `NoSwallowedErrorsTest`: test unitario que recorre `src/main/java` y falla si aparece `runCatching {` cuyo resultado no
  se usa ni se registra (lista blanca explícita en el test). Así no vuelven.
- Archivos: casi todos; empezar por `gateway/`, `notify/`, `data/Backup.kt`, `data/Sync.kt`, `ai/`.
- Riesgo: cambiar el flujo por accidente (que algo que antes seguía ahora corte) → el helper devuelve `null` igual que
  `getOrNull()`; reemplazo mecánico, revisar diff por archivo.

**0.3 Visor de logs dentro de la app**
- Pantalla `ui/LogScreen.kt` (Ajustes › Acerca de › Ver registro): último día por defecto, selector de día, filtro
  Todo / Solo errores / Gateway, búsqueda, autoscroll, «Compartir» (FileProvider; ya está en `res/xml/file_paths.xml`)
  y «Copiar». Lectura en `Dispatchers.IO`, `LazyColumn` con las últimas 3000 líneas (como `MAX_EN_MEMORIA` de la PC).
- Archivos: `ui/LogScreen.kt` (nuevo), `ui/MainActivity.kt` (ruta `logs`), `res/xml/file_paths.xml`.
- Prueba: abrirla con un día de 5 MB y verificar que no se traba (perfilar con `adb shell dumpsys gfxinfo`).

**0.4 «Acerca de» + changelog (regla Tiniebla Studio)**
- Pantalla `ui/AboutScreen.kt`: nombre, versión (`BuildConfig.VERSION_NAME` + `versionCode`), versión del gateway y de
  Baileys (de `/status`), **Tiniebla Studio**, San Martín de los Andes, Argentina, logo, licencias de terceros,
  «Ver registro», «Novedades».
- Changelog: `app/src/main/assets/CHANGELOG.md` (en español, por versión, el mismo texto que va al release de GitHub).
  Al abrir por primera vez una versión nueva, diálogo «Novedades de la X.Y.Z» (guarda `Prefs.lastSeenVersion`).
- Archivos: `ui/AboutScreen.kt`, `ui/SettingsScreen.kt`, `assets/CHANGELOG.md`, `Prefs.kt`, `ui/MainActivity.kt`.
- Prueba: test de parseo del changelog (sección de una versión). En el celu: instalar encima y ver el diálogo una sola vez.

**0.5 CI que prueba lo que compila**
- `.github/workflows/android.yml`: correr `testDebugUnitTest` antes de `assembleRelease`.
- Test de humo del gateway con Node 18: job con `actions/setup-node@v4` (18.20.x), `npm ci` en `gateway/` y
  `node android/app/src/main/node/android_main.mjs` con `ADVANCEDWHATSAPP_DATA_DIR` temporal y un flag/variable que haga
  salir apenas cargó Baileys y abrió el puerto (requiere 3 líneas en `server.js`, coordinarlo con la sesión de la PC).
  Detecta que una versión nueva de Baileys pida algo que Node 18 no tiene **antes** de mandar un APK roto.
- Riesgo: el workflow publica el APK; no cambiar la parte de firma/publicación.

---

### Fase 1 — Rendimiento y batería · esfuerzo medio · impacto muy alto

**1.1 Chat abierto: recargas con debounce e incrementales**
- `ChatScreen`: `collect` → `collectLatest` con `delay(120)`; `markRead` solo si `Db` dice que hay entrantes sin leer
  (consulta local barata) y como mucho 1 vez cada 2 s.
- Eventos tipados en `Db.changes`: hoy emite solo el jid. Pasar a `sealed interface DbChange { Message(jid,id), Status(jid,id),
  Reaction(jid,id), Chat(jid), Bulk }`. Para `Status`/`Reaction` se actualiza el ítem en memoria (una consulta por id);
  para `Message` nuevo se trae solo lo más nuevo que el último cargado; `Bulk`/`Chat` recarga completa como hoy.
- `Message`/`Chat` como `@Immutable` (ya son `data class` con `List`; Kotlin 2.0.21 tiene strong skipping, pero
  marcarlas evita recomposiciones de `MessageBubble` por la lista de reacciones).
- Archivos: `data/Db.kt`, `ui/ChatScreen.kt`, `ui/MessageBubble.kt`, `gateway/WebhookServer.kt` (emite el tipo correcto).
- Riesgo: un evento mal tipado deja un tilde o una reacción sin actualizar → `Bulk` como red de seguridad cada vez
  que vuelve el chat al frente.
- Prueba: test de la función pura que aplica un `DbChange` a una lista. En el celu: chat con 600 mensajes cargados,
  mandar 20 mensajes seguidos desde otro teléfono y mirar `adb shell dumpsys gfxinfo com.advancedwhatsapp.app` (frames
  lentos antes/después) y contar POST `/read` en `gateway.log`.

**1.2 Lista de chats: una recarga, la mitad de consultas**
- Unificar los dos `LaunchedEffect` que recargan al arrancar (`ChatListScreen.kt:156` y `:177`).
- Ignorar `DbChange.Status`/`Reaction` (no cambian la lista); `Message` de un chat → recargar solo ese chat y reordenar.
- «Sin responder» (`SmartFeatures.needsReplyJids`) y contadores de carpetas: cachear por chat y recalcular solo los chats
  que cambiaron; contadores de carpetas en una sola consulta con `GROUP BY` en lugar de una por carpeta.
- Archivos: `ui/ChatListScreen.kt`, `data/Organization.kt`, `ai/SmartFeatures.kt`.
- Prueba: `OrganizationTest`/`SmartFeaturesTest` extendidos; en el celu, ráfaga de historial al reconectar sin tirones.

**1.3 Base de datos**
- Migración `SQLiteOpenHelper` v4 → v5:
  - `CREATE INDEX idx_messages_unread ON messages(chat_jid, from_me, status)`.
  - `CREATE INDEX idx_messages_media ON messages(media_type, timestamp)` (pendientes de transcribir/leer fotos).
  - Tabla FTS4 `messages_fts(text, transcript, image_ocr)` con triggers, para `searchMessages` y la búsqueda por
    significado de SmartFeatures. Se llena en segundo plano por tandas (no en la migración, que corre al abrir).
- `PRAGMA synchronous=NORMAL` (seguro con WAL) en `onConfigure`; `optimize` diario en el mantenimiento.
- Archivos: `data/Db.kt`, `ai/SmartFeatures.kt`.
- Riesgo: migración en un celu con 200 000 mensajes → índices en la migración (rápidos), FTS en segundo plano con barra
  en la búsqueda («indexando…») hasta que termine. Probar la migración con una copia real de `magsapp.db`.
- Prueba: test JVM no alcanza (SQLite de Android); usar `adb shell run-as … sqlite3` con `EXPLAIN QUERY PLAN` y medir
  la búsqueda antes/después con la base real.

**1.4 Batería: modo de conexión inteligente** (sin sacar la opción actual)
- Hoy: wakelock permanente prendido por defecto. Propuesta: tres modos en Ajustes › Conexión:
  - **Instantáneo** (el de hoy): wakelock permanente.
  - **Equilibrado** (nuevo default, tras medir): sin wakelock con la pantalla apagada; la app sigue exenta de
    optimización de batería y en primer plano, y un `AlarmManager.setExactAndAllowWhileIdle` cada ~5 min despierta,
    toma un wakelock de 20 s para que Baileys mande su keepalive y reciba lo pendiente.
  - **Ahorro**: como hoy con `keepCpuAwake` apagado.
- Watchdog: con estado `connected` y pantalla apagada, cada 120 s (no 30 s); el estado real llega igual por webhook.
- Archivos: `Prefs.kt`, `gateway/GatewayService.kt`, `ui/SettingsScreen.kt`, nuevo `gateway/KeepAliveAlarm.kt`.
- Riesgo: mensajes con demora en Doze profundo. Por eso **no se cambia el default sin medir**.
- Prueba (en el celu, una noche por modo):
  `adb shell dumpsys batterystats --reset` → dejar 8 h → `adb shell dumpsys batterystats com.advancedwhatsapp.app`;
  demora de entrega con `adb shell dumpsys deviceidle force-idle` y un mensaje desde otro teléfono.

**1.5 Historial al vincular**
- Variable `ADVANCEDWHATSAPP_HISTORY` (`full` | `recent`) que `server.js` lee para `syncFullHistory`/`shouldSyncHistoryMessage`
  (sin valor = como hoy, la PC no cambia). Android ofrece «Historial: último año / todo» en la vinculación.
- Archivos: `gateway/server.js` (coordinar con la sesión que lo está editando), `gateway/NodeService.kt`, `ui/LinkScreen.kt`.
- Prueba: vincular en el emulador x86_64 con una cuenta de prueba y medir tiempo/tamaño de la base.

**1.6 Arranque y scroll: Baseline Profile + dependencias al día**
- Módulo `:baselineprofile` (Macrobenchmark) que recorre: abrir app → lista → chat → scroll → volver. Genera
  `baseline-prof.txt` que se empaqueta con `androidx.profileinstaller`. Suele dar 20–30 % menos de arranque en frío.
- Subir Compose BOM (2024.09 → la última estable), AGP 8.5 → 8.7+, Coil 2 → 3 (caché de disco y memoria más eficiente,
  con `crossfade` apagado en las burbujas).
- Coil: `ImageLoader` único con caché de memoria del 15 % y de disco en `cacheDir` (hoy cada pantalla puede crear el suyo:
  verificar en `ui/Common.kt`).
- Riesgo: Coil 3 cambia paquetes; hacerlo en un PR aparte.
- Prueba: `adb shell am start -W -n com.advancedwhatsapp.app/.ui.MainActivity` (TotalTime) antes/después, 10 veces.

---

### Fase 2 — Estabilidad y reconexión · esfuerzo medio · impacto alto

**2.1 Reconectar apenas vuelve la red**
- `ConnectivityManager.registerDefaultNetworkCallback` en `GatewayService`: en `onAvailable`, si la conexión no está
  `connected`, `POST /reconnect-now` → el gateway corta el backoff y reconecta ya. Ruta nueva en `server.js` detrás del
  middleware de token (sirve también a la PC con `NotifyAddrChange` si se quiere).
- Archivos: `gateway/GatewayService.kt`, `data/Actions.kt`, `gateway/server.js`.
- Prueba: `adb shell cmd connectivity airplane-mode enable` / `disable` y medir segundos hasta «Conectado».

**2.2 Páginas de 16 KB**
- Compilar `libnode.so` con `-Wl,-z,max-page-size=16384` (o usar un release de nodejs-mobile que ya lo traiga) y
  `useLegacyPackaging` alineado. Verificar con `zipalign -c -P 16 -v 4 app-release.apk` y en el emulador de 16 KB
  (imagen «16k page size» de Android 15).
- Riesgo: alto si hay que compilar nodejs-mobile; investigar primero si hay binario listo.

**2.3 targetSdk 35**
- Subir `compileSdk/targetSdk` a 35: edge-to-edge obligatorio (revisar barras en todas las pantallas), back predictivo,
  revisar que el FGS `specialUse` siga arrancando desde `BOOT_COMPLETED` (en 15 no está restringido, pero probarlo).
- Archivos: `app/build.gradle.kts`, `ui/*` (insets), `AndroidManifest.xml`.
- Prueba: reiniciar el celu y ver que se conecta solo; todas las pantallas con teclado abierto.

**2.4 Salud del proceso Node**
- El watchdog hoy mata Node a los 15 fallos × 4 s. Sumar: si Node se reinicia más de 3 veces en 10 min, notificación
  «El servicio de WhatsApp se reinicia seguido» con botón «Ver registro» (fase 0).
- Registrar en `AwLog` cada reinicio con el motivo (no responde / terminó con código X).
- Archivos: `gateway/GatewayService.kt`, `gateway/NodeService.kt`, `notify/Notifier.kt`.
- Prueba: `adb shell kill <pid de :node>` repetido; ver la notificación y el log.

---

### Fase 3 — Actualizador estilo ERIK · esfuerzo medio · impacto alto

Hoy busca cada 3 h y avisa, pero baja recién al tocar el botón en Ajustes. Estilo ERIK: buscar solo, **preparar sin
cortar el uso**, botón «Actualizar Advanced WhatsApp» con progreso y novedades; si algo falla, queda como estaba.

- **Preparar en segundo plano**: al encontrar versión nueva, bajarla con Wi-Fi (o datos si el usuario lo permite) en el
  hilo del chequeo, verificar tamaño + SHA-256 y dejarla lista en `cacheDir/updates`. Si falla, se reintenta en el próximo
  chequeo; nada cambia en la app.
- **Aviso visible**: banner arriba de la lista de chats «Advanced WhatsApp X.Y.Z está lista · Actualizar» (además de la
  notificación que ya existe). Diálogo con novedades (cuerpo del release) y botón con progreso.
- **Instalar con `PackageInstaller` (sesión)** en vez de `ACTION_VIEW`: mejor manejo de errores (el resultado vuelve
  por `PendingIntent`, se puede mostrar «Play Protect bloqueó la instalación» en lugar de un error genérico). Con
  Android 12+ y la app como instaladora registrada, `setRequireUserAction(USER_ACTION_NOT_REQUIRED)` permite actualizar
  sin confirmar desde la segunda actualización.
- **Play Protect**: detectar el rechazo y mostrar la salida concreta: «Instalala desde la PC con INSTALAR_EN_CELULAR.bat»
  (o apagar el análisis un rato, como hoy). Investigar por qué lo marca (firma de depuración + `REQUEST_INSTALL_PACKAGES`
  + acceso a notificaciones) y seguir la verificación de desarrolladores de Google para apps fuera de Play.
- **Novedades al abrir** la versión nueva (de fase 0.4).
- Archivos: `data/Updater.kt`, `ui/UpdateSettings.kt`, `ui/ChatListScreen.kt` (banner), `notify/Notifier.kt`,
  `App.kt` (chequeo; evaluar `WorkManager` periódico para que siga aunque Android mate el proceso).
- Riesgo: bajar 60–80 MB por datos móviles sin querer → por defecto solo Wi-Fi (`NetworkCapabilities.NET_CAPABILITY_NOT_METERED`).
- Prueba: `UpdaterTest` (selección de asset, versiones, SHA); release de prueba `android-v0.0.0-test` en un repo
  de prueba (configurable con `Prefs.updateRepo`) e instalar encima en el celu.

---

### Fase 4 — Integración con Android · esfuerzo bajo/medio · impacto alto en el uso diario

**4.1 Abrir enlaces `wa.me` / `whatsapp://` en la app (con el texto como borrador)**
- `AndroidManifest.xml`: `intent-filter` `VIEW` + `BROWSABLE` para `https://wa.me/*`, `https://api.whatsapp.com/send*`,
  `https://web.whatsapp.com/send*` y `whatsapp://send`.
- `data/WaLinks.kt`: traducción de `app/wa_links.py` (mismas formas y casos de prueba → `WaLinksTest`). Abre el chat del
  número (o «Nuevo chat» si no viene número) con el texto en el borrador, **sin enviar**.
- Android 12+: los `https` de dominios ajenos no se pueden verificar; el usuario tiene que habilitarlos en «Abrir de forma
  predeterminada». Botón en Ajustes que abre `Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS` con la explicación.
  `whatsapp://` puede mostrar el selector si está la app oficial (esperable).
- Archivos: `AndroidManifest.xml`, `data/WaLinks.kt`, `ui/MainActivity.kt` (`onCreate`/`onNewIntent`), `ui/ChatScreen.kt`.
- Prueba: `adb shell am start -a android.intent.action.VIEW -d "https://wa.me/5491112345678?text=Hola%20prueba"`.

**4.2 Borradores por chat que sobreviven**
- `data/Drafts.kt` con el mismo formato que la PC (`borradores.json`, escritura atómica `.tmp` + rename, tope de 20 000
  caracteres). Se guarda con debounce de 800 ms mientras escribís y al salir del chat.
- Lista de chats: «Borrador: …» en lugar del último mensaje (como la PC). Sumar la sección a las copias (`BackupSections.kt`).
- Prueba: `DraftsTest`; en el celu, escribir, salir, matar la app (`adb shell am force-stop`) y volver.

**4.3 Compartir hacia Advanced WhatsApp**
- `intent-filter` `SEND`/`SEND_MULTIPLE` (texto, imágenes, videos, archivos) → selector de chat (reusar `ForwardUi.kt`)
  y vista previa antes de mandar. Accesos directos de compartir (Direct Share) con los chats recientes: ya se publican
  shortcuts de conversación en `Notifier.publishShortcut`, sumarles la categoría de share.
- Archivos: `AndroidManifest.xml`, `ui/MainActivity.kt`, `ui/ForwardUi.kt`, `res/xml/shortcuts.xml` (nuevo).
- Prueba: compartir una foto desde la galería y un link desde Chrome.

---

### Fase 5 — IA · esfuerzo medio · impacto medio

**5.1 Registro de uso y costo de IA**
- En `AiService.execute` (punto único de salida) leer el uso que devuelve cada proveedor: OpenAI/Groq `usage`,
  Gemini `usageMetadata`, Claude `usage`; Whisper por segundos de audio. Cada llamada lleva la función que la pidió
  (resumen, transcripción, pulir, leer foto, psico, smart…).
- Guardar en `data/uso_ia.db`, **una SQLite aparte igual a la de la PC** (`app/ai/usage.py`): función, proveedor,
  modelo, tokens, costo estimado, demora y si salió bien; mismos nombres de función (`resumir`, `pulir`, `sugerir`,
  `lo_que_te_perdiste`, `traducir`, `buscar`, `analizar`, `leer_imagen`, `transcribir`, `prueba`, `otra`). Precios en USD
  por millón de tokens («modelo = entrada, salida», como `[IA_COSTOS]` de la PC); un modelo sin precio queda con costo
  desconocido, no se inventa. Anotar nunca falla ni frena: si no se puede, queda en `AwLog`.
- Pantalla «Uso de IA»: hoy / mes / por proveedor / por función, costo estimado en USD, aviso opcional al pasar un tope.
- Archivos: `ai/AiService.kt`, todos los llamadores de `ai/` (pasar la función), `ai/AiUsage.kt` (nuevo), `ui/AiUsageScreen.kt`,
  `data/BackupSections.kt` (incluir `uso_ia.db` en las copias).
- Riesgo: cambiar firmas de muchos métodos → parámetro con valor por defecto `"otro"`.
- Prueba: `AiUsageTest` (parseo de las 4 respuestas de ejemplo, suma por mes, costo).

**5.2 Leer texto de fotos sin IA (ML Kit, en el celu)**
- ML Kit Text Recognition v2 (`play-services-mlkit-text-recognition`, el modelo lo baja Play Services: casi no suma al
  APK). Botón «Leer texto (sin IA)» en la foto y opción «leer solas las fotos al bajarlas» **gratis** (sin cuota) que
  completa `image_ocr`; la lectura con IA (descripción) queda como está.
- El texto entra al índice FTS (fase 1.3): buscar «CBU» o «dirección» encuentra la foto.
- Archivos: `app/build.gradle.kts`, `ai/ImageReader.kt`, `ui/ImageReadUi.kt`, `Prefs.kt`.
- Riesgo: celulares sin Play Services → ocultar la opción (`GoogleApiAvailability`); si se quiere que ande sin Play
  Services, la variante empaquetada suma ~4 MB por ABI.
- Prueba: foto de un ticket en el emulador; `ImageReaderTest` para la elección IA / local.

**5.3 Transcripción sin clave (investigar)**
- Hoy necesita Groq u OpenAI. Evaluar `whisper.cpp` (modelo tiny/base cuantizado, ~40–75 MB) como opción descargable
  para transcribir sin internet ni cuota. Solo prototipo: medir tiempo por minuto de audio en el celu antes de decidir.

---

### Fase 6 — Paridad con la PC · esfuerzo medio/alto · impacto medio

1. **Publicar estados** (texto, foto, video) y **estados programados**: la cola ya vive en el gateway; Android solo
   necesita la UI (`ui/StatusScreen.kt`) y las llamadas en `data/Statuses.kt`. Prueba: publicar y verlo desde otro teléfono.
2. **Tags de chats**: mismas tablas `tags`/`chat_tags` que la PC (para que la sincronización los lleve). Chips en la lista
   y filtro. Archivos: `data/Db.kt` (migración), `data/Organization.kt`, `ui/OrganizationUi.kt`.
3. **Álbumes**: traducir `app/albums.py` (función pura → `AlbumsTest`) y agrupar en `ChatScreen` en una grilla 2×2.
4. **Fotos de perfil de grupos**: pedirlas al gateway con la misma cola de avatares (limitada para no gastar datos).
5. **Panel de contacto**: notas, multimedia, chats en común, bloqueos, en una hoja inferior.
6. **Vista de almacenamiento**: cuánto ocupa cada chat y borrar por tipo (reusa `MediaCleanup.kt`).

---

### Fase 7 — Pulido de UX · esfuerzo bajo · impacto medio

- Notificaciones: miniatura de la foto en `MessagingStyle` (`setData(mime, uri)`), respuestas rápidas con plantillas
  propias, sonido por chat (canal de conversación, que Android ya permite al haber shortcuts).
- Animaciones de entrada de mensajes y `animateItem()` en las listas (barato con Compose nuevo).
- Diseño para tablets/plegables: lista + chat lado a lado con `WindowSizeClass`.
- Accesibilidad: `contentDescription` en todos los íconos, tamaños de toque de 48 dp.

---

## 3. Resumen de prioridades

| # | Fase | Esfuerzo | Impacto | Toca `gateway/server.js` |
|---|---|---|---|---|
| 0 | Logs por día, no tragar errores, visor, Acerca de + changelog, CI con tests | Bajo | Alto | Solo el humo del CI (opcional) |
| 1 | Recargas incrementales, índices + FTS, batería, historial, Baseline Profile | Medio | Muy alto | Sí (1.5) |
| 2 | Reconexión por red, 16 KB, targetSdk 35, salud de Node | Medio | Alto | Sí (2.1) |
| 3 | Actualizador estilo ERIK con PackageInstaller | Medio | Alto | No |
| 4 | `wa.me`, borradores, compartir hacia la app | Bajo/Medio | Alto | No |
| 5 | Uso y costo de IA, OCR con ML Kit, Whisper local (investigar) | Medio | Medio | No |
| 6 | Estados, tags, álbumes, grupos, contacto, almacenamiento | Medio/Alto | Medio | No (usa lo existente) |
| 7 | Pulido de UX | Bajo | Medio | No |

**Primer paso recomendado:** fase 0.1 + 0.2 (`AwLog` con logs por día, crash handler, rotación de `gateway.log` y
reemplazo de los `runCatching` que tragan errores), porque es barata, no toca el gateway y deja medir todo lo de la
fase 1. Enseguida 1.1 y 1.2 (debounce y recargas incrementales), que son las que más se notan al usar la app.

**Coordinación con la PC:** los cambios a `gateway/server.js` (1.5, 2.1 y el humo del CI) se hacen cuando termine la
sesión que lo está editando, y tienen que mantener la compatibilidad con Android (`ADVANCEDWHATSAPP_DATA_DIR`, sin
sharp/jimp). Los formatos de `borradores.json`, `uso_ia.db` y los logs por día se copian de la PC para que las copias y
la sincronización los compartan.
