"""
Advanced WhatsApp - Formato de texto de WhatsApp
=========================================
*negrita*, _cursiva_, ~tachado~, `código` y ```bloque monoespaciado```, con las reglas de WhatsApp: el símbolo pegado al
texto por dentro y separado de letras y números por fuera (así «snake_case» o «2*3*4» quedan como están). Las direcciones
web se apartan antes de mirar los símbolos, para que sus «_» y «~» no se pierdan.
"""

import html
import re
from typing import List

MAX_LEN = 20000     # un texto más largo (pegado enorme) se muestra tal cual, sin buscarle formato

_URL_RE = re.compile(r"(https?://[^\s<`]+|www\.[^\s<`]+)")
_CODE_RE = re.compile(r"```(.+?)```|`(?=[^\s`])([^`\n]*?[^\s`])`", re.DOTALL)
_MARKS = {"*": "b", "_": "i", "~": "s"}
_MARK_RES = [(tag, re.compile(rf"(?<![^\W_]|{m}){m}(?=[^\s{m}])([^\n]*?[^\s{m}]){m}(?![^\W_]|{m})"))
             for m, tag in ((re.escape(k), v) for k, v in _MARKS.items())]
_SLOT_RE = re.compile("\x00(\\d+)\x00")
_MONO = "font-family: Consolas, 'Courier New', monospace; white-space: pre-wrap;"


def _split_url(match: re.Match) -> tuple:
    """(dirección, resto): deja afuera la puntuación final y el símbolo que cierra un formato abierto antes en la línea."""
    text, start = match.string, match.start()
    before = text[text.rfind("\n", 0, start) + 1:start]
    url = match.group(0)
    while url:
        last = url[-1]
        if last in ".,;:!?)" or (last in _MARKS and before.count(last) % 2 == 1):
            url = url[:-1]
        else:
            break
    return url, match.group(0)[len(url):]


def _format(text: str, as_html: bool) -> str:
    """Envuelve (o solo saca) los símbolos de formato, respetando el anidado."""
    out, pos = [], 0
    while True:
        found = [(m.start(), tag, m) for tag, rx in _MARK_RES for m in [rx.search(text, pos)] if m]
        if not found:
            break
        _, tag, m = min(found, key=lambda f: f[0])
        inner = _format(m.group(1), as_html)
        out.append(text[pos:m.start()])
        out.append(f"<{tag}>{inner}</{tag}>" if as_html else inner)
        pos = m.end()
    out.append(text[pos:])
    return "".join(out)


def _render(text: str, as_html: bool, link_color: str = "") -> str:
    text = (text or "").replace("\x00", "")
    slots: List[str] = []
    escape = html.escape if as_html else (lambda s: s)

    def hold(value: str) -> str:
        slots.append(value)
        return f"\x00{len(slots) - 1}\x00"

    def link(url: str) -> str:
        if not as_html:
            return url
        href = url if url.startswith("http") else "https://" + url
        return f'<a href="{html.escape(href)}" style="color: {link_color};">{html.escape(url)}</a>'

    def hold_url(m: re.Match) -> str:
        url, tail = _split_url(m)
        return hold(link(url)) + tail

    def code(m: re.Match) -> str:
        body = m.group(1).strip("\n") if m.group(1) is not None else m.group(2)
        parts, pos = [], 0
        for u in _URL_RE.finditer(body):
            url, tail = _split_url(u)
            parts.append(escape(body[pos:u.start()]) + link(url) + escape(tail))
            pos = u.end()
        parts.append(escape(body[pos:]))
        inner = "".join(parts)
        return hold(f'<span style="{_MONO}">{inner}</span>' if as_html else inner)

    if len(text) <= MAX_LEN:
        text = _CODE_RE.sub(code, text)
    text = escape(_URL_RE.sub(hold_url, text))
    if len(text) <= MAX_LEN:
        text = _format(text, as_html)
    return _SLOT_RE.sub(lambda m: slots[int(m.group(1))], text)


def to_html(text: str, link_color: str) -> str:
    """Texto del mensaje como HTML para la burbuja: escapado, con formato, enlaces clicables y saltos de línea."""
    return _render(text, True, link_color).replace("\n", "<br/>")


def strip(text: str) -> str:
    """El mismo texto sin los símbolos de formato (vista previa de la lista, citas)."""
    return _render(text, False)
