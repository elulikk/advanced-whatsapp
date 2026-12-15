package com.advancedwhatsapp.app.notify

import com.advancedwhatsapp.app.data.logged
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.media.ThumbnailUtils
import android.os.Build
import com.advancedwhatsapp.app.App
import com.advancedwhatsapp.app.AppState
import com.advancedwhatsapp.app.Prefs
import com.advancedwhatsapp.app.R
import com.advancedwhatsapp.app.data.Actions
import com.advancedwhatsapp.app.data.Chat
import com.advancedwhatsapp.app.data.ChatFilter
import com.advancedwhatsapp.app.data.ChatLock
import com.advancedwhatsapp.app.data.Db
import com.advancedwhatsapp.app.data.Photos
import com.advancedwhatsapp.app.gateway.GatewayException
import com.advancedwhatsapp.app.gateway.GatewayService
import com.advancedwhatsapp.app.ui.MainActivity
import org.json.JSONObject
import kotlin.concurrent.thread

/** Una notificación por chat, con responder y marcar como leído. No avisa del chat que estás mirando ni de los silenciados. */
object Notifier {
    private val ctx get() = App.instance
    private val nm get() = ctx.getSystemService(NotificationManager::class.java)
    private fun idFor(jid: String) = jid.hashCode() and 0x7fffffff or 0x10000
    const val EXTRA_CHAT = "chat_jid"
    private const val UPDATE_ID = 0x7001
    private const val HEALTH_ID = 0x7002
    private const val MAX_SHARE_TARGETS = 8
    private const val SHARE_REFRESH_MS = 10 * 60_000L
    const val EXTRA_LOGS = "ver_registro"
    private const val STATUS_VIEWS_ID = 0x7002
    private const val STATUS_VIEW_BATCH_MS = 5_000L
    private const val TRANSCRIPT_WAIT_MS = 15_000L
    private const val TRANSCRIPT_MAX_CHARS = 300
    private val waitingAudio = HashMap<String, String>()   // id del audio -> chat cuyo aviso espera la transcripción
    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /** Retiene el aviso del chat hasta que el audio tenga texto ([transcriptReady]) o pasen 15 s. */
    fun waitTranscript(jid: String, msgId: String) {
        synchronized(waitingAudio) { waitingAudio[msgId] = jid }
        mainHandler.postDelayed({ flushAudio(msgId) }, TRANSCRIPT_WAIT_MS)
    }

    /** Terminó (o falló) la transcripción de un audio: sale el aviso retenido, o se actualiza el texto del que ya se ve. */
    fun transcriptReady(msgId: String) {
        val jid = synchronized(waitingAudio) { waitingAudio.remove(msgId) }
        thread(name = "notify-audio") {
            logged("Notifier") {
                if (jid != null) message(jid) else Db.getMessage(msgId)?.let { refresh(it.chatJid) }
            }
        }
    }

    private fun flushAudio(msgId: String) {
        val jid = synchronized(waitingAudio) { waitingAudio.remove(msgId) } ?: return
        thread(name = "notify-audio") { logged("Notifier") { message(jid) } }
    }

    /** Texto de un mensaje en la notificación: completo, con el tipo de archivo legible y los audios transcriptos enteros. */
    private fun notificationText(m: com.advancedwhatsapp.app.data.Message): String =
        NotificationText.describe(m.mediaType, m.text, m.mediaRaw, m.transcript)

