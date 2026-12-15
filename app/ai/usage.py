"""
Advanced WhatsApp - Registro del uso de IA (como ERIK)
=====================================================
Cada llamada a la IA (resumir, pulir, sugerir, traducir, buscar, analizar, leer una foto, transcribir…) queda anotada:
función, proveedor, modelo, tokens, costo estimado, demora y si salió bien. Vive en ~/.magsapp/uso_ia.db (SQLite
aparte, así no compite con la base de los chats). Se ve en Ajustes › Inteligencia artificial › «Uso y costo».

- El costo se estima con los precios de [IA_COSTOS] en config.ini (USD por millón de tokens: «modelo = entrada, salida»),
  que se cargan desde la misma ventana. Un modelo sin precio queda con costo desconocido: no se inventa.
- La función se marca con `with function("resumir"):` alrededor de la llamada; lo que no la marca cuenta como «otra».
- Anotar nunca falla ni frena: si no se puede, queda en el log.
"""

import configparser
import contextvars
import os
import sqlite3
import threading
import time
from contextlib import contextmanager
from typing import Dict, List, Optional, Tuple

from app.config import CONFIG_PATH, DATA_DIR
from app.logger import log_warning

DB_FILE = os.path.join(DATA_DIR, "uso_ia.db")
PRICES_SECTION = "IA_COSTOS"

# Nombres que se ven en la ventana de uso
FUNCTIONS = {
    "resumir": "Resumir mensajes", "pulir": "Pulir borrador", "sugerir": "Respuestas rápidas",
    "lo_que_te_perdiste": "Lo que te perdiste", "traducir": "Traducir", "buscar": "Búsqueda por significado",
    "analizar": "Análisis del contacto", "leer_imagen": "Leer fotos", "transcribir": "Transcribir audios",
    "prueba": "Prueba de conexión", "otra": "Otras",
}

_function: contextvars.ContextVar = contextvars.ContextVar("ia_function", default="otra")
_lock = threading.Lock()
_conn: Optional[sqlite3.Connection] = None
_path = DB_FILE
_prices_cache: Tuple[float, Dict[str, Tuple[float, float]]] = (-1.0, {})


@contextmanager
def function(name: str):
    """Marca las llamadas de IA de adentro con esa función (resumir, pulir…)."""
    token = _function.set(name if name in FUNCTIONS else "otra")
    try:
        yield
    finally:
        _function.reset(token)


def use_file(path: str) -> None:
    """Para las pruebas: otro archivo."""
    global _conn, _path
    with _lock:
        if _conn is not None:
            _conn.close()
        _conn, _path = None, path


def _connection() -> sqlite3.Connection:
    global _conn
    if _conn is None:
        _conn = sqlite3.connect(_path, check_same_thread=False, timeout=10)
        _conn.execute("PRAGMA journal_mode=WAL")
        _conn.execute("""
            CREATE TABLE IF NOT EXISTS calls (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                function TEXT NOT NULL,
                provider TEXT NOT NULL,
                model TEXT NOT NULL,
                tokens_in INTEGER NOT NULL DEFAULT 0,
                tokens_out INTEGER NOT NULL DEFAULT 0,
                cost_usd REAL,
                seconds REAL NOT NULL DEFAULT 0,
                ok INTEGER NOT NULL DEFAULT 1
            )""")
        _conn.execute("CREATE INDEX IF NOT EXISTS idx_calls_ts ON calls(ts)")
        _conn.commit()
    return _conn


# ── Precios ──

def prices() -> Dict[str, Tuple[float, float]]:
    """{modelo: (USD por millón de entrada, de salida)} de [IA_COSTOS]. Se relee solo si cambió config.ini."""
    global _prices_cache
    try:
        mtime = os.path.getmtime(CONFIG_PATH)
    except OSError:
        return {}
    if mtime == _prices_cache[0]:
        return _prices_cache[1]
    cfg = configparser.ConfigParser(interpolation=None)
    try:
        cfg.read(CONFIG_PATH, encoding="utf-8")
    except (configparser.Error, UnicodeDecodeError) as e:
        log_warning("[UsoIA] No se pudieron leer los precios de config.ini", e)
        return _prices_cache[1]
    out = {}
    if cfg.has_section(PRICES_SECTION):
        for model, value in cfg.items(PRICES_SECTION):
            try:
                parts = [float(x.strip()) for x in value.split(",")]
            except ValueError:
                continue
            if len(parts) == 2:
                out[model.strip().lower()] = (parts[0], parts[1])
    _prices_cache = (mtime, out)
    return out


def save_prices(table: Dict[str, Tuple[float, float]]) -> bool:
    """Guarda los precios en [IA_COSTOS] y recalcula el costo de las llamadas ya anotadas de esos modelos."""
    from app.config import load_app_config, save_app_config
    cfg = load_app_config()
    if cfg.has_section(PRICES_SECTION):
        cfg.remove_section(PRICES_SECTION)
    cfg.add_section(PRICES_SECTION)
    for model, (p_in, p_out) in sorted(table.items()):
        cfg.set(PRICES_SECTION, model.strip().lower(), f"{p_in:g}, {p_out:g}")
    if not save_app_config(cfg):
        return False
    with _lock:
        try:
            conn = _connection()
            for model, (p_in, p_out) in table.items():
                conn.execute("UPDATE calls SET cost_usd = ROUND((tokens_in * ? + tokens_out * ?) / 1000000.0, 6) "
                             "WHERE LOWER(model) = ?", (p_in, p_out, model.strip().lower()))
            conn.commit()
        except sqlite3.Error as e:
            log_warning("[UsoIA] No se pudo recalcular el costo", e)
    return True


