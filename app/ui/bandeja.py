"""
Advanced WhatsApp - Ícono en la bandeja del sistema (como ERIK)
==============================================================
En Windows se registra con Shell_NotifyIconW y un GUID propio de Advanced WhatsApp:
- un ícono fantasma que quedó de un cierre forzado se reemplaza en vez de duplicarse (mismo GUID);
- si el Explorador se reinicia, el ícono vuelve solo (mensaje "TaskbarCreated");
- no se pisa con otras apps de Python (ERIK, MAGNETO) que corren con el mismo pythonw.exe.

`Bandeja` imita lo que la app usaba de QSystemTrayIcon (activated, messageClicked, setIcon, setToolTip,
setContextMenu, show, hide, isVisible, showMessage, icon), así main_window y notifications no cambian.
Fuera de Windows, en "offscreen" o si la API rechaza el ícono, adentro se usa un QSystemTrayIcon común.
"""

import ctypes
import os
import sys
import uuid
from typing import Optional

from PySide6.QtCore import QObject, Qt, Signal
from PySide6.QtGui import QCursor, QGuiApplication, QIcon
from PySide6.QtWidgets import QMenu, QSystemTrayIcon, QWidget

from app.logger import log_info, log_warning

# Espacio de nombres fijo para derivar el GUID: Windows ata cada GUID a la ruta del ejecutable, por eso se deriva de
# esa ruta (python.exe, pythonw.exe y AdvancedWhatsapp.exe tienen cada uno el suyo y nunca chocan)
_ESPACIO_GUID = uuid.UUID("6b1f3c52-8f0e-4d0a-9a7e-2a5d1c0b7e41")

NIM_ADD, NIM_MODIFY, NIM_DELETE, NIM_SETVERSION = 0, 1, 2, 4
NIF_MESSAGE, NIF_ICON, NIF_TIP, NIF_INFO, NIF_GUID, NIF_SHOWTIP = 0x01, 0x02, 0x04, 0x10, 0x20, 0x80
NOTIFYICON_VERSION_4 = 4
NIIF_USER, NIIF_LARGE_ICON, NIIF_RESPECT_QUIET_TIME = 0x04, 0x20, 0x80
WM_CALLBACK_BANDEJA = 0x8000 + 0x46            # WM_APP + algo propio
WM_CONTEXTMENU = 0x007B
NIN_SELECT, NIN_KEYSELECT, NIN_BALLOONUSERCLICK = 0x0400, 0x0401, 0x0405
SM_CXSMICON = 49


def guid_bandeja() -> uuid.UUID:
    return uuid.uuid5(_ESPACIO_GUID, os.path.normcase(os.path.abspath(sys.executable or "pythonw.exe")))


if sys.platform == "win32":
    from ctypes import wintypes

    class _GUID(ctypes.Structure):
        _fields_ = [("Data1", wintypes.DWORD), ("Data2", wintypes.WORD), ("Data3", wintypes.WORD),
                    ("Data4", ctypes.c_ubyte * 8)]

    class _NOTIFYICONDATAW(ctypes.Structure):
        _fields_ = [
            ("cbSize", wintypes.DWORD), ("hWnd", wintypes.HWND), ("uID", wintypes.UINT),
            ("uFlags", wintypes.UINT), ("uCallbackMessage", wintypes.UINT), ("hIcon", wintypes.HICON),
            ("szTip", wintypes.WCHAR * 128), ("dwState", wintypes.DWORD), ("dwStateMask", wintypes.DWORD),
            ("szInfo", wintypes.WCHAR * 256), ("uVersion", wintypes.UINT), ("szInfoTitle", wintypes.WCHAR * 64),
            ("dwInfoFlags", wintypes.DWORD), ("guidItem", _GUID), ("hBalloonIcon", wintypes.HICON),
        ]

    def _api():
        shell32 = ctypes.WinDLL("shell32", use_last_error=True)
        user32 = ctypes.WinDLL("user32", use_last_error=True)
        shell32.Shell_NotifyIconW.argtypes = (wintypes.DWORD, ctypes.POINTER(_NOTIFYICONDATAW))
        shell32.Shell_NotifyIconW.restype = wintypes.BOOL
        user32.DestroyIcon.argtypes = (wintypes.HICON,)
        user32.RegisterWindowMessageW.argtypes = (wintypes.LPCWSTR,)
        user32.RegisterWindowMessageW.restype = wintypes.UINT
        user32.GetDpiForWindow.argtypes = (wintypes.HWND,)
        user32.GetDpiForWindow.restype = wintypes.UINT
        user32.GetSystemMetricsForDpi.argtypes = (ctypes.c_int, wintypes.UINT)
        user32.SetForegroundWindow.argtypes = (wintypes.HWND,)
        return shell32, user32


