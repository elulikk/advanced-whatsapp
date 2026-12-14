"""Editar mensajes propios: qué mensajes se pueden editar (texto propio, sin eliminar, hasta 15 minutos)."""
import time

from app.ui.message_menu import EDIT_WINDOW_SECONDS, can_edit


def _msg(**kw):
    base = {"id": "A1", "from_me": 1, "media_type": "text", "text": "hola", "timestamp": int(time.time())}
    base.update(kw)
    return base


def test_mensaje_propio_reciente_se_puede_editar():
    assert can_edit(_msg())


def test_no_se_editan_ajenos_viejos_eliminados_ni_multimedia():
    now = time.time()
    assert not can_edit(_msg(from_me=0))
    assert not can_edit(_msg(timestamp=int(now - EDIT_WINDOW_SECONDS - 1)), now=now)
    assert not can_edit(_msg(media_type="revoked", text=""))
    assert not can_edit(_msg(media_type="image"))
    assert not can_edit(_msg(text="   "))
    assert not can_edit({})

