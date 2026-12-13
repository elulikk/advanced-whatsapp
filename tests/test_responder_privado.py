"""«Responder en privado»: a quién se responde y cómo viaja la cita del grupo al gateway."""
from types import SimpleNamespace

from app.ui import chat_view
from app.ui.chat_view import ChatViewPanel

GRUPO = {"jid": "123-456@g.us", "name": "Familia", "is_group": 1}


def _vista(chat=GRUPO, reply_to=None):
    v = SimpleNamespace(current_chat=chat, _reply_to=reply_to)
    v._quote_snippet = lambda m: m.get("text") or ""
    return v


def _target(msg, chat=GRUPO):
    return ChatViewPanel._private_reply_target(_vista(chat), msg)


def test_solo_mensajes_ajenos_de_grupos(monkeypatch):
    monkeypatch.setattr(chat_view, "get_chat", lambda jid: None)
    monkeypatch.setattr(chat_view, "resolve_phone", lambda chat: "")
    ajeno = {"id": "M1", "from_me": 0, "sender_jid": "5491100000000:3@s.whatsapp.net"}
    assert _target(ajeno) == "5491100000000@s.whatsapp.net"
    assert _target(dict(ajeno, from_me=1)) == ""
    assert _target(dict(ajeno, sender_jid="me")) == ""
    assert _target(dict(ajeno, sender_jid="")) == ""
    assert _target(ajeno, chat={"jid": "5491100000000@s.whatsapp.net", "is_group": 0}) == ""


def test_autor_lid_usa_el_chat_del_telefono_si_se_conoce(monkeypatch):
    monkeypatch.setattr(chat_view, "get_chat", lambda jid: None)
    monkeypatch.setattr(chat_view, "resolve_phone", lambda chat: "5491122223333")
    assert _target({"id": "M2", "sender_jid": "99887766@lid"}) == "5491122223333@s.whatsapp.net"
    monkeypatch.setattr(chat_view, "resolve_phone", lambda chat: "")
    assert _target({"id": "M2", "sender_jid": "99887766@lid"}) == "99887766@lid"


def test_la_cita_apunta_al_mensaje_del_grupo():
    msg = {"id": "M3", "from_me": 0, "sender_jid": "5491100000000@s.whatsapp.net", "text": "¿vienen el sábado?",
           "_quote_group": GRUPO["jid"]}
    chat = {"jid": "5491100000000@s.whatsapp.net", "is_group": 0}
    payload = ChatViewPanel._quoted_payload(_vista(chat, reply_to=msg))
    assert payload == {"message_id": "M3", "from_me": False, "participant": "5491100000000@s.whatsapp.net",
                       "remote_jid": GRUPO["jid"], "text": "¿vienen el sábado?"}
    # Una respuesta común no lleva remote_jid
    normal = ChatViewPanel._quoted_payload(_vista(chat, reply_to=dict(msg, _quote_group=None)))
    assert "remote_jid" not in normal and normal["participant"] is None
