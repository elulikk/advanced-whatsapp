"""
Advanced WhatsApp - Lógica del selector de emojis (sin Qt)
==========================================================
La lista vive en `emoji_data.TEXT` y se parsea recién la primera vez que se abre el selector.
Los recientes se guardan en el índice de stickers (`app.stickers`), así hay un solo archivo.
"""

import re
import unicodedata
from typing import Dict, List, Optional, Tuple

MAX_RECENTS = 32
# «:risa» al final de lo escrito. Pegado a una letra o número no cuenta («10:30», «http:»), y hacen falta 2 caracteres
_TRAILING_QUERY = re.compile(r"(?<![\w:/]):(\w{2,20})$")

_cache: Optional[List[Tuple[str, str, List[Tuple[str, str]]]]] = None   # (categoría, ícono, [(emoji, claves)])


def _fold(text: str) -> str:
    """Minúsculas y sin acentos, para que «corazón» encuentre «corazon»."""
    nfd = unicodedata.normalize("NFD", text.lower())
    return "".join(c for c in nfd if unicodedata.category(c) != "Mn")


def parse(text: str) -> List[Tuple[str, str, List[Tuple[str, str]]]]:
    cats: List[Tuple[str, str, List[Tuple[str, str]]]] = []
    for line in text.splitlines():
        line = line.strip()
        if not line:
            continue
        if line.startswith("#"):
            name, _, icon = line[1:].strip().partition("|")
            cats.append((name.strip(), icon.strip(), []))
        elif cats:
            emoji, _, keys = line.partition(" ")
            cats[-1][2].append((emoji, _fold(keys)))
    return cats


def categories() -> List[Tuple[str, str, List[Tuple[str, str]]]]:
    """[(nombre, emoji de la pestaña, [(emoji, palabras clave)])]; se arma una sola vez."""
    global _cache
    if _cache is None:
        from app.emoji_data import TEXT
        _cache = parse(TEXT)
    return _cache


def search(query: str, limit: int = 120) -> List[str]:
    """Emojis cuyas palabras clave (o nombre de categoría) empiezan o contienen cada palabra buscada."""
    words = _fold(query).split()
    if not words:
        return []
    found: List[str] = []
    seen = set()
    for cat, _icon, items in categories():
        cat_fold = _fold(cat)
        for emoji, keys in items:
            if emoji in seen:
                continue
            haystack = f"{keys} {cat_fold}"
            if all(w in haystack for w in words):
                seen.add(emoji)
                found.append(emoji)
                if len(found) >= limit:
                    return found
    return found


def trailing_query(before: str) -> str:
    """Lo que sigue a los dos puntos si lo escrito termina en «:palabra»; si no, ''."""
    m = _TRAILING_QUERY.search(before)
    return m.group(1) if m else ""


def suggest(query: str, recents: List[str] = (), limit: int = 8) -> List[Tuple[str, str]]:
    """[(emoji, palabras clave)] para autocompletar: primero la palabra exacta, después las que empiezan así y
    (desde 3 letras) las que la contienen; a igualdad, primero los usados hace poco. No mira la categoría."""
    q = _fold(query)
    if len(q) < 2:
        return []
    recent_rank = {e: i for i, e in enumerate(recents)}
    ranked = []
    seen = set()
    order = 0
    for _cat, _icon, items in categories():
        for emoji, keys in items:
            order += 1
            if emoji in seen:
                continue
            best = None
            for pos, word in enumerate(keys.split()):
                if word == q:
                    score = 0
                elif word.startswith(q):
                    score = 1
                elif len(q) >= 3 and q in word:
                    score = 2
                else:
                    continue
                if best is None or (score, pos) < best:
                    best = (score, pos)
            if best is not None:
                seen.add(emoji)
                ranked.append((best[0], recent_rank.get(emoji, len(recent_rank)), best[1], order, emoji, keys))
    ranked.sort()
    return [(r[4], r[5]) for r in ranked[:limit]]


def push_recent(recents: List[str], emoji: str, limit: int = MAX_RECENTS) -> List[str]:
    """Devuelve la lista de recientes con `emoji` primero y sin repetidos."""
    out = [emoji] + [e for e in recents if e != emoji]
    return out[:limit]
