import os, sys, json, time
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import pytest
import app.db as db

GRUPO = "123-456@g.us"


@pytest.fixture(autouse=True)
def tmpdb(tmp_path, monkeypatch):
    monkeypatch.setattr(db, "DB_PATH", str(tmp_path / "t.db"))
    db.init_db()


def test_nombre_del_autor_en_el_grupo():
    db.save_message("g1", GRUPO, "5491111111111@s.whatsapp.net", "Ana", False, "hola", int(time.time()))
    names = db.get_reactor_names(GRUPO, ["5491111111111@s.whatsapp.net", "me"])
    assert names == {"5491111111111@s.whatsapp.net": "Ana"}


def test_sin_datos_cae_al_numero_o_a_los_ultimos_digitos():
    names = db.get_reactor_names(GRUPO, ["5492222222222@s.whatsapp.net", "99887766@lid"])
    assert names["5492222222222@s.whatsapp.net"] == "+5492222222222"
    assert names["99887766@lid"] == "Contacto (7766)"


def test_lid_usa_el_telefono_asociado_y_la_agenda(tmp_path):
    with open(tmp_path / "lid_phone_map.json", "w", encoding="utf-8") as f:
        json.dump({"99887766": "5493333333333"}, f)
    db.save_or_update_contact("5493333333333@s.whatsapp.net", "Beto", "5493333333333")
    assert db.get_reactor_names(GRUPO, ["99887766@lid"]) == {"99887766@lid": "Beto"}