def cost(model: str, tokens_in: int, tokens_out: int, table: Optional[Dict] = None) -> Optional[float]:
    price = (table if table is not None else prices()).get((model or "").strip().lower())
    if price is None:
        return None
    return round((tokens_in * price[0] + tokens_out * price[1]) / 1_000_000, 6)


def tokens_from_response(data) -> Tuple[int, int]:
    """(entrada, salida) de la respuesta JSON de Anthropic, OpenAI/Groq o Gemini REST (0, 0 si no trae)."""
    if not isinstance(data, dict):
        return 0, 0
    use = data.get("usage") or {}
    if "input_tokens" in use or "output_tokens" in use:                    # Anthropic
        tin = (int(use.get("input_tokens") or 0) + int(use.get("cache_read_input_tokens") or 0)
               + int(use.get("cache_creation_input_tokens") or 0))
        return tin, int(use.get("output_tokens") or 0)
    if "prompt_tokens" in use or "completion_tokens" in use:               # OpenAI y Groq
        return int(use.get("prompt_tokens") or 0), int(use.get("completion_tokens") or 0)
    meta = data.get("usageMetadata") or {}                                 # Gemini (REST)
    return (int(meta.get("promptTokenCount") or 0),
            int(meta.get("candidatesTokenCount") or 0) + int(meta.get("thoughtsTokenCount") or 0))


def tokens_from_gemini(response) -> Tuple[int, int]:
    """(entrada, salida) de una respuesta de google.generativeai."""
    meta = getattr(response, "usage_metadata", None)
    if meta is None:
        return 0, 0
    return (int(getattr(meta, "prompt_token_count", 0) or 0),
            int(getattr(meta, "candidates_token_count", 0) or 0) + int(getattr(meta, "thoughts_token_count", 0) or 0))


# ── Anotar ──

def record(provider: str, model: str, tokens_in: int = 0, tokens_out: int = 0, seconds: float = 0.0,
           ok: bool = True, when: Optional[float] = None) -> None:
    """Anota una llamada (nunca falla: si no se puede, queda en el log)."""
    try:
        tin, tout = int(tokens_in or 0), int(tokens_out or 0)
        value = cost(model, tin, tout)
        with _lock:
            conn = _connection()
            conn.execute(
                "INSERT INTO calls (ts, function, provider, model, tokens_in, tokens_out, cost_usd, seconds, ok) "
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (int(when or time.time()), _function.get(), provider or "?", model or "?", tin, tout, value,
                 round(float(seconds or 0), 3), 1 if ok else 0))
            conn.commit()
    except Exception as e:
        log_warning(f"[UsoIA] No se pudo anotar una llamada de {provider}/{model}", e)


# ── Consultas ──

def calls(since: float, until: Optional[float] = None) -> List[Dict]:
    with _lock:
        try:
            cur = _connection().execute(
                "SELECT ts, function, provider, model, tokens_in, tokens_out, cost_usd, seconds, ok FROM calls "
                "WHERE ts >= ? AND ts < ? ORDER BY ts", (int(since), int(until or time.time() + 1)))
            cols = [d[0] for d in cur.description]
            return [dict(zip(cols, row)) for row in cur.fetchall()]
        except sqlite3.Error as e:
            log_warning("[UsoIA] No se pudieron leer las llamadas", e)
            return []


def summarize(rows: List[Dict], key: str) -> List[Dict]:
    """Agrupa por `key` (function, model o provider): llamadas, fallidas, tokens, costo (None si alguna no tiene
    precio y no hay ninguno conocido) y demora promedio. Ordenado por costo y después por llamadas."""
    groups: Dict[str, Dict] = {}
    for r in rows:
        g = groups.setdefault(r[key], {"key": r[key], "calls": 0, "failed": 0, "tokens_in": 0, "tokens_out": 0,
                                       "cost": 0.0, "unpriced": 0, "seconds": 0.0})
        g["calls"] += 1
        g["failed"] += 0 if r["ok"] else 1
        g["tokens_in"] += r["tokens_in"]
        g["tokens_out"] += r["tokens_out"]
        g["seconds"] += r["seconds"]
        if r["cost_usd"] is None:
            g["unpriced"] += 1
        else:
            g["cost"] += r["cost_usd"]
    out = []
    for g in groups.values():
        g["avg_seconds"] = g["seconds"] / g["calls"] if g["calls"] else 0.0
        out.append(g)
    return sorted(out, key=lambda g: (-g["cost"], -g["calls"]))


def models_seen() -> List[str]:
    with _lock:
        try:
            return [r[0] for r in _connection().execute("SELECT DISTINCT model FROM calls ORDER BY model")]
        except sqlite3.Error as e:
            log_warning("[UsoIA] No se pudieron leer los modelos usados", e)
            return []
