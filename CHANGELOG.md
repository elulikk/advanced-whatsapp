# Changelog

## Sin publicar

### Emojis al escribir `:palabra` (PC)
- Escribiendo `:risa`, `:corazon`, `:pulgar`… aparece sobre el campo de mensaje la lista de emojis que coinciden
  (primero los que usás). ↑/↓ para moverte, Enter o Tab para ponerlo, Esc para cerrarla. No molesta con horas («10:30») ni enlaces.

### Buscar mensajes en todos los chats (PC)
- El buscador de la lista (Ctrl+K) ahora muestra, debajo de los chats, los **mensajes** de cualquier conversación o grupo que
  contienen lo escrito (también en transcripciones y texto leído de fotos, sin distinguir acentos). Un clic abre el chat en
  ese mensaje con la palabra marcada. Los chats bloqueados no se buscan.

### Formato de texto en los mensajes (PC)
- *Negrita*, _cursiva_, ~tachado~ y monoespaciado se ven como en el celular, en vez de con los
  símbolos sueltos; la lista de chats y las citas los muestran limpios. «Copiar» sigue copiando el texto tal cual se escribió.

### Nuevo (PC, 1.1.0): lo mejor de ERIK
- **Abrir los enlaces de WhatsApp en la app**: un «Enviar WhatsApp» de una página (`wa.me`, `api.whatsapp.com`,
  `whatsapp://send`) abre el chat de ese número en Advanced WhatsApp con el texto del enlace como borrador, para
  revisarlo antes de mandarlo (si el celular argentino viene sin el 9, se lo agrega). Se activa sola si ninguna otra app
  tomó esos enlaces; si no, en Ajustes › Notificaciones y Windows › «Abrir los enlaces de WhatsApp con Advanced WhatsApp».
- **Leer el texto de una foto sin IA**: «Solo el texto, sin IA» en cada foto usa el lector que trae Windows: gratis,
  sin conexión y sin que la foto salga de la PC. Sin clave de IA con visión, «Leer imagen» también lo usa, y si la IA
  falla (cuota, red) el texto se lee igual.
- **Uso y costo de la IA** (Ajustes › Inteligencia artificial): cuántas llamadas, tokens, costo estimado y demora por
  función (resumir, pulir, traducir, leer fotos, transcribir…) y por modelo, en el período que elijas. El precio de
  cada modelo se carga ahí mismo; sin precio no se inventa el costo.
- **Registro (logs) por día y consola de logs**: Acerca de › «Ver registro» muestra en vivo lo que anota la app (con
  filtro y «solo errores») y el log del servicio de WhatsApp. Un archivo por día con la hora en cada línea, en vez de un
  `app.log` que se pisaba a los 2 MB; los de más de 60 días se borran solos.
- **La pantalla de carga ya no se traba**: corre en su propio proceso y aparece apenas abrís la app, antes de cargar el
  resto; la llama sigue fluida mientras se abre la base y se conecta WhatsApp.
- **Ícono de la bandeja más firme**: ya no quedan íconos fantasma después de un cierre forzado y vuelve solo si se
  reinicia el Explorador de Windows.
- **«Actualizar Advanced WhatsApp» también sin Git**: si la carpeta se bajó como zip o la PC no tiene Git, baja el zip de
  la versión nueva, lo prueba aparte y copia solo lo que cambió; si algo no se puede escribir, vuelve todo atrás.

### Cambios (PC)
- Los errores que antes se descartaban en silencio (52 lugares) ahora quedan anotados en el registro.
- Para desarrollo: `tools/capturas_ui.py` (capturas de la interfaz sin abrir la app, con datos de ejemplo) y el zip de
  cada commit en `dist/` (`tools/instalar_hook_zip.bat`). Gateway: nueva ruta `POST /check-number`.

