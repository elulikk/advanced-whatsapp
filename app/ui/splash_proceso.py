"""
Advanced WhatsApp - Pantalla de carga en un proceso aparte (como ERIK)
=====================================================================
Mientras la app arranca, el hilo principal queda ocupado importando módulos, abriendo la base, armando la ventana y
esperando a WhatsApp, y la llama dibujada en ese mismo hilo se trababa. Acá la pantalla de carga corre en su propio
proceso, con su propio bucle de Qt, y se muestra antes de que se carguen los módulos pesados: aparece enseguida y la
animación sigue fluida pase lo que pase.

Protocolo (una línea JSON por mensaje):
- app → pantalla (stdin): {"paso": "texto", "avance": 70} · {"esperar_lleno": true} · {"cerrar": true}.
  Si stdin se corta (la app se cerró o se colgó), la pantalla se va sola.
- pantalla → app (stdout): "lleno" cuando la llama terminó de llenarse.

`SplashEnProceso` tiene la misma interfaz que `SplashScreen` (show, set_status, wait_until_full, close), así main.py
usa una u otra igual. Si el proceso no arranca, `crear()` devuelve None y se usa la de siempre, en el mismo proceso.
"""

import json
import os
import subprocess
import sys
import threading
import time
from typing import Optional

ARGUMENTO_HIJO = "--splash-hijo"
RAIZ = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
VIDA_MAXIMA_S = 180.0      # red de seguridad: la pantalla de carga nunca queda más que esto
ESPERA_EXTRA_LLENO_S = 0.6  # además del timeout de wait_until_full, por si el proceso tarda en contestar


def _comando_hijo() -> list:
    if getattr(sys, "frozen", False):
        return [sys.executable, ARGUMENTO_HIJO]
    return [sys.executable, os.path.join(RAIZ, "main.py"), ARGUMENTO_HIJO]


class SplashEnProceso:
    """Lado de la app: lanza el proceso de la pantalla de carga y le manda los pasos del arranque."""

    def __init__(self):
        flags = subprocess.CREATE_NO_WINDOW if sys.platform == "win32" else 0
        self._proceso = subprocess.Popen(
            _comando_hijo(), cwd=RAIZ, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
            creationflags=flags, bufsize=0)
        self._lleno = threading.Event()
        self._vivo = True
        threading.Thread(target=self._leer_respuestas, name="splash-lector", daemon=True).start()

    def _leer_respuestas(self):
        try:
            for linea in self._proceso.stdout:
                if linea.strip() == b"lleno":
                    self._lleno.set()
        except (OSError, ValueError) as e:
            _avisar("[Splash] No se pudo leer la pantalla de carga", e)
        self._vivo = False
        self._lleno.set()   # murió o se cerró: nadie tiene que seguir esperándola

    def _enviar(self, mensaje: dict) -> None:
        if not self._vivo:
            return
        try:
            self._proceso.stdin.write((json.dumps(mensaje, ensure_ascii=False) + "\n").encode("utf-8"))
            self._proceso.stdin.flush()
        except (OSError, ValueError) as e:
            # La pantalla ya no está (se cerró o falló): la app sigue arrancando sin ella
            self._vivo = False
            self._lleno.set()
            _avisar("[Splash] La pantalla de carga no recibió el mensaje", e)

    # ── Misma interfaz que SplashScreen ──
    def show(self):
        """El proceso se muestra solo apenas arranca."""

    def set_status(self, text: str, progress: Optional[int] = None):
        self._enviar({"paso": text, "avance": progress})

    def wait_until_full(self, timeout: float = 1.5):
        """Espera (sin congelar la ventana de la app) a que la llama termine de llenarse."""
        from PySide6.QtWidgets import QApplication
        self._lleno.clear()
        self._enviar({"esperar_lleno": True, "timeout": timeout})
        limite = time.monotonic() + timeout + ESPERA_EXTRA_LLENO_S
        while not self._lleno.is_set() and time.monotonic() < limite:
            QApplication.processEvents()
            self._lleno.wait(0.01)

    def close(self):
        self._enviar({"cerrar": True})
        try:
            self._proceso.stdin.close()
        except OSError as e:
            _avisar("[Splash] No se pudo cerrar la conexión con la pantalla de carga", e)
        self._vivo = False


