"""
Advanced WhatsApp - Consola de logs
===================================
Acerca de › «Ver registro»: muestra en vivo lo que la app anota (app/logger.py) y, a pedido, el log del gateway
de Node. Filtro por texto y «solo errores y avisos». Las líneas nuevas se juntan y se pintan cada 300 ms, así una
ráfaga de logs no traba la ventana.
"""

import os

from PySide6.QtCore import QObject, Qt, QTimer, QUrl, Signal
from PySide6.QtGui import QDesktopServices, QFont, QGuiApplication
from PySide6.QtWidgets import (
    QCheckBox, QComboBox, QDialog, QHBoxLayout, QLineEdit, QPlainTextEdit, QPushButton, QVBoxLayout,
)

from app import logger
from app.ui.icons import icon
from app.ui.theme import C

MAX_LINEAS = 5000
_MARCAS_PROBLEMA = ("[ERROR]", "[AVISO]", "Traceback", "Error", "error:", "Fatal")


def es_problema(linea: str) -> bool:
    return any(m in linea for m in _MARCAS_PROBLEMA)


class _Puente(QObject):
    """Pasa las líneas del hilo que escribe al hilo de Qt."""
    linea = Signal(str)


class LogConsole(QDialog):
    def __init__(self, parent=None):
        super().__init__(parent)
        self.setWindowTitle("Registro de Advanced WhatsApp")
        self.resize(900, 560)
        self._pendientes: list = []
        self._puente = _Puente(self)
        self._puente.linea.connect(self._recibir)
        self._oyente = self._puente.linea.emit

        lay = QVBoxLayout(self)
        barra = QHBoxLayout()
        self.origen = QComboBox()
        self.origen.addItems(["App (en vivo)", "Gateway de WhatsApp (Node)"])
        self.origen.currentIndexChanged.connect(self._recargar)
        barra.addWidget(self.origen)
        self.filtro = QLineEdit()
        self.filtro.setPlaceholderText("Filtrar…")
        self.filtro.setClearButtonEnabled(True)
        self.filtro.textChanged.connect(lambda _: self._recargar())
        barra.addWidget(self.filtro, 1)
        self.solo_problemas = QCheckBox("Solo errores y avisos")
        self.solo_problemas.toggled.connect(lambda _: self._recargar())
        barra.addWidget(self.solo_problemas)
        lay.addLayout(barra)

        self.vista = QPlainTextEdit()
        self.vista.setReadOnly(True)
        self.vista.setMaximumBlockCount(MAX_LINEAS)
        self.vista.setLineWrapMode(QPlainTextEdit.NoWrap)
        fuente = QFont("Cascadia Mono")
        fuente.setStyleHint(QFont.Monospace)
        fuente.setPointSize(9)
        self.vista.setFont(fuente)
        self.vista.setStyleSheet(f"QPlainTextEdit {{ background: {C['chat_bg']}; color: {C['text']}; }}")
        lay.addWidget(self.vista, 1)

        botones = QHBoxLayout()
        b_carpeta = QPushButton("Abrir carpeta de logs")
        b_carpeta.setIcon(icon("folder"))
        b_carpeta.clicked.connect(self._abrir_carpeta)
        botones.addWidget(b_carpeta)
        b_hoy = QPushButton("Abrir el archivo de hoy")
        b_hoy.clicked.connect(lambda: QDesktopServices.openUrl(QUrl.fromLocalFile(logger.ruta_actual())))
        botones.addWidget(b_hoy)
        botones.addStretch()
        b_copiar = QPushButton("Copiar lo que se ve")
        b_copiar.clicked.connect(lambda: QGuiApplication.clipboard().setText(self.vista.toPlainText()))
        botones.addWidget(b_copiar)
        b_cerrar = QPushButton("Cerrar")
        b_cerrar.clicked.connect(self.close)
        botones.addWidget(b_cerrar)
        lay.addLayout(botones)

        self._timer = QTimer(self)
        self._timer.setInterval(300)
        self._timer.timeout.connect(self._volcar)
        logger.escuchar(self._oyente)
        self._recargar()
        self._timer.start()

    # ── Contenido ──
    def _recibir(self, linea: str):
        self._pendientes.append(linea)

    def _pasa(self, linea: str) -> bool:
        if self.solo_problemas.isChecked() and not es_problema(linea):
            return False
        texto = self.filtro.text().strip().lower()
        return not texto or texto in linea.lower()

    def _recargar(self, *_):
        self._pendientes.clear()
        if self.origen.currentIndex() == 0:
            lineas = logger.ultimas_lineas()
        else:
            lineas = logger.leer_cola(logger.GATEWAY_LOG).splitlines()
        self.vista.setPlainText("\n".join(l for l in lineas if self._pasa(l)))
        self._al_final()

    def _volcar(self):
        pendientes, self._pendientes = self._pendientes, []
        if not pendientes or self.origen.currentIndex() != 0:
            return
        nuevas = [l for l in pendientes if self._pasa(l)]
        if not nuevas:
            return
        barra = self.vista.verticalScrollBar()
        abajo = barra.value() >= barra.maximum() - 4   # si el usuario subió a leer, no se lo mueve
        self.vista.appendPlainText("\n".join(nuevas))
        if abajo:
            self._al_final()

    def _al_final(self):
        barra = self.vista.verticalScrollBar()
        barra.setValue(barra.maximum())

    def _abrir_carpeta(self):
        os.makedirs(logger.LOGS_DIR, exist_ok=True)
        QDesktopServices.openUrl(QUrl.fromLocalFile(os.path.dirname(logger.ruta_actual())))

    def closeEvent(self, event):
        logger.quitar_oyente(self._oyente)
        self._timer.stop()
        super().closeEvent(event)

    def done(self, r):
        logger.quitar_oyente(self._oyente)
        super().done(r)
