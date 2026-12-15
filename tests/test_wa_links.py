"""Enlaces de WhatsApp (whatsapp://, wa.me, api.whatsapp.com) que se abren en la app: app/wa_links.py."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import pytest

from app import wa_links


@pytest.mark.parametrize("uri,phone,text", [
    ("whatsapp://send?phone=5491112345678&text=Hola%20che", "5491112345678", "Hola che"),
    ("https://wa.me/541178179021?text=Quiero%20info", "541178179021", "Quiero info"),
    ("https://api.whatsapp.com/send?phone=+54%209%2011%201234-5678", "5491112345678", ""),
    ("https://web.whatsapp.com/send?phone=123&text=x", "", "x"),   # número demasiado corto: solo abre la ventana
])
def test_parse_link(uri, phone, text):
    assert wa_links.parse_link(uri) == {"phone": phone, "text": text}


@pytest.mark.parametrize("uri", ["advancedwhatsapp://open?chat=1", "https://google.com/wa.me", "", "no es url"])
def test_no_es_enlace(uri):
    assert not wa_links.is_whatsapp_link(uri)
    assert wa_links.parse_link(uri) is None


def test_candidatos_agrega_el_9_de_los_celulares_argentinos():
    assert wa_links.candidates("541178179021") == ["5491178179021", "541178179021"]
    assert wa_links.candidates("5491178179021") == ["5491178179021"]
    assert wa_links.candidates("") == []


class _Gateway:
    def __init__(self, res):
        self.res, self.pedidos = res, []

    def check_number(self, phones):
        self.pedidos.append(phones)
        return self.res


def test_resolve_chat_usa_el_chat_existente(monkeypatch):
    monkeypatch.setattr(wa_links, "existing_chat", lambda nums: {"jid": f"{nums[0]}@s.whatsapp.net"})
    gw = _Gateway({})
    assert wa_links.resolve_chat("541178179021", gw)["jid"] == "5491178179021@s.whatsapp.net"
    assert gw.pedidos == []


def test_resolve_chat_crea_con_el_numero_que_confirma_whatsapp(monkeypatch):
    from app import db
    monkeypatch.setattr(wa_links, "existing_chat", lambda nums: None)
    monkeypatch.setattr(db, "get_or_create_chat", lambda jid, phone=None: {"jid": jid, "phone": phone})
    gw = _Gateway({"success": True, "exists": True, "jid": "541178179021@s.whatsapp.net"})
    chat = wa_links.resolve_chat("541178179021", gw)
    assert chat == {"jid": "541178179021@s.whatsapp.net", "phone": "541178179021"}
    assert gw.pedidos == [["5491178179021", "541178179021"]]


def test_resolve_chat_sin_whatsapp_usa_el_mas_probable(monkeypatch):
    from app import db
    monkeypatch.setattr(wa_links, "existing_chat", lambda nums: None)
    monkeypatch.setattr(db, "get_or_create_chat", lambda jid, phone=None: {"jid": jid})
    chat = wa_links.resolve_chat("541178179021", _Gateway({"success": False, "error": "no conectado"}))
    assert chat["jid"] == "5491178179021@s.whatsapp.net"