def crear() -> Optional[SplashEnProceso]:
    """Lanza la pantalla de carga en su proceso. Si no se puede, None (main.py usa la del mismo proceso)."""
    try:
        return SplashEnProceso()
    except OSError as e:
        _avisar("[Splash] No pudo correr aparte, va en el mismo proceso", e)
        return None


def _avisar(mensaje: str, error: Exception) -> None:
    try:
        from app.logger import log_warning
        log_warning(mensaje, error)
    except ImportError:
        pass   # en el proceso hijo, sin log: el error no puede tumbar la pantalla


# ─── Lado de la pantalla de carga (proceso hijo) ─────────────────────────────

def _leer_ordenes(cola: list, candado: threading.Lock) -> None:
    entrada = sys.stdin.buffer if sys.stdin is not None else os.fdopen(0, "rb")
    try:
        for linea in entrada:
            try:
                orden = json.loads(linea.decode("utf-8"))
            except ValueError:
                continue
            with candado:
                cola.append(orden)
    except OSError:
        pass   # la app se fue: se trata como fin de la entrada
    with candado:
        cola.append({"cerrar": True})


def _responder(texto: str) -> None:
    salida = sys.stdout.buffer if sys.stdout is not None else os.fdopen(1, "wb")
    try:
        salida.write(texto.encode("utf-8") + b"\n")
        salida.flush()
    except OSError:
        pass   # la app ya no escucha: igual sigue a los pocos segundos por su propio timeout


def correr_hijo() -> int:
    if RAIZ not in sys.path:
        sys.path.insert(0, RAIZ)
    from PySide6.QtCore import Qt, QTimer
    from PySide6.QtWidgets import QApplication

    QApplication.setHighDpiScaleFactorRoundingPolicy(Qt.HighDpiScaleFactorRoundingPolicy.PassThrough)
    app = QApplication(sys.argv[:1])
    app.setQuitOnLastWindowClosed(False)
    from app.ui.splash_screen import SplashScreen

    splash = SplashScreen()
    # No le saca el foco a la app: la ventana que se abre después tiene que quedar adelante
    splash.setAttribute(Qt.WA_ShowWithoutActivating)
    splash.show()

    cola: list = []
    candado = threading.Lock()
    threading.Thread(target=_leer_ordenes, args=(cola, candado), daemon=True).start()
    espera = {"hasta": 0.0}

    def _irse():
        splash.close()
        QTimer.singleShot(0, app.quit)

    def _atender():
        with candado:
            ordenes, cola[:] = list(cola), []
        for orden in ordenes:
            if "paso" in orden:
                avance = orden.get("avance")
                splash.set_status(str(orden["paso"]), None if avance is None else int(avance))
            elif orden.get("esperar_lleno"):
                espera["hasta"] = time.monotonic() + float(orden.get("timeout", 1.5))
                espera["lleno_desde"] = 0.0
            elif orden.get("cerrar"):
                _irse()
                return
        if espera["hasta"]:
            ahora = time.monotonic()
            if splash.porcentaje_mostrado() >= 99.5 or ahora >= espera["hasta"]:
                # Como SplashScreen.wait_until_full: un cuarto de segundo con la llama llena antes de avisar
                if not espera.get("lleno_desde"):
                    espera["lleno_desde"] = ahora
                elif ahora - espera["lleno_desde"] >= 0.25:
                    espera["hasta"] = 0.0
                    _responder("lleno")

    revisor = QTimer()
    revisor.timeout.connect(_atender)
    revisor.start(15)
    QTimer.singleShot(int(VIDA_MAXIMA_S * 1000), _irse)
    return app.exec()
