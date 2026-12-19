"""«Ir a una fecha»: días con mensajes de un chat y primer mensaje desde una fecha."""
from datetime import datetime

import pytest

import app.db as db

CHAT = "222@s.whatsapp.net"
OTRO = "333@s.whatsapp.net"


@pytest.fixture(autouse=True)
def tmpdb(tmp_path, monkeypatch):
    monkeypatch.setattr(db, "DB_PATH", str(tmp_path / "t.db"))
    db.init_db()


def _ts(y, m, d, h=12):
    return int(datetime(y, m, d, h).timestamp())


def _guardar(mid, ts, chat=CHAT):
    db.save_message(mid, chat, chat, "Ana", False, mid, ts, already_read=True)


def test_dias_con_mensajes_ordenados_y_sin_repetir():
    _guardar("A", _ts(2026, 3, 5, 9))
    _guardar("B", _ts(2026, 3, 5, 22))
    _guardar("C", _ts(2026, 1, 20))
    _guardar("X", _ts(2026, 2, 1), chat=OTRO)
    assert db.get_message_days(CHAT) == ["2026-01-20", "2026-03-05"]
    assert db.get_message_days("nadie@s.whatsapp.net") == []


def test_primer_mensaje_del_dia_o_el_siguiente():
    _guardar("A", _ts(2026, 3, 5, 22))
    _guardar("B", _ts(2026, 3, 5, 9))
    _guardar("C", _ts(2026, 3, 9, 8))
    assert db.first_message_from(CHAT, _ts(2026, 3, 5, 0))["id"] == "B"
    assert db.first_message_from(CHAT, _ts(2026, 3, 6, 0))["id"] == "C"   # día sin mensajes: el siguiente


def test_despues_del_ultimo_devuelve_el_ultimo():
    _guardar("A", _ts(2026, 3, 5))
    assert db.first_message_from(CHAT, _ts(2026, 4, 1, 0))["id"] == "A"
    assert db.first_message_from(OTRO, 0) is None
