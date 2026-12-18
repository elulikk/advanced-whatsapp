import os, sys, time
from datetime import datetime
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import pytest
import app.db as db

CHAT = "5491111111111@s.whatsapp.net"


@pytest.fixture(autouse=True)
def tmpdb(tmp_path, monkeypatch):
    monkeypatch.setattr(db, "DB_PATH", str(tmp_path / "t.db"))
    db.init_db()


def test_guarda_la_hora_de_entregado_y_leido():
    db.save_message("m1", CHAT, "me", "Yo", True, "hola", int(time.time()))
    assert db.update_message_status("m1", "delivered")
    m = db.get_message("m1")
    assert m["delivered_at"] and not m["read_at"]
    first = m["delivered_at"]
    assert db.update_message_status("m1", "read")
    m = db.get_message("m1")
    assert m["status"] == "read" and m["read_at"] and m["delivered_at"] == first


def test_aviso_antes_que_el_mensaje_tambien_guarda_la_hora():
    assert not db.update_message_status("m2", "read")
    db.save_message("m2", CHAT, "me", "Yo", True, "hola", int(time.time()))
    m = db.get_message("m2")
    assert m["status"] == "read" and m["read_at"] and not m["delivered_at"]


def test_mensajes_ajenos_no_guardan_horas():
    db.save_message("m3", CHAT, CHAT, "Ana", False, "hola", int(time.time()))
    db.update_message_status("m3", "read")
    assert not db.get_message("m3")["read_at"]


def test_filas_de_info():
    from app.ui.extras_dialogs import message_info_rows, info_when
    now = datetime(2026, 12, 18, 12, 0)
    hoy = int(datetime(2026, 12, 18, 9, 5).timestamp())
    ayer = int(datetime(2026, 12, 17, 23, 50).timestamp())
    assert info_when(hoy, now) == "hoy, 09:05"
    assert info_when(ayer, now) == "ayer, 23:50"
    assert info_when(int(datetime(2026, 1, 2, 8, 0).timestamp()), now) == "02/01/2026, 08:00"
    assert info_when(0, now) == ""

    propio = {"from_me": 1, "status": "read", "timestamp": ayer, "delivered_at": ayer, "read_at": None}
    assert message_info_rows(propio, now) == [("Enviado", "ayer, 23:50"), ("Entregado", "ayer, 23:50"),
                                             ("Leído", "Sí (sin hora registrada)")]
    pendiente = {"from_me": 1, "status": "sent", "timestamp": hoy}
    assert ("Leído", "Todavía no") in message_info_rows(pendiente, now)

    ajeno = {"from_me": 0, "chat_jid": "1-2@g.us", "sender_name": "Ana", "timestamp": hoy, "edited": 1,
             "starred_at": hoy * 1000}
    assert message_info_rows(ajeno, now) == [("De", "Ana"), ("Recibido", "hoy, 09:05"), ("Editado", "Sí"),
                                            ("Destacado", "hoy, 09:05")]