### Nuevo
- **Notificaciones de Android al estilo WhatsApp**: se lee el mensaje completo (hasta 300 caracteres) con la foto del
  contacto, y en los grupos el autor y la inicial de cada uno; varios chats se juntan debajo de un resumen
  («5 mensajes de 3 chats»). Los archivos se ven legibles: «🎤 Audio 0:12», «🎥 Video 0:34», «📹 Video circular»,
  «👾 GIF», «📷 Foto: pie», y ya no se repite «📍 Ubicación: 📍 Ubicación». «Responder» desde la notificación, si la
  app estaba dormida, arranca la conexión y reintenta unos segundos (sin duplicar) antes de avisar que no salió.
  Canales nuevos: **Grupos** y **Mensajes silenciosos** (lo que llega atrasado al reconectar, sin ráfaga de sonidos), y
  en la pantalla de bloqueo con contenido oculto dice «3 mensajes nuevos» en vez de «Contenido oculto». Acento azul.
- **«Actualizar Advanced WhatsApp» igual que ERIK** (PC): busca sola al minuto de abrir y cada 3 h; el botón abre una ventana
  con lo que trae la versión nueva (las novedades del changelog y los cambios) y «Actualizar ahora» la baja con barra de
  progreso y sus pasos (bajar, dependencias, revisar que arranque, instalar, reiniciar) **sin cortar la app**: prepara una
  copia aparte, instala dependencias solo si cambiaron, prueba que la copia arranque (y que el gateway compile) y recién ahí
  toca la carpeta; después se reinicia sola en unos segundos. Se puede cancelar hasta el último paso y, si algo falla, queda
  como estaba y ofrece el actualizador de emergencia `ACTUALIZAR_ADVANCEDWHATSAPP.bat`. Si ya se bajó y falta reiniciar, lo avisa.
- **El APK de Android se compila y se publica solo** (GitHub Actions) cada vez que llega a `main` un cambio de la app de
  Android o del gateway, así el botón «Actualizar Advanced WhatsApp» del celular siempre encuentra la versión nueva.
- **Buscar en todo el chat** (PC): Ctrl+F ahora encuentra mensajes de cualquier fecha, no solo los que estaban en
  pantalla. Arranca por el más reciente, muestra «2 de 7», con Enter vas a los más antiguos (Shift+Enter, a los más
  nuevos), no importan las mayúsculas ni los acentos, y también busca en transcripciones de audios y texto de fotos.
- **Recordarme un mensaje** (PC): clic derecho en un mensaje › «Recordarme…» y elegís cuándo: en 20 minutos, en 1 hora,
  en 3 horas, esta noche a las 20, mañana a las 9 o una fecha y hora a elección. A esa hora llega una notificación con
  el mensaje, y tocarla abre el chat. Sirve para lo que querés contestar más tarde sin que se pierda.
- **Marcar como no leído** (PC): clic derecho en un chat de la lista › «Marcar como no leído» lo deja con el contador
  para acordarte de volver, como en WhatsApp (si era el chat abierto, se cierra). Al abrirlo de nuevo vuelve a
  quedar leído. No cambia los tildes que ya vio la otra persona.
- **Ir a una fecha** (PC): Opciones del chat › «Ir a una fecha…» (o Ctrl+G) abre un calendario con los días que tienen
  mensajes resaltados; elegir uno lleva al primer mensaje de ese día, aunque sea de hace meses. Si ese día no hubo
  mensajes, salta al siguiente que tenga y lo avisa.
- **Info del mensaje** (PC): clic derecho en un mensaje › «Info del mensaje» muestra cuándo se envió, cuándo se
  entregó y cuándo se leyó («hoy, 14:32»), como en WhatsApp; en los recibidos, cuándo llegó y de quién. También dice si
  fue editado o destacado. Las horas se guardan desde esta versión; en los mensajes de antes dice «sin hora registrada».
