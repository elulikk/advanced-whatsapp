"""Buscar mensajes en todos los chats desde el buscador de la lista."""
import pytest

from app import chat_lock, db
from app.ui.message_results import make_snippet

ANA = "5491100000001@s.whatsapp.net"
GRUPO = "120363000000000001@g.us"


@pytest.fixture
def base(tmp_path, monkeypatch):
    monkeypatch.setattr(db, "DB_PATH", str(tmp_path / "t.db"))
    db.init_db()
    chat_lock._invalidate()
    db.save_message("A1", ANA, ANA, "Ana", False, "¿Mandás la Canción?", 1000, chat_name="Ana")
    db.save_message("A2", ANA, "me", "Yo", True, "ahí va la cancion", 3000, chat_name="Ana")
    db.save_message("G1", GRUPO, ANA, "Ana", False, "otra canción más", 2000, chat_name="Grupo")
    db.save_message("N1", "status@broadcast", ANA, "Ana", False, "canción en un estado", 4000)
    yield
    chat_lock._invalidate()


def ids(term, **kw):
    return [h["id"] for h in db.search_messages(term, **kw)]


def test_busca_en_chats_y_grupos_sin_acentos_del_mas_nuevo_al_mas_viejo(base):
    assert ids("CANCION") == ["A2", "G1", "A1"]
    assert ids("cancion", limit=2) == ["A2", "G1"]
    assert ids("   ") == [] and ids("inexistente") == []
    hit = db.search_messages("mandás")[0]
    assert hit["chat"]["jid"] == ANA and hit["match_field"] == "text" and not hit["from_me"]


def test_busca_en_transcripciones_y_no_en_eliminados(base):
    with db.db_conn() as conn:
        conn.execute("UPDATE messages SET transcript = 'nos vemos el sábado' WHERE id = 'A1'")
        conn.execute("UPDATE messages SET media_type = 'revoked' WHERE id = 'A2'")
    assert db.search_messages("sabado")[0]["match_field"] == "transcript"
    assert ids("cancion") == ["G1", "A1"]


def test_los_chats_bloqueados_no_se_buscan(base):
    assert chat_lock.set_password("secreta123")
    assert chat_lock.lock_chat(ANA)
    assert ids("cancion") == ["G1"]


def test_el_recorte_deja_la_coincidencia_a_la_vista():
    largo = "una introducción bastante larga antes de llegar a la *palabra* buscada"
    corto = make_snippet(largo, "PALABRA")
    assert corto.startswith("…") and corto.index("palabra") <= 20 and "*" not in corto
    assert make_snippet("hola\nche", "che") == "hola che"
