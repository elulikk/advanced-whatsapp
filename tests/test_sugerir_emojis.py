"""Sugerencias de emojis al escribir «:palabra» en el campo de mensaje."""
import os

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")

import pytest
from PySide6.QtCore import Qt
from PySide6.QtTest import QTest
from PySide6.QtWidgets import QApplication, QVBoxLayout, QWidget

from app import emojis, stickers
from app.ui.chat_view import MessageInputEdit
from app.ui.emoji_suggest import EmojiSuggester


def test_trailing_query():
    assert emojis.trailing_query(":risa") == "risa"
    assert emojis.trailing_query("jaja :cor") == "cor"
    assert emojis.trailing_query("😂:cor") == "cor"
    for text in ("10:30", "http:", "https://x", ":D", "nota: esto", "::ab", ":risa "):
        assert emojis.trailing_query(text) == "", text


def test_suggest_ordena_exactas_y_recientes():
    assert "❤️" in [e for e, _ in emojis.suggest("corazón")]
    base = [e for e, _ in emojis.suggest("risa")]
    assert base
    assert emojis.suggest("risa", [base[1]])[0][0] == base[1]   # misma coincidencia: gana el usado
    assert emojis.suggest("zzzz") == []


@pytest.fixture
def campo(monkeypatch):
    app = QApplication.instance() or QApplication([])
    usados = []
    monkeypatch.setattr(stickers, "recent_emojis", lambda: list(usados))
    monkeypatch.setattr(stickers, "add_recent_emoji", usados.append)
    host = QWidget()
    edit = MessageInputEdit()
    edit.suggester = EmojiSuggester(edit)
    QVBoxLayout(host).addWidget(edit)
    host.resize(500, 500)
    host.show()
    app.processEvents()
    enviados = []
    edit.send_requested.connect(lambda: enviados.append(edit.toPlainText()))
    yield edit, usados, enviados
    host.close()


def test_enter_pone_el_emoji_y_no_envia(campo):
    edit, usados, enviados = campo
    edit.insertPlainText("hola 😂 ")   # QTest no puede teclear un emoji
    QTest.keyClicks(edit, ":cora")
    assert edit.suggester.is_open()
    elegido = edit.suggester.popup.currentItem().data(Qt.UserRole)
    QTest.keyClick(edit, Qt.Key_Return)
    assert edit.toPlainText() == f"hola 😂 {elegido}"
    assert usados == [elegido] and enviados == [] and not edit.suggester.is_open()
    QTest.keyClick(edit, Qt.Key_Return)
    assert enviados == [f"hola 😂 {elegido}"]


def test_flechas_escape_y_cierre(campo):
    edit, _usados, enviados = campo
    QTest.keyClicks(edit, ":ri")
    popup = edit.suggester.popup
    QTest.keyClick(edit, Qt.Key_Down)
    assert popup.currentRow() == 1
    QTest.keyClick(edit, Qt.Key_Escape)
    assert not edit.suggester.is_open()
    QTest.keyClick(edit, Qt.Key_Return)
    assert enviados == [":ri"]
    edit.clear()
    QTest.keyClicks(edit, ":ri")
    QTest.keyClick(edit, Qt.Key_Space)
    assert not edit.suggester.is_open()


def test_cargar_un_borrador_no_abre_la_lista(campo):
    edit, _usados, _enviados = campo
    edit.setPlainText(":risa")
    assert not edit.suggester.is_open()