- **Tocar una cita lleva al mensaje original** (PC): en una respuesta, clic sobre el recuadro citado y el chat salta
  al mensaje al que se respondió (aunque sea viejo, carga lo que haga falta). Si no está guardado en la PC, lo avisa.
- **Quién reaccionó** (PC): tocar las reacciones debajo de un mensaje muestra quién puso cada una, con pestañas
  por emoji («Todas 3 · 👍 2 · ❤️ 1»), como en WhatsApp; antes solo se veía el emoji y el total. En los grupos aparece
  el nombre de cada uno (o su número si no está agendado). Tocar la tuya la quita y «Reaccionar…» abre el selector.
- **Mensajes nuevos mientras leés más arriba** (PC): si subiste a leer algo viejo y llegan mensajes, el botón «↓»
  muestra un globito con cuántos llegaron, como en WhatsApp, en vez de que pasen desapercibidos. Tocarlo (o bajar
  hasta el final) te lleva a lo último y el contador se va.
- **«N mensajes no leídos» al abrir un chat** (PC): como en WhatsApp, una marca separa lo que ya habías visto de lo
  nuevo y el chat arranca ahí, en vez de saltar al último mensaje y obligarte a subir buscando dónde habías quedado.
  Si son muchos, se cargan todos los que hagan falta (hasta 200). Desaparece al contestar o al cambiar de chat.
- **Menciones con nombre** (PC y Android): en los grupos, un «@» a alguien se veía como un número largo
  (`@123456789012345`, el identificador interno LID de WhatsApp). Ahora se muestra el nombre del contacto, como en
  WhatsApp; si no está agendado, su número o «Contacto (1234)».
- **Responder en privado** (PC): en un grupo, clic derecho sobre un mensaje de otro › «Responder en privado»
  abre su chat individual con ese mensaje ya citado (la barra aclara de qué grupo viene), como en WhatsApp. El gateway
  acepta `quoted.remote_jid` para citar un mensaje de otro chat.
- **Editar mensajes enviados** (PC): clic derecho › «Editar» en un mensaje de texto tuyo, o la flecha ↑ con el campo
  vacío para editar el último, como en WhatsApp. Se cambia para todos y queda marcado como «Editado»; WhatsApp lo
  permite durante 15 minutos. Nuevo `POST /edit` en el gateway.
- **Borradores que no se pierden** (PC): lo que escribís y no mandás queda guardado por chat aunque cierres la app
  (`~/.magsapp/borradores.json`), y la lista de chats lo muestra en verde como «Borrador: …», como en WhatsApp.

### Arreglos: sincronización sin pérdidas ni duplicados (PC y Android)
- **Los mensajes vuelven a llegar al momento**: WhatsApp retenía todo lo nuevo hasta que se le confirmaran los estados de
  los contactos y se le pidiera la tanda siguiente de pendientes, y la app no hacía ninguna de las dos cosas. Por eso
  los mensajes llegaban con horas de atraso y la conexión se cortaba cada 50 minutos. Ahora se pone al día sola al conectar.
- **Ya no se pierden fotos, videos y textos de grupos** que venían junto con la clave de cifrado del grupo (en general, el
  primer mensaje de cada persona después de un cambio de claves): se descartaban enteros.
- **Ningún mensaje se pierde al cerrar la app**: el gateway guarda cada aviso en la bandeja de salida (`outbox.json`)
  *antes* de mandarlo a la ventana. Antes lo intentaba primero y lo guardaba recién al fallar, así que un mensaje que
  llegaba justo mientras se cerraba la app quedaba solo en memoria y se perdía (WhatsApp ya lo daba por entregado).
- **Nada se descarta sin rastro**: lo que la app rechaza de forma definitiva (o lo más viejo si la bandeja se llena)
  queda en `~/.magsapp/outbox_rechazados.jsonl` en vez de borrarse.
- **Cuerpo cortado o JSON roto**: el webhook (PC y Android) respondía «ok» a un aviso incompleto y el mensaje se perdía.
  Ahora un cuerpo cortado devuelve 500 (el gateway lo reintenta) y un JSON roto 400 (queda en el archivo de rechazados).
