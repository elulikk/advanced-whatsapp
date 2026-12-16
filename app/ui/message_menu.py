from typing import List, Optional, Tuple
from PySide6.QtWidgets import (
    QWidget, QVBoxLayout, QHBoxLayout, QLabel, QPushButton, QFrame, QDialog,
    QLineEdit, QListWidget, QListWidgetItem, QMessageBox, QGraphicsDropShadowEffect, QPlainTextEdit
)
from PySide6.QtCore import Qt, Signal, QPoint, QRectF, QSize, QEvent
from PySide6.QtGui import QGuiApplication, QCursor, QPainter, QColor

from app.db import get_chats
from app.ui.chat_list import resolve_display_name
from app.ui.theme import C, R_SM, R_LG
from app.ui.icons import pixmap, icon
from app.ui.effects import HoverFade, overlay

QUICK_REACTIONS = ["👍", "❤️", "😂", "😮", "😢", "🙏"]
MORE_REACTIONS = ["🔥", "🎉", "👏", "😍", "🤔", "😡", "👎", "😅", "🙌", "💯", "✅", "😭"]

MAX_FORWARD_TARGETS = 5   # WhatsApp limita a 5 chats por reenvío
SHADOW = 14               # margen transparente alrededor de los popups para que entre la sombra


def add_shadow(widget: QWidget):
    fx = QGraphicsDropShadowEffect(widget)
    fx.setBlurRadius(24)
    fx.setOffset(0, 4)
    fx.setColor(QColor(0, 0, 0, 150))
    widget.setGraphicsEffect(fx)


class ReactionBar(QFrame):
    """Fila de reacciones en forma de píldora. Emite el emoji elegido ('' = quitar la propia)."""
    emoji_chosen = Signal(str)

    def __init__(self, current: str = "", parent=None):
        super().__init__(parent)
        self._current = current
        self.setObjectName("reactionBar")
        self.setStyleSheet(f"""
            QFrame#reactionBar {{ background-color: {C['surface']}; border: 1px solid {C['border']}; border-radius: 21px; }}
            QPushButton {{ border: none; border-radius: 16px; font-size: 18px; padding: 0; background: transparent;
                          min-height: 32px; max-height: 32px; }}
            QPushButton:hover {{ background-color: {C['hover']}; }}
            QPushButton:pressed {{ background-color: {C['selected']}; }}
            QPushButton[mine="true"] {{ background-color: {C['accent_dim']}; }}
        """)
        self._row = QHBoxLayout(self)
        self._row.setContentsMargins(5, 5, 5, 5)
        self._row.setSpacing(2)
        for e in QUICK_REACTIONS:
            self._row.addWidget(self._button(e))
        more = QPushButton()
        more.setIcon(icon("plus", C["text_2"], active_color=C["text"]))
        more.setIconSize(QSize(18, 18))
        more.setFixedSize(32, 32)
        more.setToolTip("Más reacciones")
        more.setCursor(Qt.PointingHandCursor)
        more.clicked.connect(self._expand)
        self._row.addWidget(more)
        self._more_btn = more

    def _button(self, emoji: str) -> QPushButton:
        b = QPushButton(emoji)
        b.setFixedSize(32, 32)
        b.setCursor(Qt.PointingHandCursor)
        b.setProperty("mine", "true" if emoji == self._current else "false")
        b.clicked.connect(lambda: self.emoji_chosen.emit("" if emoji == self._current else emoji))
        return b

    def _expand(self):
        self._more_btn.hide()
        for e in MORE_REACTIONS:
            self._row.addWidget(self._button(e))
        self.updateGeometry()
        win = self.window()
        if win is not self:
            win.adjustSize()


