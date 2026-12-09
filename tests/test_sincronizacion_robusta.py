"""Robustez de la sincronización: nada se pierde ni se duplica cuando un aviso llega repetido, cortado o fuera
de orden, y un envío reintentado no sale dos veces."""
import json
import os
import socket
import sys
import threading

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from unittest.mock import MagicMock

import pytest
import requests

import app.db as db
import app.gateway_manager as gm
from app import webhook_server as ws
from app.config import TOKEN_HEADER

TOKEN = "t" * 40
CHAT = "5491100000000@s.whatsapp.net"


@pytest.fixture()
def fresh_db(tmp_path, monkeypatch):
    monkeypatch.setattr(db, "DB_PATH", str(tmp_path / "t.db"))
    db.init_db()


@pytest.fixture()
def server(fresh_db, monkeypatch):
    monkeypatch.setattr(ws, "_TOKEN", TOKEN)
    srv = ws._Server(("127.0.0.1", 0), ws.WebhookHandler)
    th = threading.Thread(target=srv.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True)
    th.start()
    yield srv.server_address[1]
    srv.shutdown()
    srv.server_close()


def _raw_post(port, path, body: bytes, content_length: int) -> int:
    """POST a mano: permite anunciar un Content-Length mayor que el cuerpo (conexión cortada a la mitad)."""
    with socket.create_connection(("127.0.0.1", port), timeout=5) as s:
        head = (f"POST {path} HTTP/1.1\r\nHost: x\r\n{TOKEN_HEADER}: {TOKEN}\r\n"
                f"Content-Type: application/json\r\nContent-Length: {content_length}\r\n\r\n").encode()
        s.sendall(head + body)
        s.shutdown(socket.SHUT_WR)
        data = b""
        while True:
            chunk = s.recv(4096)
            if not chunk:
                break
            data += chunk
    return int(data.split(b" ", 2)[1])


def _post(port, path, payload):
    body = json.dumps(payload).encode("utf-8")
    return _raw_post(port, path, body, len(body))


def _msg(**kw):
    base = {"msg_id": "A1", "chat_jid": CHAT, "sender_jid": CHAT, "sender_name": "Ana", "from_me": False,
            "text": "original", "timestamp": 1000}
    base.update(kw)
    return base


# ── Base de datos: un reenvío del original no deshace un borrado ni una edición ──

def test_redelivered_original_does_not_undo_revoke(fresh_db):
    db.save_message(**_msg(media_type="image", media_raw='{"k":1}'))
    assert db.revoke_message_local("A1")
    db.save_message(**_msg(media_type="image", media_raw='{"k":1}'))   # la bandeja de salida lo reenvía
    m = db.get_message("A1")
    assert m["media_type"] == "revoked" and m["text"] == "" and m["media_raw"] is None


def test_redelivered_original_does_not_undo_edit(fresh_db):
    db.save_message(**_msg())
    assert db.apply_message_edit("A1", "corregido")
    db.save_message(**_msg())
    m = db.get_message("A1")
    assert m["text"] == "corregido" and m["edited"] == 1


def test_history_batch_does_not_restore_media_of_revoked(fresh_db):
    db.save_message(**_msg(media_type="image", media_raw='{"k":1}'))
    db.revoke_message_local("A1")
    db.save_sync_batch(chats=[], contacts=[], messages=[{
        "message_id": "A1", "chat_jid": CHAT, "text": "original", "media_type": "image",
        "media_raw": '{"k":1}', "timestamp": 1000}])
    m = db.get_message("A1")
    assert m["media_type"] == "revoked" and m["media_raw"] is None


def test_duplicate_incoming_counts_unread_once(fresh_db):
    for _ in range(3):
        db.save_message(**_msg(status="delivered"))
    assert db.get_chat(CHAT)["unread_count"] == 1


# ── Webhook: un cuerpo cortado o un JSON roto no se dan por guardados ──