- **Reacciones con la app cerrada**: van por la entrega confiable y llegan al volver; antes se perdían.
- **Tildes**: si la app no respondía, el «entregado»/«leído» se perdía y el mensaje quedaba con una tilde; ahora se reintenta.
- **«Esperando este mensaje» del otro lado**: cuando un celular del destinatario no podía descifrar un mensaje tuyo y
  pedía que se reenviara, el gateway no tenía el contenido. Ahora guarda los últimos mensajes propios para reenviarlos.
- **Un reenvío no deshace un borrado ni una edición**: si el mensaje original volvía a llegar (reconexión, bandeja de salida)
  después de «Se eliminó este mensaje» o de una edición, se restauraba el texto viejo. Ahora se respeta el borrado y la edición.
- **Edición que llega antes que el original**: queda guardada y marcada como editada.
- **Envíos sin duplicar** (PC): cada mensaje sale con un id propio. Si el envío se corta o tarda demasiado y lo volvés a
  mandar, sale con el mismo id y no llega dos veces; un corte de conexión con el gateway se reintenta solo una vez.

## 2026-12-08 — Android 0.6.5 / PC

### Nuevo
- **«Actualizar Advanced WhatsApp» de verdad en la PC** (estilo ERIK): si la app corre desde la carpeta del proyecto, el botón trae los cambios de `main` con git, instala dependencias si cambiaron, verifica que compile y se reinicia sola. Si hay commits propios o archivos modificados no pisa nada y avisa; si algo falla vuelve atrás y queda como estaba.
- **Búsqueda de actualizaciones cada 3 h** (PC y Android, antes 12 h) y botón «Actualizar Advanced WhatsApp» en los dos.
- **«Privacidad y llamadas»** (PC: pestaña de Configuración; Android: Ajustes › Privacidad y llamadas):
  - **Modo fantasma**: desde la PC no salen tildes azules, ni «escribiendo…», ni «en línea», y los estados que mirás no avisan.
  - **Privacidad de la cuenta**: quién ve tu última vez y tu «en línea», y las tildes azules de toda la cuenta (el mismo
    ajuste del celular, recíproco como en WhatsApp).
  - **Filtro de llamadas**: rechaza solo las llamadas de números no agendados, las de una lista negra o todas menos las de
    una lista blanca. La llamada se corta en todos los dispositivos y queda anotada en el chat. Lo aplica el gateway, así
    que anda con la ventana cerrada.
  - **Avisos**: cuando alguien elimina un mensaje (con lo que decía) y cuando alguien ve tus estados (juntos en un solo aviso).
    En Android van sin sonido, en su propio canal «Borrados y vistas de estados».
- **Estados eliminados** (PC y Android): si un contacto borra un estado, queda en Estados marcado «🗑 Lo eliminó» hasta
  las 24 h (se baja al instante para no perderlo). Se apaga en «Privacidad y llamadas».
- **Guardar un estado** (PC y Android): botón «Guardar» en el visor; en el celular va a Descargas/AdvancedWhatsapp.
- **Reacción con doble clic / doble toque** (PC y Android): reacciona con el emoji elegido (❤️ por defecto; en PC en
  Apariencia, en Android en Ajustes › Chat); otro doble clic la saca. **Segundos en la hora** de los mensajes, opcional.
- **Audios en la notificación y en el reloj** (PC y Android): la notificación de una nota de voz espera la transcripción
  automática (hasta 15 s) y muestra lo que dice ("🎤 …"). Cualquier reloj o pulsera que reciba las notificaciones del celular
  (Zepp, Wear OS, Mi Fitness…) lo puede leer. Si tarda más, avisa "Nota de voz" y después actualiza el texto sin volver a sonar.
