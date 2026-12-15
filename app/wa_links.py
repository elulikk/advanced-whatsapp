"""
Advanced WhatsApp - Enlaces de WhatsApp que se abren en la app (como ERIK)
=========================================================================
Un «Enviar WhatsApp» de una página (una tienda, un mail…) es un enlace wa.me o api.whatsapp.com: el navegador muestra
la página de WhatsApp y al tocar «Abrir» pide whatsapp://send?phone=…&text=…. Advanced WhatsApp queda registrada en
Windows para ese protocolo (windows_integration.register_whatsapp_links), así que el chat se abre acá, con el texto del
enlace como borrador para revisarlo antes de mandarlo.

Formas que se entienden:
  whatsapp://send?phone=5491112345678&text=Hola
  https://wa.me/541112345678?text=Hola
  https://api.whatsapp.com/send?phone=…&text=…   (también web.whatsapp.com/send)
"""

import re
from typing import Any, Dict, List, Optional
from urllib.parse import parse_qs, unquote, urlparse

from app.logger import log_warning

_HOSTS_WEB = {"wa.me", "www.wa.me", "api.whatsapp.com", "web.whatsapp.com", "whatsapp.com", "www.whatsapp.com"}


def is_whatsapp_link(text: str) -> bool:
    try:
        u = urlparse((text or "").strip())
    except ValueError:
        return False
    scheme = u.scheme.lower()
    return scheme == "whatsapp" or (scheme in ("http", "https") and u.netloc.lower() in _HOSTS_WEB)


def parse_link(uri: str) -> Optional[Dict[str, str]]:
    """{'phone': solo dígitos (puede venir vacío), 'text': lo que trae para escribir}, o None si no es un enlace."""
    if not is_whatsapp_link(uri):
        return None
    u = urlparse(uri.strip())
    query = parse_qs(u.query, keep_blank_values=True)
    phone = (query.get("phone") or [""])[0]
    if not phone and u.netloc.lower() in ("wa.me", "www.wa.me"):
        phone = unquote(u.path.strip("/").split("/")[0])
    phone = re.sub(r"\D", "", phone)
    if not 7 <= len(phone) <= 15:
        phone = ""
    return {"phone": phone, "text": (query.get("text") or [""])[0].strip()}


def candidates(phone: str) -> List[str]:
    """Los números que vale la pena buscar, el más probable primero. Un celular argentino escrito sin el 9
    (54 11 7817-9021, como lo arman muchas tiendas) en WhatsApp es 549 11 7817-9021."""
    digits = re.sub(r"\D", "", phone or "")
    if not digits:
        return []
    out = []
    if digits.startswith("54") and not digits.startswith("549") and len(digits) == 12:
        out.append("549" + digits[2:])
    out.append(digits)
    return out


def existing_chat(numbers: List[str]) -> Optional[Dict[str, Any]]:
    """El chat que ya existe con alguno de esos números (por su JID de teléfono o por su LID)."""
    from app.db import _load_lid_phone_map, get_chat
    for number in numbers:
        chat = get_chat(f"{number}@s.whatsapp.net")
        if chat:
            return chat
    wanted = set(numbers)
    for lid, phone in _load_lid_phone_map().items():
        if re.sub(r"\D", "", phone.split("@")[0].split(":")[0]) in wanted:
            chat = get_chat(lid if "@" in lid else f"{lid}@lid")
            if chat:
                return chat
    return None


def resolve_chat(phone: str, gateway) -> Optional[Dict[str, Any]]:
    """El chat donde abrir el enlace: el que ya existe o uno nuevo con el número que WhatsApp confirma (si WhatsApp no
    responde, con el más probable). Consulta la red: llamar desde un hilo, nunca desde la interfaz."""
    from app.db import get_or_create_chat
    numbers = candidates(phone)
    if not numbers:
        return None
    chat = existing_chat(numbers)
    if chat:
        return chat
    jid = ""
    res = gateway.check_number(numbers)
    if res.get("exists") and res.get("jid"):
        jid = res["jid"]
    elif not res.get("success", True) or res.get("error"):
        log_warning(f"[Enlaces] WhatsApp no confirmó el número {numbers[0]}: {res.get('error')}")
    jid = jid or f"{numbers[0]}@s.whatsapp.net"
    return get_or_create_chat(jid, phone=jid.split("@")[0])