class _VentanaMensajes(QWidget):
    """Ventana nativa invisible que recibe los clics del ícono y el aviso de Explorador reiniciado."""

    def __init__(self, bandeja: "Bandeja"):
        super().__init__(None, Qt.Tool | Qt.FramelessWindowHint)
        self._bandeja = bandeja
        self.hwnd = int(self.winId())

    def nativeEvent(self, tipo, mensaje):
        if tipo == b"windows_generic_MSG":
            msg = wintypes.MSG.from_address(int(mensaje))
            if self._bandeja._atender(msg.message, msg.lParam or 0):
                return True, 0
        return False, 0


class Bandeja(QObject):
    activated = Signal(object)    # QSystemTrayIcon.ActivationReason
    messageClicked = Signal()

    def __init__(self, icono: QIcon, tooltip: str = "", parent=None):
        super().__init__(parent)
        self._icono = icono
        self._tooltip = tooltip
        self._menu: Optional[QMenu] = None
        self._visible = False
        self._nativa = False
        self._hicon = 0
        self._qt: Optional[QSystemTrayIcon] = None
        if sys.platform == "win32" and QGuiApplication.platformName() == "windows":
            try:
                self._iniciar_nativa()
            except (OSError, AttributeError, ValueError) as e:
                log_warning("[Bandeja] Falló la API de Windows, se usa la bandeja de Qt", e)
                self._nativa = False
        if not self._nativa and QSystemTrayIcon.isSystemTrayAvailable():
            self._qt = QSystemTrayIcon(icono, self)
            self._qt.setToolTip(tooltip)
            self._qt.activated.connect(self.activated)
            self._qt.messageClicked.connect(self.messageClicked)

    @staticmethod
    def disponible() -> bool:
        return sys.platform == "win32" or QSystemTrayIcon.isSystemTrayAvailable()

    @property
    def es_nativa(self) -> bool:
        return self._nativa

    # ── Interfaz de QSystemTrayIcon ──

    def icon(self) -> QIcon:
        return self._icono

    def setIcon(self, icono: QIcon) -> None:
        self._icono = icono
        if self._nativa:
            self._cargar_icono()
            if self._visible:
                datos = self._datos(NIF_ICON)
                datos.hIcon = self._hicon
                self._shell32.Shell_NotifyIconW(NIM_MODIFY, ctypes.byref(datos))
        elif self._qt is not None:
            self._qt.setIcon(icono)

    def setToolTip(self, texto: str) -> None:
        self._tooltip = texto
        if self._nativa:
            if self._visible:
                datos = self._datos(NIF_TIP | NIF_SHOWTIP)
                datos.szTip = texto[:127]
                self._shell32.Shell_NotifyIconW(NIM_MODIFY, ctypes.byref(datos))
        elif self._qt is not None:
            self._qt.setToolTip(texto)

    def setContextMenu(self, menu: QMenu) -> None:
        self._menu = menu
        if self._qt is not None:
            self._qt.setContextMenu(menu)

    def show(self) -> None:
        if self._nativa:
            self._visible = self._agregar()
        elif self._qt is not None:
            self._qt.show()
            self._visible = True

    def hide(self) -> None:
        if self._nativa:
            self._shell32.Shell_NotifyIconW(NIM_DELETE, ctypes.byref(self._datos(0)))
        elif self._qt is not None:
            self._qt.hide()
        self._visible = False

    def isVisible(self) -> bool:
        return self._visible

    def showMessage(self, titulo: str, texto: str, _icono=None, ms: int = 6000) -> None:
        """Globo de Windows con el ícono de la app (respeta «No molestar»). Respaldo de los toasts."""
        if self._nativa:
            datos = self._datos(NIF_INFO)
            datos.szInfoTitle = (titulo or "")[:63]
            datos.szInfo = (texto or "")[:255]
            datos.dwInfoFlags = NIIF_USER | NIIF_LARGE_ICON | NIIF_RESPECT_QUIET_TIME
            datos.hBalloonIcon = self._hicon
            if not self._shell32.Shell_NotifyIconW(NIM_MODIFY, ctypes.byref(datos)):
                log_warning(f"[Bandeja] No se pudo mostrar el aviso (error {ctypes.get_last_error()})")
        elif self._qt is not None:
            self._qt.showMessage(titulo, texto, self._icono, ms)

    def reafirmar(self) -> None:
        """Confirma que el ícono siga en la bandeja; si Windows lo perdió, lo vuelve a poner."""
        if not self._visible:
            return
        if self._nativa:
            datos = self._datos(NIF_TIP | NIF_SHOWTIP)
            datos.szTip = self._tooltip[:127]
            if not self._shell32.Shell_NotifyIconW(NIM_MODIFY, ctypes.byref(datos)):
                log_info("[Bandeja] Windows había perdido el ícono: se vuelve a agregar.")
                self._agregar()
        elif self._qt is not None:
            self._qt.hide()
            self._qt.show()

    def quitar(self) -> None:
        """Saca el ícono de la bandeja al salir (para no dejar fantasmas) y libera el ícono nativo."""
        self.hide()
        if self._nativa and self._hicon:
            self._user32.DestroyIcon(self._hicon)
            self._hicon = 0

    # ── Windows ──

    def _iniciar_nativa(self) -> None:
        self._shell32, self._user32 = _api()
        self._guid = _GUID()
        ctypes.memmove(ctypes.byref(self._guid), guid_bandeja().bytes_le, 16)
        self._msg_taskbar_creada = self._user32.RegisterWindowMessageW("TaskbarCreated")
        self._ventana = _VentanaMensajes(self)
        self._cargar_icono()
        self._nativa = True

    def _datos(self, flags: int):
        datos = _NOTIFYICONDATAW()
        datos.cbSize = ctypes.sizeof(_NOTIFYICONDATAW)
        datos.hWnd = self._ventana.hwnd
        datos.uFlags = flags | NIF_GUID
        datos.guidItem = self._guid
        return datos

    def _cargar_icono(self) -> None:
        """Pasa el QIcon a un HICON del tamaño exacto que pide la bandeja con el DPI actual."""
        dpi = self._user32.GetDpiForWindow(self._ventana.hwnd) or 96
        lado = self._user32.GetSystemMetricsForDpi(SM_CXSMICON, dpi) or 16
        imagen = self._icono.pixmap(lado, lado).toImage()
        if imagen.isNull():
            raise ValueError("el ícono de la bandeja está vacío")
        nuevo = int(imagen.toHICON())
        if not nuevo:
            raise OSError("Windows no pudo crear el ícono de la bandeja")
        viejo, self._hicon = self._hicon, nuevo
        if viejo:
            self._user32.DestroyIcon(viejo)

    def _agregar(self) -> bool:
        # Si quedó un ícono de una app que se cerró de golpe (mismo GUID), se borra antes de agregar el nuevo
        self._shell32.Shell_NotifyIconW(NIM_DELETE, ctypes.byref(self._datos(0)))
        datos = self._datos(NIF_MESSAGE | NIF_ICON | NIF_TIP | NIF_SHOWTIP)
        datos.uCallbackMessage = WM_CALLBACK_BANDEJA
        datos.hIcon = self._hicon
        datos.szTip = self._tooltip[:127]
        if not self._shell32.Shell_NotifyIconW(NIM_ADD, ctypes.byref(datos)):
            log_warning(f"[Bandeja] Windows rechazó el ícono (error {ctypes.get_last_error()})")
            return False
        version = self._datos(0)
        version.uVersion = NOTIFYICON_VERSION_4
        self._shell32.Shell_NotifyIconW(NIM_SETVERSION, ctypes.byref(version))
        return True

    def _atender(self, mensaje: int, lparam: int) -> bool:
        if mensaje == WM_CALLBACK_BANDEJA:
            evento = lparam & 0xFFFF
            if evento in (NIN_SELECT, NIN_KEYSELECT):
                self.activated.emit(QSystemTrayIcon.Trigger)
            elif evento == NIN_BALLOONUSERCLICK:
                self.messageClicked.emit()
            elif evento == WM_CONTEXTMENU and self._menu is not None:
                # Sin esto el menú no se cierra al hacer clic afuera
                self._user32.SetForegroundWindow(self._ventana.hwnd)
                self._menu.popup(QCursor.pos())
                self._menu.activateWindow()
            return True
        if mensaje == self._msg_taskbar_creada:
            if self._visible:
                log_info("[Bandeja] El Explorador se reinició: se vuelve a agregar el ícono.")
                self._cargar_icono()   # puede haber cambiado el DPI
                self._visible = self._agregar()
            return True
        return False