- **Reemplazar las notificaciones de WhatsApp** (Android, Ajustes): con el permiso «Acceso a notificaciones», AW borra los avisos
  de WhatsApp y WhatsApp Business apenas llegan, solo mientras AW está conectado (si se desconecta quedan los de WhatsApp).
  No toca llamadas.

### Cambios
- **Acerca de** (PC): ahora firma Tiniebla Studio (antes decía Mag Tecnología) y suma links a la página de la app, las novedades de cada versión y Tiniebla Studio.
- Notificaciones de Android con título y texto explícitos además del estilo de mensajería, para que los relojes las muestren completas.
- **Ícono**: globo verde con aro blanco y llama naranja con centro amarillo (PC, logo de la app e ícono adaptativo de Android).

## 2026-11-18 — Android 0.6.0 / PC

### Nuevo
- **Vúmetro al grabar** (Android): barras que corren siguiendo tu voz mientras grabás una nota o dictás (en PC ya estaba).
- **Respuesta táctil** (Android): todos los botones de ícono vibran al tocarlos; el botón de grabar además se achica al
  apretarlo y vibra distinto al empezar a grabar y al descartar. Se apaga en Ajustes ("Vibrar al tocar botones") y respeta
  la vibración táctil del sistema.
- **Contraseña por chat desde el chat** (PC y Android): "Poner / Quitar contraseña a este chat" en el menú ⋮ del chat
  (antes solo estaba al mantener apretado o con clic derecho en la lista). Elegís qué chats llevan contraseña y cuáles no.

### Cambios
- **Ícono nuevo** (PC y Android): globo verde con la llama blanca adentro. En Android es un ícono adaptativo (se ve bien con
  cualquier forma del launcher). Se regenera con `python tools/generar_iconos.py`.

## 2026-11-15 — Android 0.5.1

### Cambios
- Campo de mensaje más compacto: emoji, IA, adjuntar y cámara quedan dentro de la misma píldora; mientras escribís se
  esconden la IA y la cámara (la IA sigue en el menú de adjuntar) y el texto usa casi todo el ancho, con hasta 8 líneas visibles.
- `tools/enviar.py`: mandar archivos o texto por WhatsApp desde la terminal con la app abierta (por defecto, a uno mismo).

## 2026-11-15 — Android 0.5.0 / PC

### Nuevo: actualizaciones automáticas
- **PC y Android buscan versiones nuevas en GitHub Releases** (`elulikk/advanced-whatsapp`; si el repo es privado, Ajustes lo avisa)
  al abrir (con demora) y cada 12 h, con la casilla «Buscar actualizaciones automáticamente» y el botón «Buscar actualizaciones»
  (Ajustes > Acerca de en PC, Ajustes en Android) que muestran las notas del release.
- **PC**: barra discreta «Hay una versión nueva · Ver novedades · Actualizar» y notificación. Al aceptar baja el Setup con
  verificación de tamaño y SHA-256, cierra la app y el gateway y lo instala en silencio; la app se reabre sola. En desarrollo solo avisa.
- **Android**: notificación de versión nueva; baja el APK a la caché y abre el instalador del sistema.
- **Publicar**: `python tools/publicar_release.py pc|android [--publicar]` (tags `pc-v<ver>` y `android-v<ver>`; ver `docs/ARQUITECTURA.md`).

### Nuevo: leer imágenes
- **Leer imágenes con IA** (PC y Android): en la burbuja de una foto ya descargada, «Leer imagen» genera una descripción corta y el
  texto que contenga (OCR) con el modelo con visión de tu proveedor (Gemini, OpenAI, Claude o Groq; los que no tienen clave se saltan).
  Se muestra en un bloque plegable «Descripción / Texto» con «Copiar» y «Rehacer».
- **Buscable**: lo leído entra en «Buscar con IA» y en los destacados, igual que las transcripciones de audios.
- **Leer imágenes automáticamente** (Ajustes → IA, apagado por defecto): las fotos se leen solas al descargarlas, en segundo plano y
  con 2 lecturas a la vez como máximo. Nunca se baja una foto solo para leerla.

