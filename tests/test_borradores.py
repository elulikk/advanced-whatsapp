"""Borradores por chat: se guardan en disco y la lista los muestra salvo el del chat abierto."""

import json

from app.drafts import DraftStore


def test_borrador_sobrevive_y_se_borra_al_vaciar(tmp_path):
    path = str(tmp_path / "borradores.json")
    s = DraftStore(path)
    s["a@s.whatsapp.net"] = "hola,\nquedó a medias"
    s["b@s.whatsapp.net"] = "   "            # vacío: no se guarda
    assert json.load(open(path, encoding="utf-8")) == {"a@s.whatsapp.net": "hola,\nquedó a medias"}

    s2 = DraftStore(path)                     # «reabrir la app»
    assert s2.get("a@s.whatsapp.net") == "hola,\nquedó a medias"
    s2["a@s.whatsapp.net"] = ""
    assert "a@s.whatsapp.net" not in DraftStore(path)


def test_pop_y_vista_previa(tmp_path):
    s = DraftStore(str(tmp_path / "b.json"))
    s["x"] = "uno\n  dos"
    assert s.preview("x") == "uno dos"
    s.active_jid = "x"
    assert s.preview("x") == ""               # el chat abierto no muestra «Borrador:»
    assert s.pop("x") == "uno\n  dos"
    assert DraftStore(s.path) == {}
    assert s.pop("nada", None) is None


def test_archivo_roto_no_rompe(tmp_path):
    p = tmp_path / "b.json"
    p.write_text("{roto", encoding="utf-8")
    assert DraftStore(str(p)) == {}
