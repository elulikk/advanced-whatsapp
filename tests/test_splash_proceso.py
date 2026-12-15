"""La pantalla de carga en su propio proceso: arranca, avisa cuando la llama se llenó y se cierra sola."""
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")

from PySide6.QtWidgets import QApplication

from app.ui import splash_proceso


def _app():
    return QApplication.instance() or QApplication([])


def test_arranca_se_llena_y_se_cierra():
    _app()
    splash = splash_proceso.crear()
    assert splash is not None
    splash.set_status("Iniciando base de datos...", 30)
    splash.set_status("¡Listo!", 100)
    splash.wait_until_full(3.0)
    assert splash._lleno.is_set() and splash._vivo
    splash.close()
    assert splash._proceso.wait(10) == 0


def test_si_la_app_se_va_la_pantalla_tambien():
    _app()
    splash = splash_proceso.crear()
    splash._proceso.stdin.close()   # como si la app se hubiera cerrado de golpe
    assert splash._proceso.wait(15) == 0


def test_sin_proceso_la_app_sigue(monkeypatch):
    def falla(*_, **__):
        raise OSError("sin permiso")
    monkeypatch.setattr(splash_proceso.subprocess, "Popen", falla)
    assert splash_proceso.crear() is None


def test_si_el_proceso_murio_no_traba_el_arranque():
    _app()
    splash = splash_proceso.crear()
    splash._proceso.kill()
    splash._proceso.wait(5)
    time.sleep(0.2)
    t = time.monotonic()
    splash.set_status("Conectando...", 70)
    splash.wait_until_full(1.0)
    splash.close()
    assert time.monotonic() - t < 2.5