### Nuevo: exportar chat
- **Exportar chat…** (PC: menú ⋮ del chat; Android: menú ⋮ del chat): elegís formato **HTML** (burbujas con estilo, imágenes
  incrustadas o en una carpeta al lado), **PDF** o **TXT** (estilo export de WhatsApp: `dd/mm/aa hh:mm - Nombre: texto`).
- Opciones: todo el chat / último mes / entre fechas; multimedia ya descargada (solo baja lo que falta si tildás «Descargar lo
  que falte»); transcripciones de audios; resúmenes de IA; mensajes eliminados y ediciones conservados.
- Chats bloqueados: pide la contraseña antes de exportar.
- Se hace en segundo plano con progreso y botón Cancelar; los mensajes se leen por páginas, así que un chat de 100 mil mensajes
  no traba la app ni se carga entero en memoria. PC: diálogo de guardado (por defecto Documentos). Android: queda en
  Descargas/AdvancedWhatsapp y ofrece compartir el archivo.

### Arreglos
- Test de tags con días hábiles que fallaba si se corría un fin de semana.

## 2026-11-12 — Android 0.4.0 / PC

### Nuevo: IA
- **Lo que te perdiste**: en un chat con 15 o más mensajes sin leer aparece un banner arriba con "Resumir"; la IA resume
  quién dijo qué, las decisiones y las preguntas para vos.
- **Respuestas rápidas sugeridas**: 2-3 chips sobre el campo de mensaje con respuestas cortas al último mensaje, en tu estilo
  (usa tus notas/perfil del contacto si existen). Se piden solas cuando el último mensaje trae una pregunta; si no, con el
  botón ✨. Caché por último mensaje. Se apagan en Ajustes.
- **Buscar con IA**: ✨ en el buscador de chats; encuentra mensajes por significado, incluidas las transcripciones de audios
  (sinónimos con IA + candidatos por texto + reranking: como máximo 2 llamadas por búsqueda, con caché).
- **Recordatorios detectados**: un ⏰ en los mensajes que mencionan una fecha/hora futura ("el jueves a las 8") para crear un
  recordatorio local (notificación) o programar el próximo mensaje a esa hora. Detección con regex, sin IA.
- **Traducción**: "Traducir" en el menú de un mensaje (al idioma configurado en Ajustes) y "Traducir antes de enviar" sobre el
  borrador.
- **Requiere respuesta**: los chats donde quedó una pregunta o pedido tuyo sin contestar muestran "↩" y hay un filtro
  "Sin responder".

### Nuevo: mensajería
- **Respuestas automáticas**: reglas por horario/días o "modo" manual ("Estoy manejando"), solo chats individuales,
  excepciones y lista blanca, y un límite de una respuesta por contacto cada X horas. Las ejecuta el gateway: andan con la ventana cerrada.
- **Plantillas / atajos**: escribí `/atajo` (y espacio, Tab o Enter en la PC; espacio o sugerencia en Android) y se inserta el texto guardado.
  Se guardan en `plantillas.json` dentro de la carpeta de datos.
- **Mensajes programados recurrentes**: diaria, semanal en los días elegidos, mensual o anual (cumpleaños).
- **Mensajes eliminados y editados**: se conserva el original ("Ver original") y las versiones anteriores ("Editado" con historial).
  Ajuste "Conservar lo que se elimina…", activado por defecto.
- **Encuestas**: crear (pregunta, opciones, selección múltiple) y ver las recibidas/enviadas con el conteo de votos al día.
- **Fijar y destacar**: barra de mensajes fijados arriba del chat (también en Android) y pantalla de destacados con buscador.
- **Enviar a varios**: el mismo mensaje o archivo a cada contacto por separado, con pausa al azar entre envíos.

