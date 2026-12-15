import sys
import os
import time

# Asegurar codificación UTF-8 en Windows
if sys.stdout is not None and hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

# Agregar ruta base al sys.path
BASE_DIR = os.path.dirname(os.path.abspath(__file__))
if BASE_DIR not in sys.path:
    sys.path.insert(0, BASE_DIR)

# Proceso de la pantalla de carga (app/ui/splash_proceso.py): no pasa por la instancia única ni por el resto
if "--splash-hijo" in sys.argv[1:]:
    from app.ui.splash_proceso import correr_hijo
    sys.exit(correr_hijo())

from app.logger import log_warning

ARGS = sys.argv[1:]
# advancedwhatsapp://… (notificaciones) o un enlace de WhatsApp de una página (whatsapp://send?phone=…, wa.me/…)
LAUNCH_URI = next((a for a in ARGS if a.lower().startswith(
    ("advancedwhatsapp:", "whatsapp:", "https://wa.me/", "https://api.whatsapp.com/"))), None)
BACKGROUND = "--background" in ARGS


def _setup_logging():
    """Con pythonw no hay consola: los print() y los errores no capturados van al log del día (app/logger.py)."""
    from app import logger
    logger.instalar("Advanced WhatsApp")


def _wait_for_previous():
    """Al reiniciar tras actualizar (--esperar-pid=N) se espera a que la instancia vieja termine de cerrarse."""
    arg = next((a for a in ARGS if a.startswith("--esperar-pid=")), "")
    try:
        pid = int(arg.split("=", 1)[1]) if arg else 0
    except ValueError:
        pid = 0
    if not pid or sys.platform != "win32":
        return
    try:
        import ctypes
        k32 = ctypes.windll.kernel32
        h = k32.OpenProcess(0x00100000, False, pid)   # SYNCHRONIZE
        if h:
            k32.WaitForSingleObject(h, 45000)
            k32.CloseHandle(h)
    except Exception as e:
        log_warning("[Inicio] No se pudo esperar a la instancia anterior", e)


_wait_for_previous()

# Una sola Advanced WhatsApp: si ya hay una abierta, se le pasa el pedido (mostrar / abrir un chat) y esta se cierra.
# Se hace antes de cargar Qt para que el clic en una notificación responda rápido.
from app.windows_integration import acquire_single_instance, forward_to_running_instance, APP_ID
from app.config import DATA_DIR

PID_FILE = os.path.join(DATA_DIR, "app.pid")


def _log_relaunch(text: str):
    """La segunda instancia no abre el log completo: deja una línea para saber qué pasó al reabrir."""
    try:
        from app.logger import ruta_del_dia
        ruta = ruta_del_dia()
        os.makedirs(os.path.dirname(ruta), exist_ok=True)
        with open(ruta, "a", encoding="utf-8", errors="replace") as f:
            f.write(f"{time.strftime('%H:%M:%S')} [reabrir pid {os.getpid()}] {text}\n")
    except OSError:
        pass   # la segunda instancia se cierra igual; solo se pierde esta línea


if not acquire_single_instance():
    if not (BACKGROUND and not LAUNCH_URI):   # el inicio automático no debe traer al frente la ventana
        t0 = time.monotonic()
        ok = forward_to_running_instance(LAUNCH_URI or "advancedwhatsapp://show")
        _log_relaunch(f"{'ok' if ok else 'SIN RESPUESTA'} en {time.monotonic() - t0:.1f}s ({LAUNCH_URI or 'show'})")
        if not ok and not LAUNCH_URI:
            try:
                with open(PID_FILE, encoding="utf-8") as f:
                    running = f.read().strip()
            except OSError:
                running = "?"
            try:
                import ctypes
                # MB_ICONWARNING | MB_SETFOREGROUND | MB_TOPMOST: con pythonw el aviso quedaba escondido detrás
                ctypes.windll.user32.MessageBoxW(
                    None, "Advanced WhatsApp ya está abierto pero no responde.\n\nCerralo desde el Administrador de tareas "
                    f"(pestaña Detalles, proceso pythonw.exe con PID {running}; ojo que otras apps de Python "
                    "también se llaman pythonw.exe) y volvé a abrirlo.", "Advanced WhatsApp", 0x30 | 0x10000 | 0x40000)
            except Exception as e:
                log_warning("[Inicio] No se pudo mostrar el aviso de app colgada", e)
    sys.exit(0)

try:
    with open(PID_FILE, "w", encoding="utf-8") as f:
        f.write(str(os.getpid()))
except OSError:
    pass

_setup_logging()

# La pantalla de carga arranca en su propio proceso antes de cargar Qt y los módulos pesados: aparece enseguida y
# la llama no se traba mientras esta app importa, abre la base y espera a WhatsApp
_SPLASH_APARTE = None
if not BACKGROUND:
    from app.ui.splash_proceso import crear as _crear_splash
    _SPLASH_APARTE = _crear_splash()

from PySide6.QtWidgets import QApplication
from PySide6.QtCore import Qt, QTimer
from PySide6.QtGui import QIcon

from app.windows_integration import ICON_ICO as ICON_PATH