def test_truncated_body_is_500_so_gateway_retries(server):
    body = json.dumps({"message_id": "T1", "chat_jid": CHAT, "text": "hola", "timestamp": 1000}).encode()
    assert _raw_post(server, "/api/whatsapp/incoming", body[:10], len(body)) == 500
    assert db.get_message("T1") is None
    assert _raw_post(server, "/api/whatsapp/incoming", body, len(body)) == 200
    assert db.get_message("T1")["text"] == "hola"


def test_broken_json_is_400(server):
    assert _raw_post(server, "/api/whatsapp/incoming", b"{roto", 5) == 400


def test_edit_arriving_before_original_is_saved_as_edited(server):
    assert _post(server, "/api/whatsapp/incoming", {
        "message_id": "E1", "chat_jid": CHAT, "push_name": "Ana", "text": "texto nuevo",
        "timestamp": 1000, "edited": True}) == 200
    m = db.get_message("E1")
    assert m["text"] == "texto nuevo" and m["edited"] == 1


def test_redelivered_incoming_after_revoke_keeps_it_revoked(server):
    base = {"message_id": "R1", "chat_jid": CHAT, "push_name": "Ana", "text": "hola", "timestamp": 1000}
    _post(server, "/api/whatsapp/incoming", base)
    _post(server, "/api/whatsapp/incoming", {**base, "revoked": True})
    _post(server, "/api/whatsapp/incoming", base)
    assert db.get_message("R1")["media_type"] == "revoked"


# ── Envío idempotente: un reintento usa el mismo id y no se duplica ──

class _Resp:
    def __init__(self, status=200, data=None):
        self.status_code = status
        self._data = data or {}
        self.text = json.dumps(self._data)

    def json(self):
        return self._data


@pytest.fixture()
def manager(monkeypatch):
    http = MagicMock()
    monkeypatch.setattr(gm, "_http", http)
    monkeypatch.setattr(gm, "_failed_send_ids", {})
    monkeypatch.setattr(gm.time, "sleep", lambda s: None)
    return gm.GatewayManager.__new__(gm.GatewayManager), http


def _sent_ids(http):
    return [c.kwargs["json"]["message_id"] for c in http.post.call_args_list]


def test_send_carries_whatsapp_style_id(manager):
    mgr, http = manager
    http.post.return_value = _Resp(200, {"success": True, "message_id": "X"})
    assert mgr.send_message(to=CHAT, text="hola")["success"]
    mid = _sent_ids(http)[0]
    assert mid.startswith("3EB0") and len(mid) == 22 and mid == mid.upper()


def test_retry_after_timeout_reuses_the_same_id(manager):
    mgr, http = manager
    http.post.side_effect = [requests.ReadTimeout("lento"), _Resp(200, {"success": True})]
    assert not mgr.send_message(to=CHAT, text="hola")["success"]
    assert mgr.send_message(to=CHAT, text="hola")["success"]
    first, second = _sent_ids(http)
    assert first == second


def test_after_success_the_same_text_is_a_new_message(manager):
    mgr, http = manager
    http.post.return_value = _Resp(200, {"success": True})
    mgr.send_message(to=CHAT, text="ok")
    mgr.send_message(to=CHAT, text="ok")
    first, second = _sent_ids(http)
    assert first != second


def test_connection_error_is_retried_once_with_same_id(manager):
    mgr, http = manager
    http.post.side_effect = [requests.ConnectionError("reiniciando"), _Resp(200, {"success": True})]
    assert mgr.send_message(to=CHAT, text="hola")["success"]
    first, second = _sent_ids(http)
    assert first == second


def test_no_connection_503_forgets_the_id(manager):
    mgr, http = manager
    http.post.side_effect = [_Resp(503, {"error": "no conectado"}), _Resp(200, {"success": True})]
    mgr.send_message(to=CHAT, text="hola")
    mgr.send_message(to=CHAT, text="hola")
    first, second = _sent_ids(http)
    assert first != second