### Nuevo: copias y sincronización
- **Copia de seguridad cifrada** (`.awbackup`, AES-256-GCM con clave PBKDF2): chats y mensajes, tags, chats bloqueados, nombres y notas
  de contactos, stickers, mensajes programados y ajustes. Restaurar combinando (gana lo más nuevo) o reemplazando todo. El mismo archivo
  se restaura en la otra app. Las claves de IA solo van si se elige. Copia automática programable con rotación de las últimas N.
- **Sincronizar PC y celular** por el chat «Mi número» (documento cifrado que la otra app procesa sin mostrarlo): tags, bloqueos, nombres y
  notas, stickers y preferencias; gana el último cambio por clave.
- **Enviar al celular** (PC): arrastrar o elegir archivos que llegan a «Mi número»; en Android, botón «Guardar en Descargas».
- Formato por secciones, fácil de extender (ver `docs/ARQUITECTURA.md`).

### Nuevo: calidad de vida
- **Audios**: la velocidad elegida (1x / 1.5x / 2x; en PC también las de broma) se recuerda entre notas y sesiones, y al
  terminar una nota suena sola la siguiente del chat si es otro audio ya bajado (se apaga en Ajustes).
- **Vista previa de links** (PC y Android): título, descripción e imagen. Se usa el preview que trae el mensaje de WhatsApp;
  si no, el gateway lo baja (`GET /link-preview`, timeouts de 3-4 s, sin dependencias) y se guarda en caché local. Al enviar
  un texto con link, el gateway manda el preview (`linkPreview` de Baileys; la miniatura solo si la imagen ya es JPEG chica).
- **Atajos de teclado en PC**: marcar leído (Ctrl+Shift+R), silenciar 8 h / reactivar (Ctrl+Shift+M), siguiente chat sin leer
  (Ctrl+Shift+U), chat siguiente/anterior (Alt+↓/↑), archivar (Ctrl+E), fijar (Ctrl+Shift+P), estadísticas (Ctrl+Shift+E) y
  la ventana **Atajos** (Ctrl+/).
- **Widget de Android «Sin leer»**: chats con mensajes sin leer (sin los silenciados; los bloqueados no muestran el texto);
  tocar uno lo abre. RemoteViews, sin dependencias nuevas.
- **Estadísticas** (PC: Ctrl+Shift+E o Ajustes > Almacenamiento y chat; Android: Ajustes): con quién hablás más, mensajes por día
  y por hora, y tiempo de respuesta promedio tuyo y de los demás, por período. Índice por fecha para filtrar rápido.
- **Limpieza de multimedia** (Ajustes de PC y Android): cuánto ocupa lo bajado por tipo y por chat, borrar lo más viejo que X días
  o por encima de X GB (se vuelve a bajar al abrirlo; lo enviado desde acá no se toca) y limpieza automática diaria opcional.


### Nuevo: organización y privacidad
- **Carpetas inteligentes**: píldoras bajo los filtros con reglas (tags/pestañas, individual o grupo, no leídos, silenciados)
  o contactos elegidos.
- **Archivar chats** (a mano o automático tras X días sin actividad, salvo los fijados); vuelven solos al llegar un mensaje.
- **Notas privadas por chat** y **galería por chat** (fotos y videos, documentos, links y audios).
- **Bloqueo de toda la app** con la misma contraseña (y huella en Android) al abrir y al volver tras X minutos.
- **Chats ocultos**: un chat bloqueado puede desaparecer de la lista; se muestra escribiendo un código secreto en el buscador.
- **Lectura invisible por chat**: leer sin mandar tildes azules.

### Performance
- **Caché de miniaturas** en ambas apps (memoria LRU + disco): las fotos del chat ya no se decodifican enteras en cada
  redibujado; en PC además los avatares de la lista usan una LRU compartida. Medido en PC con 40 fotos de 12 MP: decodificar
  las originales ~2400 ms; con miniaturas en caché ~90 ms (la primera vez, generarlas ~700 ms).
