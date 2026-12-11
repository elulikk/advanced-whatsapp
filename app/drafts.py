"""
Advanced WhatsApp - Borradores por chat
=========================================
Lo escrito y sin enviar en cada chat. Vive en memoria y se guarda en ~/.magsapp/borradores.json (escritura atómica:
.tmp + rename), así sobrevive a cerrar la app o a un corte. La lista de chats lo muestra como «Borrador: …».
"""

import json
import os
import threading
from typing import Dict, Optional

from app.config import DATA_DIR

DRAFTS_PATH = os.path.join(DATA_DIR, "borradores.json")
MAX_LEN = 20000          # un borrador gigante (pegado por error) no se guarda entero en disco
_lock = threading.Lock()


def _load(path: str) -> Dict[str, str]:
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
    except (OSError, ValueError):
        return {}
    if not isinstance(data, dict):
        return {}
    return {str(k): v for k, v in data.items() if isinstance(v, str) and v.strip()}


class DraftStore(dict):
    """dict jid -> texto que se guarda solo en disco al cambiar (un texto vacío borra el borrador)."""

    def __init__(self, path: Optional[str] = None):
        self.path = path or DRAFTS_PATH
        super().__init__(_load(self.path))
        self.active_jid: Optional[str] = None   # chat abierto: su borrador no se muestra en la lista mientras se escribe

    def __setitem__(self, jid, text):
        text = (text or "")[:MAX_LEN]
        if not text.strip():
            if jid in self:
                super().__delitem__(jid)
                self._save()
            return
        if self.get(jid) != text:
            super().__setitem__(jid, text)
            self._save()

    def __delitem__(self, jid):
        super().__delitem__(jid)
        self._save()

    def pop(self, jid, *default):
        had = jid in self
        val = super().pop(jid, *default)
        if had:
            self._save()
        return val

    def preview(self, jid: str) -> str:
        """Borrador de un chat para la lista (vacío si no hay o si es el chat que se está escribiendo)."""
        if not jid or jid == self.active_jid:
            return ""
        return " ".join(self.get(jid, "").split())

    def _save(self):
        tmp = self.path + ".tmp"
        with _lock:
            try:
                with open(tmp, "w", encoding="utf-8") as f:
                    json.dump(dict(self), f, ensure_ascii=False)
                os.replace(tmp, self.path)
            except OSError:
                pass     # sin disco el borrador sigue en memoria; no vale la pena cortar la escritura por esto


_store: Optional[DraftStore] = None


def store() -> DraftStore:
    global _store
    if _store is None:
        _store = DraftStore()
    return _store
