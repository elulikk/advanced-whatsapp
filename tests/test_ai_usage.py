"""Registro del uso de IA (app/ai/usage.py): tokens de cada proveedor, costo con precios y resúmenes."""
import os
import sys
import time
from types import SimpleNamespace

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import pytest

from app import config
from app.ai import usage


@pytest.fixture(autouse=True)
def sandbox(tmp_path, monkeypatch):
    previous = usage._path
    usage.use_file(str(tmp_path / "uso_ia.db"))
    monkeypatch.setattr(config, "CONFIG_PATH", str(tmp_path / "config.ini"))
    monkeypatch.setattr(usage, "CONFIG_PATH", str(tmp_path / "config.ini"))
    monkeypatch.setattr(usage, "_prices_cache", (-1.0, {}))
    yield
    usage.use_file(previous)


def test_tokens_de_cada_proveedor():
    assert usage.tokens_from_response({"usage": {"input_tokens": 10, "cache_read_input_tokens": 5,
                                                 "output_tokens": 7}}) == (15, 7)
    assert usage.tokens_from_response({"usage": {"prompt_tokens": 3, "completion_tokens": 4}}) == (3, 4)
    assert usage.tokens_from_response({"usageMetadata": {"promptTokenCount": 2, "candidatesTokenCount": 1,
                                                         "thoughtsTokenCount": 5}}) == (2, 6)
    assert usage.tokens_from_response(None) == (0, 0)
    meta = SimpleNamespace(prompt_token_count=8, candidates_token_count=2, thoughts_token_count=None)
    assert usage.tokens_from_gemini(SimpleNamespace(usage_metadata=meta)) == (8, 2)


def test_anota_con_la_funcion_marcada_y_sin_precio_no_inventa_costo():
    with usage.function("resumir"):
        usage.record("anthropic", "claude-haiku-5-5", 1000, 200, 1.5)
    usage.record("groq", "whisper-large-v3-turbo", ok=False)
    rows = usage.calls(0)
    assert [r["function"] for r in rows] == ["resumir", "otra"]
    assert rows[0]["cost_usd"] is None and rows[1]["ok"] == 0


def test_precios_calculan_y_recalculan_el_costo():
    usage.record("openai", "gpt-4o-mini", 2_000_000, 1_000_000)
    assert usage.save_prices({"gpt-4o-mini": (0.15, 0.6)})
    assert usage.prices() == {"gpt-4o-mini": (0.15, 0.6)}
    assert usage.calls(0)[0]["cost_usd"] == pytest.approx(0.9)
    usage.record("openai", "GPT-4o-mini", 1_000_000, 0)
    assert usage.calls(0)[1]["cost_usd"] == pytest.approx(0.15)


def test_resumen_por_funcion():
    with usage.function("pulir"):
        usage.record("gemini", "gemini-2.5-flash", 100, 50, 1.0)
        usage.record("gemini", "gemini-2.5-flash", 100, 50, 3.0, ok=False)
    with usage.function("traducir"):
        usage.record("gemini", "gemini-2.5-flash", 10, 5, 0.5)
    groups = {g["key"]: g for g in usage.summarize(usage.calls(time.time() - 60), "function")}
    assert groups["pulir"]["calls"] == 2 and groups["pulir"]["failed"] == 1
    assert groups["pulir"]["avg_seconds"] == pytest.approx(2.0)
    assert groups["traducir"]["tokens_in"] == 10 and groups["traducir"]["unpriced"] == 1


def test_funcion_desconocida_cuenta_como_otra():
    with usage.function("algo_raro"):
        usage.record("x", "y")
    assert usage.calls(0)[0]["function"] == "otra"


def test_la_ventana_abre(monkeypatch):
    os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
    from PySide6.QtWidgets import QApplication
    QApplication.instance() or QApplication([])
    from app.ui.ai_usage_dialog import AIUsageDialog
    with usage.function("resumir"):
        usage.record("anthropic", "claude-haiku-5-5", 1000, 200, 1.5)
    d = AIUsageDialog()
    assert d.by_function.rowCount() == 1 and d.by_function.item(0, 0).text() == "Resumir mensajes"
    assert d.prices.rowCount() == 1
    d.prices.cellWidget(0, 1).setValue(1.0)
    d._save_prices()
    assert "US$" in d.total.text()
