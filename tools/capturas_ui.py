"""
Advanced WhatsApp - Capturas de la interfaz sin mostrar ventanas (para revisar el diseño), como en ERIK.

    python tools/capturas_ui.py [carpeta_destino]      (por defecto: capturas/, que no se versiona)

Corre con Qt "offscreen" y con los datos en una carpeta temporal (otro USERPROFILE y otros puertos): nunca toca
~/.magsapp, no arranca el gateway (la sesión de WhatsApp real) ni el webhook. Carga unos chats de ejemplo para que
la lista y el chat no queden vacíos, y guarda: la pantalla de carga, cada sección (Chats, Estados) y cada pestaña de
Configuración.
"""

import atexit
import os
import shutil
import sys
import tempfile
import time

RAIZ = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

# Todo esto antes de importar la app: config.py arma las rutas y los puertos al importarse
_TEMP = tempfile.mkdtemp(prefix="aw_capturas_")
atexit.register(shutil.rmtree, _TEMP, True)   # la carpeta de datos de prueba no queda tirada
os.environ["USERPROFILE"] = os.environ["HOME"] = _TEMP
os.environ["ADVANCEDWHATSAPP_WEBHOOK_PORT"] = "5915"
os.environ["ADVANCEDWHATSAPP_GATEWAY_PORT"] = "5916"
os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
if os.name == "nt":   # en "offscreen" Qt no encuentra las fuentes del sistema: se le indica la carpeta de Windows
    os.environ.setdefault("QT_QPA_FONTDIR", os.path.join(os.environ.get("WINDIR", r"C:\Windows"), "Fonts"))
sys.path.insert(0, RAIZ)

DEMO_CHATS = [
    ("5491100000001@s.whatsapp.net", "Ana (ejemplo)", [
        (False, "¡Hola! ¿Mañana a las 10 sigue en pie?"), (True, "Sí, ahí estoy 👍"), (False, "Genial, nos vemos")]),
    ("5491100000002@s.whatsapp.net", "Taller (ejemplo)", [
        (False, "Ya está listo el presupuesto, te lo paso"), (True, "Dale, gracias")]),
    ("120363000000000001@g.us", "Grupo de ejemplo", [(False, "Recuerden traer las fotos del viaje")]),
]


def _seed():
    from app import db
    db.init_db()
    now = int(time.time())
    n = 0
    for jid, name, msgs in DEMO_CHATS:
        for from_me, text in msgs:
            n += 1
            db.save_message(f"DEMO{n:04d}", jid, "me" if from_me else jid, "Yo" if from_me else name, from_me, text,
                            now - (len(DEMO_CHATS) * 10 - n) * 60, chat_name=name, already_read=from_me)


def _settle(app, seconds: float = 0.3):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        app.processEvents()
        time.sleep(0.02)


def _name(text: str) -> str:
    return "".join(ch if ch.isalnum() else "_" for ch in text.lower()).strip("_")


def main() -> int:
    dest = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else os.path.join(RAIZ, "capturas"))
    os.makedirs(dest, exist_ok=True)
    from PySide6.QtWidgets import QApplication
    app = QApplication(sys.argv[:1])
    app.setQuitOnLastWindowClosed(False)
    _seed()

    from app.ui.splash_screen import SplashScreen
    splash = SplashScreen()
    splash.set_status("Conectando con WhatsApp...", 70)
    splash.show()
    _settle(app, 1.2)
    splash.grab().save(os.path.join(dest, "00_pantalla_de_carga.png"))
    splash.close()

    # Ni gateway ni webhook: la sesión de WhatsApp real nunca se toca desde acá
    from app.webhook_server import WebhookServer
    from app.ui.main_window import MainWindow
    WebhookServer.start = lambda self: None
    MainWindow._start_gateway = lambda self: None
    window = MainWindow()
    window.resize(1280, 820)
    window.show()
    _settle(app, 1.0)

    shots = 0
    window.nav_rail.set_tab("chats")
    _settle(app)
    window.grab().save(os.path.join(dest, "01_chats.png"))
    from app.db import get_chat
    first = get_chat(DEMO_CHATS[0][0])
    if first:
        window._on_chat_selected(first)
        _settle(app, 0.6)
        window.grab().save(os.path.join(dest, "02_chat_abierto.png"))
        shots += 1
    window.nav_rail.set_tab("status")
    _settle(app)
    window.grab().save(os.path.join(dest, "03_estados.png"))
    window.nav_rail.set_tab("settings")
    tabs = window.settings_panel.tabs
    for i in range(tabs.count()):
        tabs.setCurrentIndex(i)
        _settle(app, 0.2)
        window.grab().save(os.path.join(dest, f"{10 + i:02d}_ajustes_{_name(tabs.tabText(i))}.png"))
    shots += 3 + tabs.count()
    print(f"{shots} capturas en {dest}")
    window._quitting = True
    window.shutdown = lambda: None
    return 0


if __name__ == "__main__":
    sys.exit(main())
