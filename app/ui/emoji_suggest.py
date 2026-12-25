"""Sugerencias de emojis mientras se escribe: «:risa» abre una lista sobre el campo de mensaje, como en WhatsApp.

La lista no toma el foco: se sigue escribiendo y se elige con ↑/↓ + Enter o Tab (o con un clic); Esc la cierra.
Solo se abre al tipear (no al cargar un borrador ni al pegar), así nunca aparece sin que se la haya provocado.
"""
from PySide6.QtCore import Qt, QEvent, QObject, QPoint, QSize
from PySide6.QtGui import QKeyEvent
from PySide6.QtWidgets import QListWidget, QListWidgetItem

from app import emojis, stickers
from app.logger import log_warning
from app.ui.theme import C, R_MD, R_SM

WIDTH = 320
ROW_H = 32


class EmojiSuggester(QObject):
    def __init__(self, edit):
        super().__init__(edit)
        self.edit = edit
        self._query = ""
        self.popup = QListWidget()
        self.popup.setFocusPolicy(Qt.NoFocus)
        self.popup.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.popup.setTextElideMode(Qt.ElideRight)
        self.popup.setCursor(Qt.PointingHandCursor)
        self.popup.setStyleSheet(f"""
            QListWidget {{ background-color: {C['surface']}; border: 1px solid {C['border']}; border-radius: {R_MD}px;
                          padding: 4px; font-size: 14px; color: {C['text_2']}; outline: none; }}
            QListWidget::item {{ padding: 0 8px; border-radius: {R_SM}px; }}
            QListWidget::item:hover {{ background-color: {C['hover']}; }}
            QListWidget::item:selected {{ background-color: {C['selected']}; color: {C['text']}; }}
        """)
        self.popup.hide()
        self.popup.itemClicked.connect(self._accept)
        edit.textChanged.connect(self._close_if_stale)
        edit.cursorPositionChanged.connect(self._close_if_stale)
        edit.installEventFilter(self)
        edit.destroyed.connect(self.popup.deleteLater)

    def is_open(self) -> bool:
        return not self.popup.isHidden()

    def close(self):
        self.popup.hide()

    def _current_query(self) -> str:
        cur = self.edit.textCursor()
        if cur.hasSelection():
            return ""
        # El bloque alcanza: la búsqueda nunca cruza un salto de línea (y evita líos de posiciones con emojis)
        block = cur.block().text().encode("utf-16-le")[: cur.positionInBlock() * 2]
        return emojis.trailing_query(block.decode("utf-16-le", errors="ignore"))

    def refresh(self):
        """Se llama después de cada tecla escrita."""
        query = self._current_query()
        if not query:
            self.close()
            return
        if query == self._query and self.is_open():
            return
        try:
            found = emojis.suggest(query, stickers.recent_emojis())
        except Exception as e:
            log_warning("[Emojis] No se pudieron armar las sugerencias", e)
            found = []
        if not found:
            self.close()
            return
        self._query = query
        self.popup.clear()
        for emoji, keys in found:
            item = QListWidgetItem(f"{emoji}   {keys}")
            item.setData(Qt.UserRole, emoji)
            item.setSizeHint(QSize(0, ROW_H))
            self.popup.addItem(item)
        self.popup.setCurrentRow(0)
        self._place()

    def _place(self):
        host = self.edit.window()
        if self.popup.parentWidget() is not host:
            self.popup.setParent(host)
        width = min(WIDTH, self.edit.width())
        height = self.popup.count() * ROW_H + 10
        top_left = self.edit.mapTo(host, QPoint(0, 0))
        self.popup.setGeometry(top_left.x(), max(0, top_left.y() - height - 6), width, height)
        self.popup.show()
        self.popup.raise_()

    def _close_if_stale(self):
        if self.is_open() and self._current_query() != self._query:
            self.close()

    def handle_key(self, event: QKeyEvent) -> bool:
        """True si la tecla la usó la lista y el campo de texto no tiene que procesarla."""
        if not self.is_open():
            return False
        key, mods = event.key(), event.modifiers()
        if mods & (Qt.ShiftModifier | Qt.ControlModifier | Qt.AltModifier):
            return False
        if key in (Qt.Key_Up, Qt.Key_Down):
            step = -1 if key == Qt.Key_Up else 1
            self.popup.setCurrentRow((self.popup.currentRow() + step) % self.popup.count())
            return True
        if key in (Qt.Key_Return, Qt.Key_Enter, Qt.Key_Tab):
            self._accept(self.popup.currentItem())
            return True
        if key == Qt.Key_Escape:
            self.close()
            return True
        return False

    def _accept(self, item: QListWidgetItem):
        query = self._current_query()
        self.close()
        if item is None or not query:
            return
        emoji = item.data(Qt.UserRole)
        cur = self.edit.textCursor()
        length = len(query.encode("utf-16-le")) // 2 + 1      # Qt cuenta en UTF-16; +1 por los dos puntos
        cur.setPosition(cur.position() - length, cur.MoveMode.KeepAnchor)
        cur.insertText(emoji)
        self.edit.setTextCursor(cur)
        try:
            stickers.add_recent_emoji(emoji)
        except OSError as e:
            log_warning("[Emojis] No se pudo guardar el emoji reciente", e)

    def eventFilter(self, obj, event):
        if event.type() in (QEvent.FocusOut, QEvent.Hide, QEvent.Resize, QEvent.Move):
            self.close()
        return False
