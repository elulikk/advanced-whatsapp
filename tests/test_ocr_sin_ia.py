"""Leer el texto de una foto sin IA (app/ai/ocr_windows.py) y cuándo se usa en lugar de la IA (media_service)."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
import pytest

from app import media_service
from app.ai import image_reader, ocr_windows


def test_order_lines_junta_lo_que_esta_a_la_misma_altura():
    lines = [{"t": "$ 12.500", "x": 600, "y": 60, "b": 95}, {"t": "Total a pagar", "x": 40, "y": 62, "b": 96},
             {"t": "Gracias", "x": 40, "y": 170, "b": 205}]
    assert ocr_windows.order_lines(lines) == "Total a pagar   $ 12.500\nGracias"
    assert ocr_windows.order_lines([]) == ""


@pytest.fixture
def lectores(monkeypatch):
    estado = {"key": True, "ai": ("Un ticket", "Total"), "ocr": "Total   $ 10"}

    def ai(_path):
        if isinstance(estado["ai"], Exception):
            raise estado["ai"]
        return estado["ai"]

    def ocr(_path):
        if isinstance(estado["ocr"], Exception):
            raise estado["ocr"]
        return estado["ocr"]
    monkeypatch.setattr(image_reader, "has_vision_key", lambda *a: estado["key"])
    monkeypatch.setattr(image_reader, "read_image", ai)
    monkeypatch.setattr(ocr_windows, "read_text", ocr)
    return estado


def test_con_clave_usa_la_ia(lectores):
    assert media_service.read_image_any("x.jpg") == ("Un ticket", "Total")


def test_solo_texto_no_usa_la_ia(lectores):
    assert media_service.read_image_any("x.jpg", text_only=True) == (media_service.OCR_ONLY_NOTE, "Total   $ 10")


def test_sin_clave_usa_el_lector_de_windows(lectores):
    lectores["key"] = False
    assert media_service.read_image_any("x.jpg")[1] == "Total   $ 10"


def test_si_la_ia_falla_lee_el_texto_igual(lectores):
    lectores["ai"] = RuntimeError("Cuota excedida")
    assert media_service.read_image_any("x.jpg") == (media_service.OCR_FALLBACK_NOTE, "Total   $ 10")


def test_sin_texto_lo_dice(lectores):
    lectores["ocr"] = ""
    assert media_service.read_image_any("x.jpg", text_only=True) == (media_service.OCR_EMPTY_NOTE, "")


def test_si_fallan_los_dos_se_ve_el_error_de_la_ia(lectores):
    lectores["ai"] = RuntimeError("Cuota excedida")
    lectores["ocr"] = RuntimeError("sin motor")
    with pytest.raises(RuntimeError, match="Cuota"):
        media_service.read_image_any("x.jpg")


@pytest.mark.skipif(os.name != "nt", reason="el lector de texto es de Windows")
def test_lector_de_windows_de_verdad(tmp_path):
    from PySide6.QtGui import QColor, QFont, QImage, QPainter
    from PySide6.QtWidgets import QApplication
    QApplication.instance() or QApplication([])
    img = QImage(700, 160, QImage.Format_RGB32)
    img.fill(QColor("white"))
    p = QPainter(img)
    f = QFont("Arial")
    f.setPixelSize(48)
    p.setFont(f)
    p.setPen(QColor("black"))
    p.drawText(30, 100, "Hola mundo")
    p.end()
    path = str(tmp_path / "texto.png")
    img.save(path)
    try:
        text = ocr_windows.read_text(path)
    except RuntimeError as e:
        pytest.skip(f"esta PC no tiene el lector de Windows: {e}")
    assert "Hola" in text
