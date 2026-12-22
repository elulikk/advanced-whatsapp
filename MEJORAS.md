# Mejoras

## Ideas

## Hecho
- 2026-12-08: «Acerca de» ahora firma Tiniebla Studio (quedaba «Mag Tecnología») y suma links a la página, las novedades y Tiniebla Studio, para que coincida con el resto de las apps.
- 2026-12-10: botón «Ver novedades» en «Acerca de» que muestra el CHANGELOG dentro de la app (sin depender de internet); el build portable ahora incluye CHANGELOG.md.
- 2026-12-11: borradores por chat persistentes (sobreviven a cerrar la app o a un corte) y visibles en la lista como «Borrador: …»; antes vivían solo en memoria y no se veía en qué chat había algo a medio escribir.
- 2026-12-12: editar mensajes propios (clic derecho › «Editar» o ↑ con el campo vacío, hasta 15 min, como WhatsApp) con `POST /edit` en el gateway; la app recibía y mostraba ediciones ajenas pero no dejaba corregir un error de tipeo propio sin borrar y reenviar.
- 2026-12-13: «Responder en privado» en el menú de los mensajes ajenos de grupos: abre el chat del autor con su mensaje del grupo citado (`quoted.remote_jid` en el gateway); antes había que buscar el chat a mano y la respuesta llegaba sin contexto.
- 2026-12-14: las menciones (@) en grupos muestran el nombre del contacto en vez del número o el LID crudo (`@123456789012345`), resolviéndolas en el gateway con `contextInfo.mentionedJid`; con los LID las menciones se habían vuelto ilegibles.
- 2026-12-15: separador «N mensajes no leídos» al abrir un chat, que además deja la vista parada ahí (no al final) y carga hasta 200 mensajes si hace falta; antes el chat saltaba siempre al último mensaje y con muchos nuevos no se sabía desde dónde leer.
- 2026-12-15: globito con la cantidad de mensajes nuevos sobre el botón «↓» cuando estás leyendo más arriba en el chat (se borra al bajar o tocarlo); antes los mensajes que llegaban mientras releías algo viejo pasaban desapercibidos.
- 2026-12-16: tocar las reacciones de un mensaje muestra quién reaccionó con qué (pestañas por emoji, nombres resueltos con `get_reactor_names`, incluso para LID) y deja quitar la propia; antes la píldora solo mostraba emojis y un total, y en los grupos no había forma de saber quién había reaccionado.
- 2026-12-17: tocar la cita de una respuesta salta al mensaje original (se busca en el chat por texto y autor con `find_quoted_message`, porque la cita no guarda el id; si no está, un aviso lo dice); antes la cita era solo texto y en chats largos no había forma de ver a qué se estaba respondiendo sin scrollear a mano.
- 2026-12-18: «Info del mensaje» en el menú de cada mensaje: cuándo se envió, se entregó y se leyó (horas guardadas al llegar cada aviso, columnas `delivered_at`/`read_at`), y si fue editado o destacado; antes los tildes decían si se leyó pero nunca cuándo, que es lo primero que uno quiere saber.
- 2026-12-19: «Ir a una fecha…» en las opciones del chat (y Ctrl+G): calendario con los días que tienen mensajes resaltados que lleva al primer mensaje del día elegido (o al siguiente con mensajes); para encontrar algo de «aquella vez en marzo» había que scrollear meses hacia arriba o adivinar una palabra para el buscador.
- 2026-12-20: «Marcar como no leído» en el menú de cada chat de la lista (cierra el chat si era el abierto, así no se vuelve a leer solo); la base ya soportaba el estado `manual_unread` cuando llegaba del celular, pero desde la PC no había forma de dejar un chat pendiente para contestar después.
- 2026-12-21: «Recordarme…» en el menú de cada mensaje: en 20 min, 1 h, 3 h, esta noche, mañana a las 9 o fecha a elección; avisa con el texto del mensaje y la notificación abre el chat. Los recordatorios solo nacían si el mensaje mencionaba una fecha (el ⏰ detectado), y lo más común —«esto lo contesto después»— no tenía forma rápida de no olvidarse.
- 2026-12-22: «Buscar en el chat» (Ctrl+F) busca en todo el historial, con contador «2 de 7», sin distinguir acentos y empezando por lo más reciente; antes solo miraba los últimos 40 mensajes cargados y decía «Sin resultados» sobre cosas que sí estaban.
