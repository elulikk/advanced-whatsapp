"""
Advanced WhatsApp - Ventana «Actualizar Advanced WhatsApp» (estilo ERIK)
=========================================================================
Qué trae la versión nueva, «Actualizar ahora», la barra de progreso con sus pasos y el reinicio. Si algo falla ofrece
el actualizador de emergencia (ACTUALIZAR_ADVANCEDWHATSAPP.bat). La búsqueda periódica (cada 3 h) la hace
UpdateController (update_ui.py), que es el que enciende el aviso de arriba y abre esta ventana.

Lo que hace por debajo está en app/actualizador.py.
"""
from html import escape

from PySide6.QtCore import Qt, QThread, QTimer, Signal
from PySide6.QtWidgets import (QApplication, QDialog, QHBoxLayout, QLabel, QMessageBox, QProgressBar, QPushButton,
                               QTextBrowser, QVBoxLayout, QWidget)

from app import actualizador
from app.actualizador import PASOS, TOPES, Actualizador, Cancelada, ErrorActualizacion, Estado
from app.config import APP_VERSION
from app.ui.theme import C

PASO_REINICIO = "Reiniciar Advanced WhatsApp"
_hilos_sueltos: set = set()   # búsquedas que siguen después de cerrar la ventana


def texto_boton(estado: Estado) -> str:
    if estado.hay_nueva:
        return f"Actualizar a v{estado.nueva}" if tupla(estado.nueva) > tupla(estado.instalada) \
            else "Actualizar Advanced WhatsApp"
    if estado.falta_reiniciar:
        return "Reiniciar para usar la versión nueva"
    return "Buscar actualizaciones"


def tupla(v: str) -> tuple:
    return actualizador.tupla_version(v)


def hay_algo_para_hacer(estado: Estado) -> bool:
    return estado.hay_nueva or estado.falta_reiniciar


# ─── Hilos ────────────────────────────────────────────────────────────────────

class _HiloBuscar(QThread):
    listo = Signal(object)

    def __init__(self, act: Actualizador, parent=None):
        super().__init__(parent)
        self._act = act

    def run(self):
        self.listo.emit(self._act.buscar())


class _HiloActualizar(QThread):
    avance = Signal(int, float, str)    # paso, fracción (-1 = sin medida), detalle
    listo = Signal(object)              # Resultado
    fallo = Signal(str, bool)           # mensaje, ofrecer emergencia
    cancelado = Signal()

    def __init__(self, act: Actualizador, parent=None):
        super().__init__(parent)
        self._act = act

    def _avisar(self, paso: int, fraccion, detalle: str):
        self.avance.emit(paso, -1.0 if fraccion is None else float(fraccion), detalle)

    def run(self):
        try:
            self.listo.emit(self._act.actualizar(self._avisar))
        except Cancelada:
            self.cancelado.emit()
        except ErrorActualizacion as e:
            print(f"[Actualizador] {e}")
            self.fallo.emit(str(e), e.emergencia)


# ─── Ventana ──────────────────────────────────────────────────────────────────

def _etiqueta(texto: str = "", tam: int = 0, tono: str = "") -> QLabel:
    lbl = QLabel(texto)
    lbl.setWordWrap(True)
    estilo = (f"font-size: {tam}px;" if tam else "") + (f"color: {C[tono]};" if tono else "")
    if estilo:
        lbl.setStyleSheet(estilo)
    return lbl


def _boton(texto: str, primario: bool = False, al_click=None) -> QPushButton:
    b = QPushButton(texto)
    b.setCursor(Qt.PointingHandCursor)
    if primario:
        b.setObjectName("btnPrimary")
    if al_click:
        b.clicked.connect(al_click)
    return b