def _set_windows_app_id():
    """Identidad propia en Windows: icono propio en barra de tareas y administrador de tareas."""
    if sys.platform != "win32":
        return
    try:
        import ctypes
        ctypes.windll.shell32.SetCurrentProcessExplicitAppUserModelID(APP_ID)
    except Exception as e:
        log_warning("[Inicio] No se pudo fijar la identidad de la app en Windows", e)


from app.db import init_db
from app.ui.splash_screen import SplashScreen
from app.ui.main_window import MainWindow


class _NoSplash:
    """En el inicio con Windows no se muestra la pantalla de carga."""
    def set_status(self, *_):
        pass

    def show(self):
        pass

    def wait_until_full(self, *_):
        pass

    def close(self):
        pass


def _wait_for_whatsapp(app, splash, window, timeout: float = 60.0, quiet: float = 3.0, max_sync: float = 20.0) -> bool:
    """
    Espera en el splash a que el gateway conecte y a que lleguen los mensajes pendientes.
    Devuelve True solo si hace falta escanear un QR.
    """
    from app.webhook_server import signals

    last_activity = [time.monotonic()]

    def _touch(*_):
        last_activity[0] = time.monotonic()

    signals.message_received.connect(_touch)
    signals.history_synced.connect(_touch)

    start = time.monotonic()
    connected_at = None
    needs_link = False
    try:
        while True:
            app.processEvents()
            now = time.monotonic()
            st = window.gateway.get_status()
            status = st.get("status")

            if status == "connected":
                if connected_at is None:
                    connected_at = now
                    _touch()
                # Esperar a que se calme la llegada de mensajes pendientes
                if now - last_activity[0] >= quiet and now - connected_at >= quiet:
                    break
                if now - connected_at >= max_sync:
                    break
                splash.set_status("Sincronizando mensajes nuevos...", 90)
            elif status == "qr_ready" or st.get("has_qr"):
                needs_link = True
                break
            elif now - start >= timeout:
                break
            elif window.gateway.last_error and now - start > 3:
                splash.set_status(f"Problema con el servicio de WhatsApp: {window.gateway.last_error[:60]}", 70)
            else:
                splash.set_status("Conectando con WhatsApp...", 70)

            time.sleep(0.25)
    finally:
        signals.message_received.disconnect(_touch)
        signals.history_synced.disconnect(_touch)

    # Refrescar la lista con lo que llegó durante la espera
    window.chat_list_panel.reload_chats()
    return needs_link


def main():
    # Soporte High-DPI en pantallas modernas
    QApplication.setHighDpiScaleFactorRoundingPolicy(
        Qt.HighDpiScaleFactorRoundingPolicy.PassThrough
    )

    _set_windows_app_id()
    app = QApplication(sys.argv)
    app.setApplicationName("Advanced WhatsApp")
    app.setOrganizationName("MagTecnologia")
    app.setQuitOnLastWindowClosed(False)   # la ventana puede quedar oculta en la bandeja
    if os.path.exists(ICON_PATH):
        app.setWindowIcon(QIcon(ICON_PATH))

    # Registro en Windows (identidad, advancedwhatsapp://, menú Inicio) sin demorar el arranque
    import threading
    from app import windows_integration
    threading.Thread(target=lambda: (windows_integration.integrate_with_windows(),
                                     windows_integration.refresh_autostart_command()),
                     daemon=True, name="advancedwhatsapp-win-integration").start()

    # 1. Mostrar SplashScreen inmediatamente (salvo en el inicio con Windows)
    splash = _NoSplash() if BACKGROUND else (_SPLASH_APARTE or SplashScreen())
    splash.show()
    app.processEvents()

    # 2. Inicializar SQLite
    splash.set_status("Iniciando base de datos...", 30)
    app.processEvents()
    init_db()

    # 3. Cargar interfaz principal y chats
    splash.set_status("Cargando tus mensajes...", 50)
    app.processEvents()
    window = MainWindow(start_hidden=BACKGROUND)
    app.commitDataRequest.connect(window.on_session_ending)
    app.aboutToQuit.connect(window.shutdown)

    # 4. Conectar con WhatsApp dentro de la pantalla de carga (sin diálogos intermedios)
    needs_link = _wait_for_whatsapp(app, splash, window)

    # 5. Transición a MainWindow
    splash.set_status("¡Listo!", 100)
    app.processEvents()
    splash.wait_until_full()
    if not BACKGROUND:
        time.sleep(0.3)
        window.restore_geometry_and_show()
    splash.close()
    window.after_startup()
    if needs_link:
        if BACKGROUND:
            window.notifications.notify_simple(
                "Advanced WhatsApp necesita que vuelvas a vincular WhatsApp",
                "Tocá acá y escaneá el código QR con tu celular.", uri="advancedwhatsapp://link", tag="link", sound=True)
        else:
            # Solo si WhatsApp pide vincular de verdad (sesión cerrada o primera vez)
            QTimer.singleShot(200, window._open_qr_dialog)
    if LAUNCH_URI:
        QTimer.singleShot(300, lambda: window.handle_uri(LAUNCH_URI))

    sys.exit(app.exec())


if __name__ == "__main__":
    main()