- Estadísticas: índice `idx_messages_ts`; con 300 mil mensajes, el período «último mes» pasó de ~127 ms a ~65 ms y el
  historial completo se calcula en ~2,3 s en un hilo aparte. El tiempo de respuesta usa una sola pasada (funciones de ventana en PC;
  recorrido ordenado en Android, donde SQLite 3.22 no las tiene).
- Paginación de mensajes: en un chat de 100 mil mensajes `get_messages` tarda ~2 ms con 40, ~12 ms con 2000 y ~58 ms con 10 mil:
  el cuello de botella es rearmar el HTML/lista, no la consulta.

### Arreglos
- Las **notas de voz** que mandabas no se podían escuchar del otro lado: el gateway ahora reempaqueta el OGG/Opus (páginas,
  duración y fin de stream correctos) antes de enviarlo.
- **Descargar una imagen** ya no la abre en pantalla completa: se baja, queda en el chat y se guarda una copia en
  Descargas/AdvancedWhatsapp (PC y Android).

## 2026-11-11 — Android 0.3.1

### Arreglos
- Sacar una foto y enviarla fallaba con `ENOENT ... /tmp/...-enc`: en Android Node no tomaba la carpeta temporal
  de la app; ahora el gateway usa siempre una carpeta propia (y la vuelve a crear si Android vacía la caché).

### Nuevo
- La sugerencia **"Pegar"** del teclado (con la miniatura de la imagen copiada) funciona en el campo de mensaje:
  abre la vista previa de envío como una foto recién sacada.

## 2026-11-10 — Android 0.3.0 / PC

### Nuevo
- **Stickers** (PC y Android): panel con favoritos, recientes y paquetes; envío de stickers; "Agregar a mis stickers"
  desde un sticker recibido. Importación desde WhatsApp (en Android, carpeta de stickers de WhatsApp y WhatsApp Business),
  desde los stickers de tus chats y desde archivos .webp/.png/.wastickers.
- **Emojis** (PC y Android): selector con categorías, buscador y recientes; en Android reemplaza al teclado.
- **Dictado a texto** (PC y Android): graba, transcribe y deja el texto en el campo para revisarlo, con opción de
  emprolijarlo con IA. La nota de voz normal sigue estando.
- **Transcripción automática de audios** (PC y Android): los audios que llegan y los que mandás se transcriben solos.
  Activada por defecto; se apaga en Ajustes ("Transcribir audios automáticamente").
- **Bloqueo de chats con contraseña** (PC y Android, con huella en Android): candado, fila oscurecida, vista previa
  oculta y notificaciones sin contenido.
- **Editar contactos** (PC y Android): nombre propio, apodo y notas, que prevalecen sobre el nombre de WhatsApp.
- **Pegar imágenes del portapapeles** en el campo de mensaje (PC: también archivos copiados desde el Explorador).
- **Notificar mensajes de grupos** (Ajustes, PC y Android): apagado por defecto; así los grupos no avisan ni suman en el
  contador del ícono.

### Cambios
- Transcripciones y síntesis IA plegables dentro de las burbujas.
- Estados de contactos en silencio por defecto; tocar el nombre de quien lo subió abre el chat con esa persona.
- Logo de la llama junto al título de la app.
- Android: barra de reproducción de audios rediseñada (progreso, posición y tiempos; se puede arrastrar).
- Android: los archivos descargados van a la carpeta **Descargas** (`Download/AdvancedWhatsapp`).

### Arreglos
- El contador de no leídos del ícono (barra de tareas, bandeja, título y launcher de Android) ahora baja al leer y no
  suma los chats silenciados.
- Android: la pantalla ya no se apaga mientras grabás o escuchás un audio.
- Android: los APK y documentos recibidos se abren al tocarlos (con permiso para instalar APKs).
