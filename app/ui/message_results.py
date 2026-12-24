"""
Advanced WhatsApp - Mensajes encontrados por el buscador de la lista de chats
=============================================================================
Debajo de los chats que coinciden, los mensajes de todas las conversaciones que contienen lo escrito (como en WhatsApp).
La consulta corre en un hilo aparte: con mucho historial no frena lo que se está escribiendo.
"""

import threading

from PySide6.QtCore import Qt, Signal, QSize
from PySide6.QtWidgets import QWidget, QVBoxLayout, QHBoxLayout, QLabel, QListWidget, QListWidgetItem

from app import chat_lock, wa_format
from app.db import fold_search, search_messages
from app.logger import log_warning
from app.ui.chat_list import ElidedLabel, format_whatsapp_timestamp, resolve_display_name
from app.ui.theme import C, R_LG

MIN_CHARS = 2      # con una sola letra coincide casi todo
MAX_RESULTS = 40
ROW_HEIGHT = 54


def make_snippet(text: str, term: str, lead: int = 18) -> str:
    """Una línea del mensaje, recortada por delante para que la coincidencia no quede fuera de la vista."""
    line = " ".join(wa_format.strip(text).split())
    at = fold_search(line).find(fold_search(term.strip()))
    if at > lead:
        start = at - lead
        space = line.find(" ", start, at)
        line = "…" + line[space + 1 if space >= 0 else start:]
    return line[:200]


def _preview(hit: dict, term: str) -> str:
    mark = {"transcript": "🎵 ", "image_desc": "📷 ", "image_ocr": "📷 "}.get(hit["match_field"], "")
    if hit.get("from_me"):
        who = "Tú: "
    elif hit["chat"]["jid"].endswith("@g.us") and hit.get("sender_name"):
        who = f"{hit['sender_name']}: "
    else:
        who = ""
    return f"{who}{mark}{make_snippet(hit['match_text'], term)}"


class _ResultRow(QWidget):
    def __init__(self, hit: dict, term: str, parent=None):
        super().__init__(parent)
        lay = QVBoxLayout(self)
        lay.setContentsMargins(10, 7, 10, 7)
        lay.setSpacing(2)
        top = QHBoxLayout()
        top.setSpacing(8)
        name = ElidedLabel(resolve_display_name(hit["chat"]))
        name.setStyleSheet(f"color: {C['text']}; font-size: 13px; font-weight: 600;")
        top.addWidget(name, stretch=1)
        when = QLabel(format_whatsapp_timestamp(hit.get("timestamp") or 0))
        when.setStyleSheet(f"color: {C['text_3']}; font-size: 11px;")
        top.addWidget(when)
        lay.addLayout(top)
        self.lbl_preview = ElidedLabel(_preview(hit, term))
        self.lbl_preview.setStyleSheet(f"color: {C['text_2']}; font-size: 12px;")
        lay.addWidget(self.lbl_preview)


class MessageResultsPanel(QWidget):
    message_chosen = Signal(str, str, str)    # jid del chat, id del mensaje, lo buscado
    results_changed = Signal()
    _found = Signal(int, str, object)         # pedido, término, resultados (desde el hilo)

    def __init__(self, parent=None):
        super().__init__(parent)
        self._seq = 0
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)
        lay.setSpacing(0)
        self.lbl_title = QLabel()
        self.lbl_title.setStyleSheet(f"color: {C['accent_hi']}; font-size: 11px; font-weight: 600; "
                                     f"padding: 10px 18px 4px 18px; border-top: 1px solid {C['border']};")
        lay.addWidget(self.lbl_title)
        self.list_widget = QListWidget()
        self.list_widget.setVerticalScrollMode(QListWidget.ScrollPerPixel)
        self.list_widget.verticalScrollBar().setSingleStep(18)
        self.list_widget.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.list_widget.setStyleSheet(
            f"QListWidget {{ background: transparent; border: none; padding: 0 8px; }}"
            f"QListWidget::item {{ background: transparent; border: none; border-radius: {R_LG}px; }}"
            f"QListWidget::item:hover {{ background: {C['hover']}; }}"
            f"QListWidget::item:selected {{ background: {C['selected']}; }}")
        self.list_widget.itemClicked.connect(self._choose)
        self.list_widget.itemActivated.connect(self._choose)
        lay.addWidget(self.list_widget, stretch=1)
        self._found.connect(self._on_found)
        self.hide()

    def count(self) -> int:
        return self.list_widget.count()

    def search(self, term: str):
        """Busca `term` en segundo plano; un pedido nuevo deja sin efecto al anterior."""
        term = (term or "").strip()
        self._seq += 1
        if len(term) < MIN_CHARS:
            self._show([], "")
            return
        seq = self._seq

        def work():
            try:
                hits = search_messages(term, limit=MAX_RESULTS)
            except Exception as e:
                log_warning("[Buscar] No se pudieron buscar mensajes", e)
                hits = []
            try:
                self._found.emit(seq, term, hits)
            except RuntimeError as e:   # la ventana se cerró mientras se buscaba
                log_warning("[Buscar] La búsqueda terminó con la ventana cerrada", e)

        threading.Thread(target=work, daemon=True).start()

    def clear(self):
        self.search("")

    def _on_found(self, seq: int, term: str, hits: list):
        if seq == self._seq:   # si ya se escribió otra cosa, este resultado es viejo
            self._show(hits, term)

    def _show(self, hits: list, term: str):
        self.list_widget.clear()
        for hit in hits:
            item = QListWidgetItem(self.list_widget)
            item.setSizeHint(QSize(0, ROW_HEIGHT))
            item.setData(Qt.UserRole, (hit["chat"]["jid"], hit["id"], term))
            self.list_widget.setItemWidget(item, _ResultRow(hit, term))
        self.lbl_title.setText(f"MENSAJES · los {MAX_RESULTS} más recientes" if len(hits) >= MAX_RESULTS
                               else "MENSAJES")
        self.setVisible(bool(hits))
        self.results_changed.emit()

    def drop_locked(self):
        """Saca lo que sea de un chat que se bloqueó con los resultados a la vista."""
        removed = False
        for i in range(self.list_widget.count() - 1, -1, -1):
            if chat_lock.is_locked(self.list_widget.item(i).data(Qt.UserRole)[0]):
                self.list_widget.takeItem(i)
                removed = True
        if removed:
            self.setVisible(self.list_widget.count() > 0)

    def open_first(self) -> bool:
        item = self.list_widget.item(0)
        if item:
            self._choose(item)
        return bool(item)

    def focus_first(self):
        self.list_widget.setFocus()
        self.list_widget.setCurrentRow(0)

    def _choose(self, item: QListWidgetItem):
        self.message_chosen.emit(*item.data(Qt.UserRole))