class DialogoActualizar(QDialog):
    """`ctl` (UpdateController, opcional) recibe el estado nuevo y sabe cerrar la app con orden antes de reiniciar."""

    def __init__(self, padre: QWidget = None, ctl=None, buscar_al_abrir: bool = True, act: Actualizador = None):
        super().__init__(padre)
        self.setWindowTitle("Actualizar Advanced WhatsApp")
        self.setMinimumWidth(560)
        self._ctl = ctl
        self._act = act or Actualizador()
        self._estado = Estado()
        self._hilo = None
        self._trabajando = False
        self._reiniciando = False
        self._progreso = 0

        v = QVBoxLayout(self)
        v.setContentsMargins(18, 16, 18, 14)
        v.setSpacing(8)
        self.lbl_titulo = _etiqueta("", 16)
        self.lbl_titulo.setStyleSheet("font-size: 16px; font-weight: 600;")
        self.lbl_detalle = _etiqueta("", 0, "text_2")
        self.lbl_detalle.setTextInteractionFlags(Qt.TextSelectableByMouse)
        v.addWidget(self.lbl_titulo)
        v.addWidget(self.lbl_detalle)

        self.visor = QTextBrowser()
        self.visor.setOpenExternalLinks(True)
        self.visor.setMinimumHeight(180)
        v.addWidget(self.visor, 1)

        # Pasos con su marca, la barra y el detalle de lo que está haciendo
        self.caja_progreso = QWidget()
        vp = QVBoxLayout(self.caja_progreso)
        vp.setContentsMargins(0, 4, 0, 0)
        vp.setSpacing(5)
        self.lbl_pasos = []
        for nombre in (*PASOS, PASO_REINICIO):
            lbl = _etiqueta(nombre)
            self.lbl_pasos.append(lbl)
            vp.addWidget(lbl)
        self.barra = QProgressBar()
        self.barra.setRange(0, 1000)
        self.barra.setTextVisible(False)
        self.barra.setFixedHeight(10)
        self.barra.setStyleSheet(
            f"QProgressBar {{ background: {C['raised']}; border: 1px solid {C['border']}; border-radius: 4px; }}"
            f"QProgressBar::chunk {{ background: {C['accent']}; border-radius: 3px; }}")
        self.lbl_porcentaje = _etiqueta("0 %", 11, "text_2")
        self.lbl_porcentaje.setFixedWidth(40)
        self.lbl_porcentaje.setAlignment(Qt.AlignRight | Qt.AlignVCenter)
        fila_barra = QHBoxLayout()
        fila_barra.setSpacing(8)
        fila_barra.addWidget(self.barra, 1)
        fila_barra.addWidget(self.lbl_porcentaje)
        vp.addSpacing(4)
        vp.addLayout(fila_barra)
        self.lbl_haciendo = _etiqueta("", 11, "text_2")
        self.lbl_haciendo.setMinimumHeight(18)
        vp.addWidget(self.lbl_haciendo)
        v.addWidget(self.caja_progreso)

        self.btn_emergencia = _boton("Usar el actualizador de emergencia…", al_click=self._usar_emergencia)
        self.btn_emergencia.setToolTip(f"Cierra la app y sigue con {actualizador.BAT_EMERGENCIA} en otra ventana.")
        self.btn_cerrar = _boton("Cerrar", al_click=self.reject)
        self.btn_buscar = _boton("Buscar de nuevo", al_click=self.buscar)
        self.btn_accion = _boton("Actualizar ahora", True, self._accion)
        fila = QHBoxLayout()
        fila.addWidget(self.btn_emergencia)
        fila.addStretch()
        for b in (self.btn_cerrar, self.btn_buscar, self.btn_accion):
            fila.addWidget(b)
        v.addLayout(fila)

        self._mostrar_progreso(False)
        self.btn_emergencia.hide()
        if buscar_al_abrir:
            QTimer.singleShot(0, self.buscar)

    # ─── Buscar ───────────────────────────────────────────────────────────────

    def buscar(self):
        self._titulo("Buscando una versión nueva…", f"Instalada: v{APP_VERSION}")
        self._mostrar_progreso(False)
        self.visor.hide()
        for b in (self.btn_accion, self.btn_buscar, self.btn_emergencia):
            b.hide()
        self._hilo = _HiloBuscar(self._act, self)
        self._hilo.listo.connect(self.mostrar_estado)
        self._hilo.start()

    def mostrar_estado(self, estado: Estado):
        self._estado = estado
        if self._ctl is not None:
            self._ctl.fijar(estado)
        self._mostrar_progreso(False)
        self.btn_emergencia.setVisible(bool(estado.error))
        self.btn_buscar.setVisible(not estado.hay_nueva)
        self.btn_accion.setVisible(hay_algo_para_hacer(estado))
        self.visor.setVisible(estado.hay_nueva and bool(estado.novedades or estado.cambios))
        if estado.error:
            self._titulo("No se pudo buscar la versión nueva", estado.error, "danger_text")
        elif estado.hay_nueva:
            mismo = tupla(estado.nueva) <= tupla(estado.instalada)
            self._titulo("Hay cambios nuevos para esta versión" if mismo else f"Hay una versión nueva: v{estado.nueva}",
                         f"Instalada: v{estado.instalada}. Se baja de GitHub. Advanced WhatsApp sigue andando mientras "
                         "tanto; al final se reinicia sola (unos segundos).")
            self.btn_accion.setText("Actualizar ahora")
            self.visor.setHtml(self._html_novedades(estado))
        elif estado.falta_reiniciar:
            self._titulo("La versión nueva ya está bajada: falta reiniciar",
                         f"Está corriendo la v{estado.instalada} de antes. Reiniciar tarda unos segundos.")
            self.btn_accion.setText("Reiniciar Advanced WhatsApp")
        else:
            self._titulo("Advanced WhatsApp está al día", f"Instalada: v{estado.instalada}, la última en GitHub.",
                         "accent_hi")
        self.adjustSize()

    @staticmethod
    def _html_novedades(estado: Estado) -> str:
        partes = []
        for titulo, puntos in estado.novedades:
            partes.append(f"<p style='margin:8px 0 2px 0; color:{C['text']};'><b>{escape(titulo)}</b></p><ul style='margin:0'>")
            partes += [f"<li style='color:{C['text_2']};'>{actualizador.markdown_a_html(p)}</li>" for p in puntos]
            partes.append("</ul>")
        if estado.cambios:
            partes.append(f"<p style='margin:8px 0 2px 0; color:{C['text']};'><b>Cambios ({len(estado.cambios)})</b></p>"
                          "<ul style='margin:0'>")
            partes += [f"<li style='color:{C['text_2']};'>{escape(c)}</li>" for c in estado.cambios]
            partes.append("</ul>")
        return "".join(partes)

    # ─── Actualizar ───────────────────────────────────────────────────────────

    def _accion(self):
        if self._estado.hay_nueva:
            self._actualizar()
        else:
            self._mostrar_progreso(True)
            self._poner_avance(1000)
            for i in range(len(PASOS)):
                self._marcar_paso(i, "hecho")
            self._preparar_reinicio()

    def _actualizar(self):
        self._trabajando = True
        self._progreso = 0
        self.visor.hide()
        self._mostrar_progreso(True)
        for b in (self.btn_accion, self.btn_buscar, self.btn_emergencia):
            b.hide()
        self.btn_cerrar.setText("Cancelar")
        self.btn_cerrar.setEnabled(True)
        nombre = f" a v{self._estado.nueva}" if tupla(self._estado.nueva) > tupla(self._estado.instalada) else ""
        self._titulo(f"Actualizando Advanced WhatsApp{nombre}…",
                     "La app sigue andando. Se puede cancelar hasta el último paso.")
        for i in range(len(self.lbl_pasos)):
            self._marcar_paso(i, "espera")
        self._hilo = _HiloActualizar(self._act, self)
        self._hilo.avance.connect(self._al_avanzar)
        self._hilo.listo.connect(self._al_terminar)
        self._hilo.fallo.connect(self._al_fallar)
        self._hilo.cancelado.connect(self._al_cancelar)
        self._hilo.start()

    def _al_avanzar(self, paso: int, fraccion: float, detalle: str):
        for i in range(len(PASOS)):
            self._marcar_paso(i, "hecho" if i < paso or (i == paso and fraccion >= 1) else
                              "ahora" if i == paso else "espera")
        base = TOPES[paso - 1] if paso else 0
        valor = base + (TOPES[paso] - base) * max(0.0, min(1.0, fraccion)) if fraccion >= 0 else base
        self._poner_avance(int(valor))
        self.lbl_haciendo.setText(detalle)
        if paso == actualizador.PASO_INSTALAR:
            self.btn_cerrar.setEnabled(False)   # tocar la carpeta no se corta por la mitad

    def _al_terminar(self, resultado):
        self._trabajando = False
        if self._ctl is not None:
            self._ctl.fijar(Estado(APP_VERSION, resultado.version, False, True, resultado.origen))
        if resultado.guardo_cambios:
            print("[Actualizador] Los archivos cambiados a mano quedaron en «git stash list».")
        self._poner_avance(1000)
        self._preparar_reinicio(f"Advanced WhatsApp v{resultado.version} instalada")

    def _al_fallar(self, mensaje: str, emergencia: bool):
        self._trabajando = False
        paso = next((i for i, lbl in enumerate(self.lbl_pasos) if lbl.property("marca") == "ahora"), None)
        if paso is not None:
            self._marcar_paso(paso, "error")
        self._titulo("No se pudo actualizar", mensaje, "danger_text")
        self.lbl_haciendo.setText("Advanced WhatsApp sigue abierta y andando con la versión de antes.")
        self._botones_de_vuelta()
        self.btn_emergencia.show()
        self.btn_emergencia.setObjectName("btnPrimary" if emergencia else "")
        self.btn_emergencia.style().unpolish(self.btn_emergencia)
        self.btn_emergencia.style().polish(self.btn_emergencia)
        self.adjustSize()

    def _al_cancelar(self):
        self._trabajando = False
        self._botones_de_vuelta()
        self.mostrar_estado(self._estado)

    def _botones_de_vuelta(self):
        self.btn_cerrar.setText("Cerrar")
        self.btn_cerrar.setEnabled(True)
        self.btn_buscar.show()

    # ─── Reinicio ─────────────────────────────────────────────────────────────

    def _preparar_reinicio(self, titulo: str = "Reiniciando Advanced WhatsApp"):
        self._trabajando = True
        self._marcar_paso(len(PASOS), "ahora")
        self._titulo(titulo, "Advanced WhatsApp se cierra y vuelve a abrirse sola en unos segundos.", "accent_hi")
        for b in (self.btn_cerrar, self.btn_buscar, self.btn_accion):
            b.hide()
        self.lbl_haciendo.setText("Cerrando…")
        QTimer.singleShot(1200, self._reiniciar)   # que se llegue a leer que terminó

    def _reiniciar(self):
        if self._reiniciando:
            return
        self._reiniciando = True
        try:
            actualizador.lanzar_reinicio()
        except OSError as e:
            self._reiniciando = False
            self._al_fallar(f"La versión nueva quedó instalada, pero la app no se pudo volver a abrir sola: {e}\n"
                            "Cerrala y abrila de nuevo.", False)
            self.btn_cerrar.show()
            return
        self._cerrar_app()

    def _cerrar_app(self):
        print("[Actualizador] Advanced WhatsApp se cierra para actualizarse.")
        actualizador.salir_aunque_quede_algo()
        if self._ctl is not None:
            try:
                self._ctl.cerrar_para_reiniciar()
            except Exception as e:
                print(f"[Actualizador] Error al preparar el cierre: {e}")
        # exit() y no quit(): quit() le pregunta a cada ventana si se puede cerrar (y la principal se va a la bandeja)
        QApplication.exit(0)

    def _usar_emergencia(self):
        if QMessageBox.question(
                self, "Actualizador de emergencia",
                f"Advanced WhatsApp se cierra y {actualizador.BAT_EMERGENCIA} sigue en otra ventana: baja la versión "
                "nueva, instala lo que falte y vuelve a abrir la app.\n\n¿Seguir?",
                QMessageBox.Yes | QMessageBox.No, QMessageBox.No) != QMessageBox.Yes:
            return
        try:
            actualizador.abrir_emergencia()
        except (ErrorActualizacion, OSError) as e:
            QMessageBox.warning(self, "Actualizador de emergencia", str(e))
            return
        self._trabajando = True
        self._cerrar_app()

    # ─── Dibujo ───────────────────────────────────────────────────────────────

    def _titulo(self, titulo: str, detalle: str = "", tono: str = ""):
        self.lbl_titulo.setText(titulo)
        self.lbl_titulo.setStyleSheet("font-size: 16px; font-weight: 600;" + (f"color: {C[tono]};" if tono else ""))
        self.lbl_detalle.setText(detalle)
        self.lbl_detalle.setVisible(bool(detalle))

    def _mostrar_progreso(self, ver: bool):
        self.caja_progreso.setVisible(ver)
        if ver:
            self.adjustSize()

    def _poner_avance(self, valor: int):
        # La barra nunca retrocede (la revisión puede volver a instalar dependencias)
        self._progreso = max(self._progreso, valor)
        self.barra.setValue(self._progreso)
        self.lbl_porcentaje.setText(f"{self._progreso // 10} %")

    def _marcar_paso(self, indice: int, marca: str):
        lbl = self.lbl_pasos[indice]
        simbolo, tono = {"hecho": ("✓", "accent_hi"), "ahora": ("●", "text"), "error": ("×", "danger_text"),
                         "espera": ("○", "text_3")}[marca]
        nombre = (*PASOS, PASO_REINICIO)[indice]
        lbl.setProperty("marca", marca)
        lbl.setText(f"{simbolo}  {nombre}")
        lbl.setStyleSheet(f"color: {C[tono]};" + (" font-weight: 600;" if marca == "ahora" else ""))

    # ─── Cerrar ───────────────────────────────────────────────────────────────

    def reject(self):
        """Cerrar, Esc o la X: mientras actualiza cancela (si todavía se puede) y la ventana sigue hasta que pare."""
        if self._trabajando:
            if self.btn_cerrar.isVisible() and self.btn_cerrar.isEnabled():
                self._act.cancelar.set()
                self.btn_cerrar.setEnabled(False)
                self.lbl_haciendo.setText("Cancelando…")
            return
        self._act.cancelar.set()   # corta una búsqueda en curso
        if self._hilo is not None and self._hilo.isRunning():
            # Puede estar esperando a GitHub: se lo deja terminar solo, sin trabar la ventana
            hilo = self._hilo
            try:
                hilo.listo.disconnect(self.mostrar_estado)
            except (RuntimeError, TypeError):
                pass
            hilo.setParent(None)
            _hilos_sueltos.add(hilo)
            hilo.finished.connect(lambda: _hilos_sueltos.discard(hilo))
        super().reject()