def _place_popup(popup: QWidget, anchor: QPoint):
    """Coloca un popup en `anchor` sin que se salga de la pantalla (descontando el margen de la sombra)."""
    popup.adjustSize()
    anchor = anchor - QPoint(SHADOW, SHADOW // 2)
    screen = QGuiApplication.screenAt(anchor) or QGuiApplication.primaryScreen()
    area = screen.availableGeometry()
    x = min(max(anchor.x(), area.left() + 4), area.right() - popup.width() - 4)
    y = anchor.y()
    if y + popup.height() > area.bottom() - 4:
        y = max(area.top() + 4, anchor.y() - popup.height())
    popup.move(x, y)


class _MenuRow(QPushButton):
    """Fila del menú de mensaje: icono de línea + texto, con resaltado redondeado que aparece con un fundido."""

    def __init__(self, icon_name: str, label: str, enabled: bool = True, danger: bool = False, parent=None):
        super().__init__(parent)
        self.setEnabled(enabled)
        self.setCursor(Qt.PointingHandCursor if enabled else Qt.ArrowCursor)
        self._fade = HoverFade(self)
        lay = QHBoxLayout(self)
        lay.setContentsMargins(10, 0, 24, 0)
        lay.setSpacing(10)
        if not enabled:
            color, icon_color = C["text_3"], C["text_3"]
        elif danger:
            color, icon_color = "#f0a39e", C["danger"]
        else:
            color, icon_color = C["text"], C["text_2"]
        ico = QLabel()
        ico.setFixedSize(18, 18)
        ico.setAlignment(Qt.AlignCenter)
        if icon_name:
            ico.setPixmap(pixmap(icon_name, icon_color, 16))
        txt = QLabel(label)
        txt.setStyleSheet(f"color: {color}; font-size: 13px; background: transparent;")
        for w in (ico, txt):
            w.setAttribute(Qt.WA_TransparentForMouseEvents)
        lay.addWidget(ico)
        lay.addWidget(txt, stretch=1)
        self.setStyleSheet("QPushButton { background: transparent; border: none; text-align: left; "
                           "min-height: 32px; max-height: 32px; padding: 0; }")

    def paintEvent(self, e):
        h = self._fade.value if self.isEnabled() else 0.0
        if h > 0.002 or self.isDown():
            p = QPainter(self)
            p.setRenderHint(QPainter.Antialiasing)
            p.setPen(Qt.NoPen)
            p.setBrush(overlay(0.11 if self.isDown() else 0.075 * h))
            p.drawRoundedRect(QRectF(self.rect()), R_SM, R_SM)
            p.end()


class MessageContextMenu(QFrame):
    """
    Menú contextual de un mensaje, como el de WhatsApp: barra de reacciones y lista de acciones.
    `actions` = [(clave, icono, texto, habilitada)]; una clave None dibuja un separador.
    El icono es un nombre de icons.py; «delete» se muestra en rojo.
    """
    action_chosen = Signal(str)
    emoji_chosen = Signal(str)

    def __init__(self, current_emoji: str, actions: List[Tuple[Optional[str], str, str, bool]], parent=None):
        super().__init__(parent, Qt.Popup | Qt.FramelessWindowHint | Qt.NoDropShadowWindowHint)
        self.setAttribute(Qt.WA_TranslucentBackground)
        outer = QVBoxLayout(self)
        outer.setContentsMargins(SHADOW, SHADOW // 2, SHADOW, SHADOW + 4)
        outer.setSpacing(6)

        bar = ReactionBar(current_emoji)
        bar.emoji_chosen.connect(self._on_emoji)
        add_shadow(bar)
        outer.addWidget(bar, alignment=Qt.AlignLeft)

        card = QFrame()
        card.setObjectName("menuCard")
        card.setStyleSheet(f"QFrame#menuCard {{ background-color: {C['surface']}; border: 1px solid {C['border']}; "
                           f"border-radius: {R_LG}px; }}")
        card.setMinimumWidth(200)
        add_shadow(card)
        lay = QVBoxLayout(card)
        lay.setContentsMargins(5, 5, 5, 5)
        lay.setSpacing(0)
        for key, icon_name, label, enabled in actions:
            if key is None:
                sep = QFrame()
                sep.setFixedHeight(11)
                sep.setStyleSheet(f"background: transparent; border: none; border-top: 1px solid {C['border']}; "
                                  f"margin: 5px 6px 0 6px;")
                lay.addWidget(sep)
                continue
            row = _MenuRow(icon_name, label, enabled, danger=(key == "delete"))
            row.clicked.connect(lambda _=False, k=key: self._on_action(k))
            lay.addWidget(row)
        outer.addWidget(card)

    def _on_action(self, key: str):
        self.close()
        self.action_chosen.emit(key)

    def _on_emoji(self, emoji: str):
        self.close()
        self.emoji_chosen.emit(emoji)

    def popup_at_cursor(self):
        _place_popup(self, QCursor.pos())
        self.show()


class _ReactorRow(QPushButton):
    """Fila de «quién reaccionó»: nombre a la izquierda, emoji a la derecha. Solo la propia se puede tocar (la quita)."""

    def __init__(self, name: str, emoji: str, mine: bool, parent=None):
        super().__init__(parent)
        self.setEnabled(True)
        self.setCursor(Qt.PointingHandCursor if mine else Qt.ArrowCursor)
        self._fade = HoverFade(self) if mine else None
        lay = QHBoxLayout(self)
        lay.setContentsMargins(10, 0, 10, 0)
        lay.setSpacing(10)
        texts = QVBoxLayout()
        texts.setSpacing(0)
        who = QLabel(name)
        who.setStyleSheet(f"color: {C['text']}; font-size: 13px; background: transparent;")
        texts.addWidget(who)
        labels = [who]
        if mine:
            hint = QLabel("Tocá para quitarla")
            hint.setStyleSheet(f"color: {C['text_3']}; font-size: 11px; background: transparent;")
            texts.addWidget(hint)
            labels.append(hint)
            self.setToolTip("Quitar tu reacción")
        em = QLabel(emoji)
        em.setStyleSheet("font-size: 18px; background: transparent;")
        labels.append(em)
        for w in labels:
            w.setAttribute(Qt.WA_TransparentForMouseEvents)
        lay.addLayout(texts, stretch=1)
        lay.addWidget(em)
        self.setStyleSheet("QPushButton { background: transparent; border: none; text-align: left; "
                           "min-height: 40px; max-height: 40px; padding: 0; }")

    def paintEvent(self, e):
        if self._fade is not None:
            _MenuRow.paintEvent(self, e)


class ReactionDetailsPopup(QFrame):
    """Quién reaccionó con qué, como al tocar las reacciones en WhatsApp: pestañas por emoji y una fila por persona.
    `people` = [(emoji, nombre, es_mía)]. Tocar la propia la quita; «Reaccionar» abre el selector."""
    remove_mine = Signal()
    change_requested = Signal()

    def __init__(self, people: List[Tuple[str, str, bool]], parent=None):
        super().__init__(parent, Qt.Popup | Qt.FramelessWindowHint | Qt.NoDropShadowWindowHint)
        self.setAttribute(Qt.WA_TranslucentBackground)
        # La propia primero, como en WhatsApp; el resto en orden de llegada
        self._people = sorted(people, key=lambda p: not p[2])
        outer = QVBoxLayout(self)
        outer.setContentsMargins(SHADOW, SHADOW // 2, SHADOW, SHADOW + 4)
        card = QFrame()
        card.setObjectName("reactCard")
        card.setStyleSheet(f"""
            QFrame#reactCard {{ background-color: {C['surface']}; border: 1px solid {C['border']};
                               border-radius: {R_LG}px; }}
            QPushButton#tab {{ border: none; border-radius: 13px; padding: 3px 10px; font-size: 13px;
                              color: {C['text_2']}; background: transparent; }}
            QPushButton#tab:hover {{ background-color: {C['hover']}; }}
            QPushButton#tab:checked {{ background-color: {C['accent_dim']}; color: {C['text']}; }}
        """)
        card.setMinimumWidth(260)
        add_shadow(card)
        lay = QVBoxLayout(card)
        lay.setContentsMargins(8, 8, 8, 8)
        lay.setSpacing(4)

        counts: dict = {}
        for emoji, _, _ in self._people:
            counts[emoji] = counts.get(emoji, 0) + 1
        tabs = QHBoxLayout()
        tabs.setSpacing(2)
        self._tabs = []
        for key, label in [("", f"Todas {len(self._people)}")] + [(e, f"{e} {n}") for e, n in counts.items()]:
            b = QPushButton(label)
            b.setObjectName("tab")
            b.setCheckable(True)
            b.setCursor(Qt.PointingHandCursor)
            b.clicked.connect(lambda _=False, k=key: self._filter(k))
            tabs.addWidget(b)
            self._tabs.append((key, b))
        tabs.addStretch()
        lay.addLayout(tabs)
        sep = QFrame()
        sep.setFixedHeight(1)
        sep.setStyleSheet(f"background-color: {C['border']}; border: none;")
        lay.addWidget(sep)

        self._rows = []
        for emoji, name, mine in self._people:
            row = _ReactorRow("Tú" if mine else name, emoji, mine)
            if mine:
                row.clicked.connect(self._on_remove)
            lay.addWidget(row)
            self._rows.append((emoji, row))

        react = _MenuRow("smile", "Reaccionar…", True)
        react.clicked.connect(self._on_change)
        sep2 = QFrame()
        sep2.setFixedHeight(1)
        sep2.setStyleSheet(f"background-color: {C['border']}; border: none;")
        lay.addWidget(sep2)
        lay.addWidget(react)
        outer.addWidget(card)
        self._filter("")

    def _filter(self, emoji: str):
        for key, b in self._tabs:
            b.setChecked(key == emoji)
        for e, row in self._rows:
            row.setVisible(not emoji or e == emoji)
        self.adjustSize()

    def _on_remove(self):
        self.close()
        self.remove_mine.emit()

    def _on_change(self):
        self.close()
        self.change_requested.emit()

    def popup_at_cursor(self):
        _place_popup(self, QCursor.pos())
        self.show()


class ForwardDialog(QDialog):
    """Elige a qué chats reenviar los mensajes seleccionados."""

    def __init__(self, count: int, parent=None):
        super().__init__(parent)
        self.setWindowTitle("Reenviar mensaje" if count == 1 else f"Reenviar {count} mensajes")
        self.resize(400, 500)
        self.setModal(True)
        self._chats: List[dict] = []
        self._checked: dict = {}     # jid -> chat, conserva la selección al filtrar
        lay = QVBoxLayout(self)
        lay.setContentsMargins(16, 14, 16, 14)
        lay.setSpacing(10)
        title = QLabel("Reenviar a… (hasta 5 chats)")
        title.setStyleSheet("font-size: 15px; font-weight: 600;")
        lay.addWidget(title)

        self.txt_search = QLineEdit()
        self.txt_search.setObjectName("searchField")
        self.txt_search.setPlaceholderText("Buscar chat")
        self.txt_search.addAction(icon("search", C["text_3"]), QLineEdit.LeadingPosition)
        self.txt_search.setClearButtonEnabled(True)
        self.txt_search.textChanged.connect(self._render)
        lay.addWidget(self.txt_search)

        self.list = QListWidget()
        self.list.setObjectName("framedList")
        self.list.itemDoubleClicked.connect(
            lambda it: it.setCheckState(Qt.Unchecked if it.checkState() == Qt.Checked else Qt.Checked))
        self.list.itemChanged.connect(self._on_item_changed)
        lay.addWidget(self.list, stretch=1)

        row = QHBoxLayout()
        row.setSpacing(8)
        self.lbl_count = QLabel("")
        self.lbl_count.setObjectName("subtle")
        row.addWidget(self.lbl_count)
        row.addStretch()
        btn_cancel = QPushButton("Cancelar")
        btn_cancel.clicked.connect(self.reject)
        row.addWidget(btn_cancel)
        self.btn_send = QPushButton("Reenviar")
        self.btn_send.setObjectName("btnSend")
        self.btn_send.setIcon(icon("forward", C["on_accent"], active_color=C["on_accent"]))
        self.btn_send.clicked.connect(self.accept)
        row.addWidget(self.btn_send)
        for b in (btn_cancel, self.btn_send):
            b.setCursor(Qt.PointingHandCursor)
        lay.addLayout(row)

        self._render()

    def _render(self, *_):
        term = self.txt_search.text().strip()
        self.list.blockSignals(True)
        self.list.clear()
        for chat in get_chats(search=term or None, limit=300):
            jid = chat.get("jid")
            if not jid:
                continue
            item = QListWidgetItem(resolve_display_name(chat))
            item.setFlags(item.flags() | Qt.ItemIsUserCheckable)
            item.setCheckState(Qt.Checked if jid in self._checked else Qt.Unchecked)
            item.setData(Qt.UserRole, chat)
            self.list.addItem(item)
        self.list.blockSignals(False)
        self._update_state()

    def _on_item_changed(self, item: QListWidgetItem):
        chat = item.data(Qt.UserRole)
        jid = chat.get("jid")
        if item.checkState() == Qt.Checked:
            if len(self._checked) >= MAX_FORWARD_TARGETS:
                self.list.blockSignals(True)
                item.setCheckState(Qt.Unchecked)
                self.list.blockSignals(False)
                QMessageBox.information(self, "Reenviar", f"Puedes reenviar a un máximo de {MAX_FORWARD_TARGETS} chats a la vez.")
                return
            self._checked[jid] = chat
        else:
            self._checked.pop(jid, None)
        self._update_state()

    def _update_state(self):
        n = len(self._checked)
        self.lbl_count.setText(f"{n} chat{'s' if n != 1 else ''} seleccionado{'s' if n != 1 else ''}")
        self.btn_send.setEnabled(n > 0)

    def selected_chats(self) -> List[dict]:
        return list(self._checked.values())


EDIT_WINDOW_SECONDS = 15 * 60   # WhatsApp deja editar un mensaje propio durante 15 minutos


def can_edit(msg: dict, now: Optional[float] = None) -> bool:
    """Mensaje de texto propio, no eliminado y enviado hace menos de 15 minutos."""
    import time
    if not msg or not msg.get("from_me") or (msg.get("media_type") or "text") != "text":
        return False
    if not (msg.get("text") or "").strip():
        return False
    return (now if now is not None else time.time()) - (msg.get("timestamp") or 0) < EDIT_WINDOW_SECONDS


class EditMessageDialog(QDialog):
    """Cambia el texto de un mensaje propio. Enter guarda, Shift+Enter agrega un salto de línea, Esc cancela."""

    def __init__(self, text: str, parent=None):
        super().__init__(parent)
        self.setWindowTitle("Editar mensaje")
        self.resize(440, 220)
        self.setModal(True)
        self._original = (text or "").strip()
        lay = QVBoxLayout(self)
        lay.setContentsMargins(16, 14, 16, 14)
        lay.setSpacing(10)
        title = QLabel("Editar mensaje")
        title.setStyleSheet(f"font-size: 15px; font-weight: 600; color: {C['text']};")
        lay.addWidget(title)
        hint = QLabel("Se cambia para todos y queda marcado como «Editado». Enter guarda · Shift+Enter, salto de línea.")
        hint.setObjectName("subtle")
        hint.setWordWrap(True)
        lay.addWidget(hint)

        self.editor = QPlainTextEdit(self._original)
        self.editor.setStyleSheet(f"""
            QPlainTextEdit {{ background-color: {C['raised']}; border: 1px solid {C['border']};
                              border-radius: {R_SM}px; padding: 6px 8px; color: {C['text']}; font-size: 13px; }}
            QPlainTextEdit:focus {{ border-color: {C['accent']}; }}
        """)
        self.editor.installEventFilter(self)
        self.editor.textChanged.connect(self._update_state)
        cur = self.editor.textCursor()
        cur.movePosition(cur.MoveOperation.End)
        self.editor.setTextCursor(cur)
        lay.addWidget(self.editor, stretch=1)

        row = QHBoxLayout()
        row.setSpacing(8)
        row.addStretch()
        btn_cancel = QPushButton("Cancelar")
        btn_cancel.clicked.connect(self.reject)
        row.addWidget(btn_cancel)
        self.btn_save = QPushButton("Guardar")
        self.btn_save.setObjectName("btnSend")
        self.btn_save.setIcon(icon("check", C["on_accent"], active_color=C["on_accent"]))
        self.btn_save.clicked.connect(self._try_accept)
        row.addWidget(self.btn_save)
        for b in (btn_cancel, self.btn_save):
            b.setCursor(Qt.PointingHandCursor)
        lay.addLayout(row)
        self._update_state()
        self.editor.setFocus()

    def new_text(self) -> str:
        return self.editor.toPlainText().strip()

    def _changed(self) -> bool:
        return bool(self.new_text()) and self.new_text() != self._original

    def _update_state(self):
        self.btn_save.setEnabled(self._changed())

    def _try_accept(self):
        if self._changed():
            self.accept()

    def eventFilter(self, obj, event):
        if obj is self.editor and event.type() == QEvent.KeyPress \
                and event.key() in (Qt.Key_Return, Qt.Key_Enter) and not (event.modifiers() & Qt.ShiftModifier):
            self._try_accept()
            return True
        return super().eventFilter(obj, event)