    /** Lo que muestra el resumen de grupo por cada chat con aviso puesto. */
    private data class Shown(val title: String, val line: String, val count: Int, val whenMs: Long)
    private val shown = LinkedHashMap<String, Shown>()
    private val memberIcons = object : LinkedHashMap<String, Icon>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Icon>?) = size > 64
    }

    /** Integrante de un grupo con su foto (si también es contacto) o su inicial en color, como en WhatsApp. */
    private fun member(jid: String?, name: String): Person {
        val key = jid ?: name
        val icon = synchronized(memberIcons) { memberIcons[key] } ?: run {
            val photo = jid?.let { Db.getChat(it)?.avatarPath }?.let { p -> logged("Notifier") { decodeAvatar(p) }.getOrNull() }
            Icon.createWithBitmap(photo ?: letterAvatar(name, key)).also { synchronized(memberIcons) { memberIcons[key] = it } }
        }
        return Person.Builder().setName(name).setKey(key).setIcon(icon).build()
    }

    /** Canal del aviso: grupos aparte; lo que llega atrasado (al reconectar) va sin sonido para no disparar una ráfaga. */
    private fun channelFor(jid: String, isGroup: Boolean, newestSec: Long, alert: Boolean): String {
        if (!alert) nm.activeNotifications.firstOrNull { it.id == idFor(jid) }?.notification?.channelId?.let { return it }
        return when {
            System.currentTimeMillis() / 1000 - newestSec > CATCH_UP_SEC -> App.CH_QUIET
            isGroup -> App.CH_GROUPS
            else -> App.CH_MESSAGES
        }
    }

    /** alert = false actualiza lo que ya se ve sin volver a sonar. */
    fun message(jid: String, alert: Boolean = true) {
        if (!Prefs.notifications) return
        if (AppState.inForeground && AppState.activeChat == jid) return
        if (jid.endsWith("@g.us") && !Prefs.notifyGroups) return
        if (ChatLock.isHidden(jid)) return   // chat oculto: ninguna notificación, ni "Nuevo mensaje"
        val chat = Db.getChat(jid) ?: return
        if (chat.isMuted) return
        val pending = Db.unreadMessages(jid).filter { it.mediaType != "revoked" }
        if (pending.isEmpty()) return

        val icon = Icon.createWithBitmap(avatarBitmap(chat))
        val person = Person.Builder().setName(chat.name).setKey(jid).setIcon(icon).build()
        publishShortcut(jid, chat.name, person, icon)
        val me = Person.Builder().setName("Yo").setKey("yo").build()
        val style = Notification.MessagingStyle(me)
        // En grupos: título del grupo y el autor de cada mensaje; en un chat individual, el contacto con su foto
        if (chat.isGroup) style.setConversationTitle(chat.name).setGroupConversation(true)
        val locked = ChatLock.isLocked(jid)
        // La foto más nueva se ve en la notificación si ya está bajada (si no, el aviso se actualiza cuando termina)
        val photo = if (locked) null else pending.lastOrNull { it.mediaType == "image" }
        val photoUri = photo?.let { imageUri(it) }
        for (m in if (locked) pending.takeLast(1) else pending) {
            val text = if (locked) ChatLock.LOCKED_NOTIFICATION else notificationText(m)
            val sender = if (!chat.isGroup) person else member(m.senderJid, m.senderName?.ifEmpty { null } ?: "Alguien")
            val line = Notification.MessagingStyle.Message(text, m.timestamp * 1000, sender)
            val withPhoto = photoUri != null && m === photo
            if (withPhoto) line.setData("image/jpeg", photoUri)
            style.addMessage(line)
            // Android muestra la imagen en lugar del texto: el epígrafe va en una línea aparte
            if (withPhoto && m.text.isNotBlank()) style.addMessage(Notification.MessagingStyle.Message(m.text.trim(), m.timestamp * 1000 + 1, sender))
        }

        val reply = Notification.Action.Builder(
            Icon.createWithResource(ctx, R.drawable.ic_notification), "Responder",
            broadcast(jid, ACTION_REPLY, PendingIntent.FLAG_MUTABLE),
        ).addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel("Responder").build())
            .setAllowGeneratedReplies(true)
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY).build()
        val read = Notification.Action.Builder(
            Icon.createWithResource(ctx, R.drawable.ic_notification), "Marcar como leído",
            broadcast(jid, ACTION_READ, PendingIntent.FLAG_IMMUTABLE),
        ).setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ).build()

        // Título y texto explícitos además del estilo de mensajería: los relojes y pulseras (Zepp, Wear OS, Mi Fitness...)
        // suelen leer solo estos campos
        val last = pending.last()
        val lastText = if (locked) ChatLock.LOCKED_NOTIFICATION else notificationText(last)
        val lastLine = if (chat.isGroup && !locked) "${last.senderName?.ifEmpty { null } ?: "Alguien"}: $lastText" else lastText
        val count = if (chat.unread > 0) chat.unread else pending.size
        val channel = channelFor(jid, chat.isGroup, last.timestamp, alert)
        // Pantalla de bloqueo con «ocultar contenido sensible»: un aviso genérico en vez de «Contenido oculto»
        val public = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ACCENT)
            .setContentTitle("Advanced WhatsApp")
            .setContentText(if (count == 1) "1 mensaje nuevo" else "$count mensajes nuevos")
            .build()
        nm.notify(
            idFor(jid),
            Notification.Builder(ctx, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ACCENT)
                .setContentTitle(chat.name)
                .setContentText(lastLine)
                .setStyle(style)
                .setWhen(last.timestamp * 1000)
                .setShowWhen(true)
                .setContentIntent(openChat(jid))
                .setDeleteIntent(broadcast(jid, ACTION_DISMISS, PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setShortcutId(jid)
                .setNumber(count)
                .setOnlyAlertOnce(!alert)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setGroup(GROUP_KEY)
                .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
                .addAction(reply)
                .addAction(read)
                .build()
        )
        synchronized(shown) {
            shown.remove(jid)
            shown[jid] = Shown(chat.name, lastLine, count, last.timestamp * 1000)
        }
        updateSummary()
    }

    /**
     * Resumen del grupo de avisos («5 mensajes de 3 chats»), como en WhatsApp: Android junta las conversaciones debajo
     * y, en relojes y pantallas chicas, muestra estas líneas. Sale de [shown] porque el sistema publica en diferido y
     * leer las notificaciones activas justo después de publicar no siempre las incluye.
     */
    private fun updateSummary() {
        val items = synchronized(shown) { shown.values.toList() }
        if (items.isEmpty()) {
            nm.cancel(SUMMARY_ID)
            return
        }
        val total = items.sumOf { it.count.coerceAtLeast(1) }
        val summary = (if (total == 1) "1 mensaje" else "$total mensajes") +
            if (items.size > 1) " de ${items.size} chats" else ""
        val inbox = Notification.InboxStyle().setSummaryText(summary)
        items.sortedByDescending { it.whenMs }.take(6).forEach { inbox.addLine("${it.title}: ${it.line}") }
        nm.notify(
            SUMMARY_ID,
            Notification.Builder(ctx, App.CH_MESSAGES)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ACCENT)
                .setContentTitle("Advanced WhatsApp")
                .setContentText(summary)
                .setSubText(summary)
                .setStyle(inbox)   // sin número: el globo del ícono ya suma el de cada chat
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(PendingIntent.getActivity(
                    ctx, SUMMARY_ID, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setDeleteIntent(broadcast("", ACTION_DISMISS_ALL, PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setGroup(GROUP_KEY)
                .setGroupSummary(true)
                .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
                .build()
        )
    }

    /** El usuario deslizó el aviso de un chat (o todo el grupo): el resumen deja de contarlo. */
    fun dismissed(jid: String?) {
        synchronized(shown) { if (jid.isNullOrEmpty()) shown.clear() else shown.remove(jid) }
        updateSummary()
    }

    /** Un mensaje avisado se editó o se borró: la notificación no puede seguir mostrando el texto viejo. */
    fun refresh(jid: String) {
        val id = idFor(jid)
        if (nm.activeNotifications.none { it.id == id }) return
        if (Db.unreadMessages(jid).none { it.mediaType != "revoked" }) cancel(jid) else message(jid, alert = false)
    }

    /** Reemplaza la notificación del chat: Android deja de mostrar "enviando" recién cuando esta cambia. */
    fun replyFailed(jid: String, text: String) {
        val name = Db.getChat(jid)?.name.orEmpty()
        synchronized(shown) { shown.remove(jid) }
        updateSummary()
        nm.notify(
            idFor(jid),
            Notification.Builder(ctx, App.CH_MESSAGES)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ACCENT)
                .setContentTitle("No se envió tu respuesta a $name")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(openChat(jid))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
        )
    }

    /** Node murió varias veces seguidas: algo anda mal y conviene mirar el registro. */
    fun serviceRestarting(count: Int) {
        val logs = PendingIntent.getActivity(
            ctx, HEALTH_ID, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_LOGS, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val body = "Se reinició $count veces en 10 minutos. Los mensajes pueden tardar en llegar."
        nm.notify(
            HEALTH_ID,
            Notification.Builder(ctx, App.CH_HEALTH)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ACCENT)
                .setContentTitle("El servicio de WhatsApp se reinicia seguido")
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(logs)
                .addAction(Notification.Action.Builder(null, "Ver registro", logs).build())
                .setAutoCancel(true)
                .build()
        )
    }

    /** La app se cierra al instalarse la actualización: este aviso la vuelve a abrir. */
    fun updated(version: String) {
        nm.notify(
            UPDATE_ID,
            Notification.Builder(ctx, App.CH_UPDATES)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ACCENT)
                .setContentTitle("Advanced WhatsApp se actualizó a la $version")
                .setContentText("Tocá para abrirla.")
                .setContentIntent(PendingIntent.getActivity(
                    ctx, UPDATE_ID, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setAutoCancel(true)
                .build()
        )
    }

    /** Aviso de versión nueva: al tocarlo abre la app (Ajustes > Actualizaciones). */
    fun updateAvailable(version: String, ready: Boolean) {
        nm.notify(
            UPDATE_ID,
            Notification.Builder(ctx, App.CH_UPDATES)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ACCENT)
                .setContentTitle(if (ready) "La versión $version está lista" else "Hay una versión nueva: $version")
                .setContentText("Abrí la app para ver las novedades y actualizar.")
                .setContentIntent(PendingIntent.getActivity(
                    ctx, UPDATE_ID, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setAutoCancel(true)
                .build()
        )
    }

    /** «Ana eliminó un mensaje: …» con lo que decía (si se conservó). Mismas reglas que un mensaje nuevo. */
    fun deleted(d: JSONObject) {
        if (!Prefs.notifications || !Prefs.notifyDeleted || d.optBoolean("from_me")) return
        if (d.optString("upsert_type").let { it.isNotEmpty() && it != "notify" }) return
        val jid = d.optString("chat_jid").ifEmpty { return }
        val ts = d.optLong("timestamp")
        if (ts > 0 && System.currentTimeMillis() / 1000 - ts > 12 * 3600) return
        if (AppState.inForeground && AppState.activeChat == jid) return
        if (jid.endsWith("@g.us") && !Prefs.notifyGroups) return
        if (ChatLock.isHidden(jid)) return
        val chat = Db.getChat(jid) ?: return
        if (chat.isMuted) return
        val msgId = d.optString("message_id")
        var body = "🗑 Eliminó un mensaje"
        if (!ChatLock.isLocked(jid)) {
            Db.revokedOriginal(msgId)?.let { o ->
                val preview = NotificationText.describe(o.optString("media_type", "text"), o.optString("text")).trim()
                if (preview.isNotEmpty() && preview != "Mensaje") body += ": «${preview.take(TRANSCRIPT_MAX_CHARS)}»"
            }
        }
        val push = d.optString("push_name").takeUnless { d.isNull("push_name") }.orEmpty()
        val title = if (chat.isGroup && push.isNotEmpty()) "$push · ${chat.name}" else chat.name
        nm.notify(
            idFor("borrado_$msgId"),
            Notification.Builder(ctx, App.CH_ALERTS)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ACCENT)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(openChat(jid))
                .setAutoCancel(true)
                .build()
        )
    }

    private val pendingViews = LinkedHashSet<String>()

    /** «Ana vio tu estado»: las vistas que llegan seguidas se juntan en un solo aviso. */
    fun statusView(d: JSONObject) {
        if (!Prefs.notifications || !Prefs.notifyStatusViews || AppState.inForeground) return
        val name = d.optString("name").ifEmpty { d.optString("phone").takeIf { it.isNotEmpty() }?.let { "+$it" } ?: return }
        val first = synchronized(pendingViews) { pendingViews.isEmpty().also { pendingViews.add(name) } }
        if (first) mainHandler.postDelayed({ flushStatusViews() }, STATUS_VIEW_BATCH_MS)
    }

    private fun flushStatusViews() {
        val names = synchronized(pendingViews) { pendingViews.toList().also { pendingViews.clear() } }
        if (names.isEmpty()) return
        val body = when (names.size) {
            1 -> "${names[0]} vio tu estado"
            2 -> "${names[0]} y ${names[1]} vieron tu estado"
            else -> "${names[0]}, ${names[1]} y ${names.size - 2} más vieron tu estado"
        }
        nm.notify(
            STATUS_VIEWS_ID,
            Notification.Builder(ctx, App.CH_ALERTS)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ACCENT)
                .setContentTitle("Tu estado")
                .setContentText(body)
                .setContentIntent(PendingIntent.getActivity(
                    ctx, STATUS_VIEWS_ID, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setAutoCancel(true)
                .build()
        )
    }

    /** Quien programó un mensaje confía en que salió: si no salió, hay que avisarle. */
    fun scheduledFailed(d: JSONObject) {
        val jid = d.optString("to").ifEmpty { return }
        fun text(k: String) = if (d.isNull(k)) "" else d.optString(k)
        val name = text("chat_name").ifEmpty { Db.getChat(jid)?.name.orEmpty() }
        val preview = text("text").ifEmpty { text("source_name") }.ifEmpty { "Mensaje" }
        nm.notify(
            idFor("programado_${d.optString("id")}"),
            Notification.Builder(ctx, App.CH_MESSAGES)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ACCENT)
                .setContentTitle("No se envió tu mensaje programado a $name")
                .setContentText(preview)
                .setStyle(Notification.BigTextStyle().bigText("$preview\n${text("error")}".trim()))
                .setContentIntent(openChat(jid))
                .setAutoCancel(true)
                .build()
        )
    }

    /**
     * Android 11 en adelante solo trata como conversación (sección propia, prioridad, foto del contacto)
     * a las notificaciones atadas a un acceso directo de larga duración.
     */
    private fun publishShortcut(jid: String, name: String, person: Person, icon: Icon) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        logged("Notifier") { ctx.getSystemService(ShortcutManager::class.java).pushDynamicShortcut(shortcutFor(jid, name, person, icon, 0)) }
    }

    private fun shortcutFor(jid: String, name: String, person: Person, icon: Icon, rank: Int): ShortcutInfo {
        val open = Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(EXTRA_CHAT, jid)
        return ShortcutInfo.Builder(ctx, jid)
            .setShortLabel(name.ifEmpty { "Chat" })
            .setLongLived(true)
            .setPerson(person)
            .setIcon(icon)
            .setIntent(open)
            .setRank(rank)
            // La segunda categoría lo ofrece en el menú de compartir de Android (ver res/xml/shortcuts.xml)
            .setCategories(setOf(ShortcutInfo.SHORTCUT_CATEGORY_CONVERSATION, "com.advancedwhatsapp.app.category.SHARE"))
            .build()
    }

    private var shareSignature = ""
    private var shareRefreshedAt = 0L

    /**
     * Los chats más recientes como destinos directos del menú de compartir. Barato de llamar seguido: solo toca
     * Android cuando cambió el conjunto de chats y pasaron [SHARE_REFRESH_MS] (hay límite de llamadas en segundo plano).
     */
    fun refreshShareTargets() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val chats = Db.getChats(filter = ChatFilter.Inbox, limit = 3 * MAX_SHARE_TARGETS)
            .filter { !ChatLock.isLocked(it.jid) && !ChatLock.isHidden(it.jid) }   // el menú de compartir no es el lugar para estos
            .take(MAX_SHARE_TARGETS)
        val signature = shareSignature(chats)
        val now = System.currentTimeMillis()
        if (signature == shareSignature || now - shareRefreshedAt < SHARE_REFRESH_MS) return
        val manager = ctx.getSystemService(ShortcutManager::class.java)
        val shortcuts = chats.take(manager.maxShortcutCountPerActivity).mapIndexed { i, chat ->
            val icon = Icon.createWithBitmap(avatarBitmap(chat))
            shortcutFor(chat.jid, chat.name, Person.Builder().setName(chat.name).setKey(chat.jid).setIcon(icon).build(), icon, i)
        }
        shareRefreshedAt = now
        if (logged("Notifier") { manager.setDynamicShortcuts(shortcuts) }.getOrDefault(false)) shareSignature = signature
    }

    /** Qué chats, con su nombre y foto, hay en la lista; el orden no cuenta (no vale una llamada a Android). */
    fun shareSignature(chats: List<Chat>): String =
        chats.map { it.jid + "\u0001" + it.name + "\u0001" + it.avatarPath.orEmpty() }.sorted().joinToString("\u0002")

    /** La foto bajada del mensaje como URI para la notificación; SystemUI necesita permiso para leerla. */
    private fun imageUri(m: com.advancedwhatsapp.app.data.Message): Uri? = logged("Notifier") {
        val file = File(m.mediaPath ?: return null)
        if (!file.isFile || file.length() == 0L) return null
        FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file).also {
            ctx.grantUriPermission("com.android.systemui", it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }.getOrNull()

    /** Si el aviso del chat sigue a la vista, lo rearma (sin sonido): llegó la foto que le faltaba. */
    fun refreshIfShown(jid: String) {
        if (nm.activeNotifications.any { it.id == idFor(jid) }) message(jid, alert = false)
    }

    /** Foto achicada (la original pesa de más para una notificación) o, si no hay, la inicial del contacto. */
    private fun avatarBitmap(chat: Chat): Bitmap =
        chat.avatarPath?.let { p -> logged("Notifier") { decodeAvatar(p) }.getOrNull() } ?: letterAvatar(chat.name, chat.jid)

    private fun decodeAvatar(path: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = Photos.sampleSize(bounds.outWidth, bounds.outHeight, AVATAR_PX) }
        val raw = BitmapFactory.decodeFile(path, options) ?: return null
        return ThumbnailUtils.extractThumbnail(raw, AVATAR_PX, AVATAR_PX, ThumbnailUtils.OPTIONS_RECYCLE_INPUT)
    }

    private fun letterAvatar(name: String, jid: String): Bitmap {
        val bitmap = Bitmap.createBitmap(AVATAR_PX, AVATAR_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(AVATAR_COLORS[(jid.hashCode() and 0x7fffffff) % AVATAR_COLORS.size])
        val letter = name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = AVATAR_PX * 0.46f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        canvas.drawText(letter, AVATAR_PX / 2f, AVATAR_PX / 2f - (paint.descent() + paint.ascent()) / 2, paint)
        return bitmap
    }

    fun call(d: JSONObject) {
        val jid = d.optString("chat_jid").ifEmpty { return }
        val id = idFor("call_$jid")
        when (d.optString("status")) {
            "offer", "ringing" -> {
                if (d.optBoolean("offline") || !Prefs.notifications) return
                val kind = if (d.optBoolean("is_video")) "Videollamada" else "Llamada"
                nm.notify(
                    id,
                    Notification.Builder(ctx, App.CH_CALLS)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setColor(ACCENT)
                        .setContentTitle("$kind de ${d.optString("name")}")
                        .setContentText("Atendela en la app oficial de WhatsApp")
                        .setContentIntent(openChat(jid))
                        .setCategory(Notification.CATEGORY_CALL)
                        .setAutoCancel(true)
                        .setTimeoutAfter(CALL_TIMEOUT_MS)   // por si nunca llega el aviso de que terminó
                        .build()
                )
            }
            else -> nm.cancel(id)
        }
    }

    /** Al abrir o leer el chat: se quita su aviso y el resumen se pone al día (o se va si era el último). */
    fun cancel(jid: String) {
        nm.cancel(idFor(jid))
        val had = synchronized(shown) { shown.remove(jid) != null }
        if (had) updateSummary()
    }

    /**
     * El globo del ícono sale de las notificaciones que siguen puestas: se quitan las de los chats ya leídos y se
     * actualiza el número de las demás. Va al abrir la app, al leer un chat y al leer desde el teléfono.
     */
    fun sync() {
        logged("Notifier") {
            for (sbn in nm.activeNotifications) {
                if (sbn.notification.channelId !in MESSAGE_CHANNELS || sbn.id == SUMMARY_ID) continue
                val jid = sbn.notification.shortcutId ?: continue   // las de aviso de falla no llevan atajo: se dejan
                refresh(jid)
            }
            // Tras reiniciar la app el resumen no sabe qué quedó puesto: si no quedó ningún chat, se va
            if (synchronized(shown) { shown.isEmpty() }) nm.cancel(SUMMARY_ID)
        }
    }

    private fun openChat(jid: String): PendingIntent = PendingIntent.getActivity(
        ctx, idFor(jid),
        Intent(ctx, MainActivity::class.java).putExtra(EXTRA_CHAT, jid).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun broadcast(jid: String, action: String, mutability: Int): PendingIntent = PendingIntent.getBroadcast(
        ctx, (action + jid).hashCode(),
        Intent(ctx, NotificationReceiver::class.java).setAction(action).putExtra(EXTRA_CHAT, jid),
        mutability or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    const val ACTION_REPLY = "responder"
    const val ACTION_READ = "leido"
    const val ACTION_DISMISS = "descartado"
    const val ACTION_DISMISS_ALL = "descartados"
    const val KEY_REPLY = "respuesta"
    const val ACCENT = 0xFF3B8BEB.toInt()   // azul del tema
    private const val GROUP_KEY = "com.advancedwhatsapp.app.MENSAJES"
    private const val SUMMARY_ID = 0x7003
    private const val CATCH_UP_SEC = 10 * 60L
    private val MESSAGE_CHANNELS = setOf(App.CH_MESSAGES, App.CH_GROUPS, App.CH_QUIET)
    private const val AVATAR_PX = 192
    private const val CALL_TIMEOUT_MS = 90_000L
    private val AVATAR_COLORS = intArrayOf(
        0xFF3B8BEB.toInt(), 0xFF1FA37F.toInt(), 0xFF8E5BC2.toInt(), 0xFFC2566F.toInt(), 0xFFD9822B.toInt(), 0xFF4C8C5A.toInt(),
    )
}

/**
 * Acciones de la notificación: «Responder» (inline), «Marcar como leído» y el descarte. Si el proceso estaba dormido y
 * el gateway todavía no levantó, lo arranca y reintenta el envío unos segundos antes de dar la respuesta por fallida.
 */
class NotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Notifier.ACTION_DISMISS -> { Notifier.dismissed(intent.getStringExtra(Notifier.EXTRA_CHAT)); return }
            Notifier.ACTION_DISMISS_ALL -> { Notifier.dismissed(null); return }
        }
        val jid = intent.getStringExtra(Notifier.EXTRA_CHAT) ?: return
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Notifier.KEY_REPLY)?.toString()
        val done = goAsync()
        thread(name = "notify-action") {
            try {
                if (intent.action == Notifier.ACTION_REPLY && !text.isNullOrBlank()) {
                    if (!sendWithRetry(context, jid, text.trim())) {
                        Notifier.replyFailed(jid, text)   // lo que escribiste no puede perderse sin avisar
                        return@thread
                    }
                }
                logged("Notifier") { Actions.markRead(jid) }
                Notifier.cancel(jid)
            } finally {
                done.finish()
            }
        }
    }

    /** Solo reintenta si el mensaje seguro no salió (gateway arrancando o sin conexión): así nunca se duplica. */
    private fun sendWithRetry(context: Context, jid: String, text: String): Boolean {
        val deadline = System.currentTimeMillis() + REPLY_WAIT_MS
        var started = false
        while (true) {
            val error = runCatching { Actions.sendText(jid, text) }.exceptionOrNull() ?: return true   // esperable: se reintenta mientras el gateway arranca
            // No atendió (arrancando) o WhatsApp todavía no conectó (503): en los dos casos el mensaje no salió
            val retry = error is GatewayException && (error.unreachable || error.code == 503)
            if (!retry || System.currentTimeMillis() > deadline) return false
            if (!started) {
                started = true
                logged("Notifier") { GatewayService.start(context) }
            }
            try { Thread.sleep(2_000) } catch (e: InterruptedException) { return false }
        }
    }

    private companion object {
        const val REPLY_WAIT_MS = 25_000L   // dentro del margen de goAsync() de un broadcast en segundo plano
    }
}
