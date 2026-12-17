"""Tocar la cita de una respuesta lleva al mensaje original (se busca por texto y autor: la cita no guarda el id)."""
import pytest

import app.db as db

CHAT = "111@s.whatsapp.net"


@pytest.fixture(autouse=True)
def tmpdb(tmp_path, monkeypatch):
    monkeypatch.setattr(db, "DB_PATH", str(tmp_path / "t.db"))
    db.init_db()


def _guardar(mid, ts, text="", from_me=False, **kw):
    db.save_message(mid, CHAT, "me" if from_me else CHAT, "Ana", from_me, text, ts, already_read=True, **kw)
    return db.get_message(mid)


def test_encuentra_el_original_mas_reciente_del_autor_correcto():
    _guardar("A1", 100, "¿vamos mañana?")
    _guardar("A2", 200, "¿vamos mañana?", from_me=True)
    _guardar("A3", 300, "¿vamos  mañana?")   # mismo texto, el más reciente antes de la respuesta
    resp = _guardar("R1", 400, "dale", from_me=True, quoted_text="¿vamos mañana?", quoted_sender="Ana")
    assert db.find_quoted_message(resp)["id"] == "A3"
    resp2 = _guardar("R2", 500, "sí", quoted_text="¿vamos mañana?", quoted_sender="Tú")
    assert db.find_quoted_message(resp2)["id"] == "A2"


def test_no_mira_mensajes_posteriores_ni_borrados():
    _guardar("B1", 100, "hola")
    resp = _guardar("R1", 200, "¿qué tal?", from_me=True, quoted_text="hola", quoted_sender="Ana")
    _guardar("B2", 300, "hola")
    assert db.find_quoted_message(resp)["id"] == "B1"
    db.revoke_message_local("B1")
    assert db.find_quoted_message(resp) is None
    sin_cita = _guardar("R2", 400, "nada", from_me=True)
    assert db.find_quoted_message(sin_cita) is None


def test_cita_recortada_y_foto_sin_texto():
    largo = "texto bastante largo que se recorta en la cita " * 10
    _guardar("C1", 100, largo, from_me=True)
    resp = _guardar("R1", 200, "ok", quoted_text=largo[:300], quoted_sender="Tú")
    assert db.find_quoted_message(resp)["id"] == "C1"
    _guardar("F1", 300, "", media_type="image", media_raw="{}")
    resp2 = _guardar("R2", 400, "linda", from_me=True, quoted_text="📷 Foto", quoted_sender="Ana")
    assert db.find_quoted_message(resp2)["id"] == "F1"


def test_sin_coincidencia_devuelve_none():
    _guardar("D1", 100, "otra cosa")
    resp = _guardar("R1", 200, "ok", from_me=True, quoted_text="algo que no está", quoted_sender="Ana")
    assert db.find_quoted_message(resp) is None
