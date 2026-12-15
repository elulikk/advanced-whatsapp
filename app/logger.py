"""
Advanced WhatsApp - Registro (logs)
===================================
Todo lo que la app imprime (print) y los errores van a ~/.magsapp/logs/AÑO/MM_MES/DD.txt: un archivo por día, como
ERIK, así un día con mucho movimiento no pisa lo de ayer. Cada línea lleva la hora.

- `instalar()`: con pythonw no hay consola; stdout/stderr pasan al archivo del día (y a la consola si la hay) y los
  errores no capturados quedan anotados con su traceback.
- `log_error / log_warning / log_info`: para dejar rastro de un error en vez de tragarlo con `except: pass`. Un mismo
  mensaje repetido se anota una vez por minuto (con la cuenta de los que se saltearon), así un error dentro de un bucle
  no llena el disco ni frena la app.
- `ultimas_lineas()` y `escuchar(fn)`: alimentan la consola de logs (Acerca de › Ver registro).
- Los días de más de DIAS_GUARDADOS se borran solos, en un hilo aparte.
"""

import collections
import os
import sys
import threading
import time
import traceback
from typing import Callable, List, Optional

from app.config import DATA_DIR

LOGS_DIR = os.path.join(DATA_DIR, "logs")
GATEWAY_LOG = os.path.join(DATA_DIR, "gateway.log")
DIAS_GUARDADOS = 60
MAX_EN_MEMORIA = 3000          # líneas que la consola puede mostrar al abrirse
SEGUNDOS_SIN_REPETIR = 60.0    # un mismo mensaje de error se anota como mucho una vez por minuto

MESES = ("ENERO", "FEBRERO", "MARZO", "ABRIL", "MAYO", "JUNIO", "JULIO",
         "AGOSTO", "SEPTIEMBRE", "OCTUBRE", "NOVIEMBRE", "DICIEMBRE")

_memoria: collections.deque = collections.deque(maxlen=MAX_EN_MEMORIA)
_oyentes: List[Callable[[str], None]] = []
_lock_oyentes = threading.Lock()
_flujo: Optional["_ArchivoDelDia"] = None
_vistos: dict = {}             # mensaje -> [última vez anotado, salteados desde entonces]
_lock_vistos = threading.Lock()


def ruta_del_dia(t: Optional[float] = None) -> str:
    lt = time.localtime(t)
    return os.path.join(LOGS_DIR, f"{lt.tm_year}", f"{lt.tm_mon:02d}_{MESES[lt.tm_mon - 1]}", f"{lt.tm_mday:02d}.txt")


def ruta_actual() -> str:
    return _flujo.ruta if _flujo is not None else ruta_del_dia()


def _proxima_medianoche(t: float) -> float:
    lt = time.localtime(t)
    return time.mktime((lt.tm_year, lt.tm_mon, lt.tm_mday + 1, 0, 0, 0, 0, 0, -1))


def _a_memoria(linea: str) -> None:
    _memoria.append(linea)
    if _oyentes:
        with _lock_oyentes:
            oyentes = list(_oyentes)
        for fn in oyentes:
            try:
                fn(linea)
            except Exception:   # noqa: BLE001 - un oyente roto (ventana cerrada) no puede cortar el registro
                quitar_oyente(fn)


class _ArchivoDelDia:
    """Flujo de texto para sys.stdout/sys.stderr: escribe en el archivo del día, le pone la hora a cada línea y cambia
    de archivo a la medianoche. Si hay una consola de verdad (python main.py), también escribe ahí."""

    encoding = "utf-8"
    errors = "replace"

    def __init__(self, eco=None):
        self._lock = threading.RLock()
        self._archivo = None
        self._cambio = 0.0
        self._inicio_linea = True
        self._resto = ""          # pedazo de línea que todavía no terminó (para la memoria de la consola)
        self._eco = eco
        self.ruta = ""
        self.al_cambiar_archivo: Optional[Callable] = None
        self._abrir(time.time())

    def _abrir(self, ahora: float) -> None:
        ruta = ruta_del_dia(ahora)
        os.makedirs(os.path.dirname(ruta), exist_ok=True)
        nuevo = open(ruta, "a", encoding="utf-8", errors="replace", buffering=1)
        viejo, self._archivo, self.ruta = self._archivo, nuevo, ruta
        self._cambio = _proxima_medianoche(ahora)
        if self.al_cambiar_archivo:
            self.al_cambiar_archivo(nuevo)
        if viejo is not None:
            viejo.close()

    def write(self, texto) -> int:
        if not texto:
            return 0
        if not isinstance(texto, str):
            texto = str(texto)
        with self._lock:
            ahora = time.time()
            if ahora >= self._cambio:
                try:
                    self._abrir(ahora)
                except OSError:
                    self._cambio = ahora + 60   # disco lleno o sin permiso: se reintenta en un minuto
            hora = time.strftime("%H:%M:%S ", time.localtime(ahora))
            partes = texto.split("\n")
            salida = []
            for i, parte in enumerate(partes):
                if i:
                    salida.append("\n")
                    self._inicio_linea = True
                if parte:
                    if self._inicio_linea:
                        salida.append(hora)
                        self._inicio_linea = False
                    salida.append(parte)
            escrito = "".join(salida)
            try:
                self._archivo.write(escrito)
            except (OSError, ValueError):
                pass   # sin disco no hay dónde anotar que no hay disco
            if self._eco is not None:
                try:
                    self._eco.write(texto)
                except (OSError, ValueError):
                    self._eco = None
            lineas = (self._resto + escrito).split("\n")
            self._resto = lineas.pop()
        for linea in lineas:
            _a_memoria(linea)
        return len(texto)

    def flush(self) -> None:
        with self._lock:
            for f in (self._archivo, self._eco):
                try:
                    if f is not None:
                        f.flush()
                except (OSError, ValueError):
                    pass

    def fileno(self) -> int:
        return self._archivo.fileno()

    def isatty(self) -> bool:
        return False

    def writable(self) -> bool:
        return True

    def reconfigure(self, **_):
        """Algunas librerías llaman sys.stdout.reconfigure(...): el archivo ya es UTF-8."""


def instalar(titulo: str = "Advanced WhatsApp") -> bool:
    """Desvía stdout/stderr al archivo del día y engancha los errores no capturados. Devuelve si pudo."""
    global _flujo
    if _flujo is not None:
        return True
    consola = sys.__stdout__ if (sys.__stdout__ is not None and sys.__stdout__.isatty()) else None
    try:
        _flujo = _ArchivoDelDia(eco=consola)
    except OSError:
        return False
    sys.stdout = _flujo
    sys.stderr = _flujo
    print(f"\n===== {titulo} iniciado {time.strftime('%Y-%m-%d %H:%M:%S')} (pid {os.getpid()}) =====")

    def _gancho(tipo, error, tb):
        if tipo is not None and issubclass(tipo, KeyboardInterrupt):
            return
        print("[ERROR] Error no capturado:\n" + "".join(traceback.format_exception(tipo, error, tb)).rstrip())

    sys.excepthook = _gancho
    threading.excepthook = lambda a: _gancho(a.exc_type, a.exc_value, a.exc_traceback)
    try:
        import faulthandler   # cuelgues duros de Qt/C también dejan rastro, en el archivo del día que corresponda
        faulthandler.enable(_flujo._archivo)
        _flujo.al_cambiar_archivo = lambda archivo: faulthandler.enable(archivo)
    except (ImportError, RuntimeError, ValueError, OSError) as e:
        print(f"[AVISO] faulthandler no disponible: {e}")
    threading.Thread(target=limpiar_viejos, name="logs-limpieza", daemon=True).start()
    return True


def limpiar_viejos(dias: int = DIAS_GUARDADOS, raiz: str = LOGS_DIR) -> int:
    """Borra los archivos de log de hace más de `dias` y las carpetas que quedan vacías. Devuelve cuántos borró."""
    limite = time.time() - dias * 86400
    borrados = 0
    for carpeta, subcarpetas, archivos in os.walk(raiz, topdown=False):
        for nombre in archivos:
            ruta = os.path.join(carpeta, nombre)
            try:
                if os.path.getmtime(ruta) < limite:
                    os.remove(ruta)
                    borrados += 1
            except OSError as e:
                log_warning(f"[Logs] No se pudo borrar {ruta}", e)
        if carpeta != raiz:
            try:
                if not os.listdir(carpeta):
                    os.rmdir(carpeta)
            except OSError:
                pass   # la llenó otro proceso entre medio: queda para la próxima
    return borrados


# ── Anotar errores ────────────────────────────────────────────────────────────

def _anotar(nivel: str, mensaje: str, error: Optional[BaseException], con_traceback: bool) -> None:
    clave = f"{nivel}|{mensaje}|{type(error).__name__ if error else ''}"
    ahora = time.monotonic()
    with _lock_vistos:
        visto = _vistos.get(clave)
        if visto is not None and ahora - visto[0] < SEGUNDOS_SIN_REPETIR:
            visto[1] += 1
            return
        salteados = visto[1] if visto else 0
        _vistos[clave] = [ahora, 0]
        if len(_vistos) > 2000:   # que no crezca sin fin con mensajes que llevan datos distintos cada vez
            _vistos.clear()
    texto = f"[{nivel}] {mensaje}"
    if error is not None:
        texto += f": {type(error).__name__}: {error}"
    if salteados:
        texto += f" (se repitió {salteados} veces más en el último minuto)"
    if con_traceback and error is not None and error.__traceback__ is not None:
        texto += "\n" + "".join(traceback.format_exception(type(error), error, error.__traceback__)).rstrip()
    destino = sys.stderr
    if destino is None:
        return
    try:
        destino.write(texto + "\n")
    except (OSError, ValueError):
        pass   # sin dónde escribir no hay a quién avisar


def log_error(mensaje: str, error: Optional[BaseException] = None, con_traceback: bool = False) -> None:
    _anotar("ERROR", mensaje, error, con_traceback)


def log_warning(mensaje: str, error: Optional[BaseException] = None) -> None:
    _anotar("AVISO", mensaje, error, False)


def log_info(mensaje: str) -> None:
    _anotar("INFO", mensaje, None, False)


# ── Consola de logs ───────────────────────────────────────────────────────────

def ultimas_lineas() -> List[str]:
    return list(_memoria)


def escuchar(fn: Callable[[str], None]) -> None:
    with _lock_oyentes:
        _oyentes.append(fn)


def quitar_oyente(fn: Callable[[str], None]) -> None:
    with _lock_oyentes:
        try:
            _oyentes.remove(fn)
        except ValueError:
            pass   # ya no estaba


def leer_cola(ruta: str, max_bytes: int = 256 * 1024) -> str:
    """Las últimas líneas de un archivo de log (el del gateway, o un día anterior) sin leerlo entero."""
    try:
        with open(ruta, "rb") as f:
            f.seek(0, os.SEEK_END)
            tam = f.tell()
            f.seek(max(0, tam - max_bytes))
            datos = f.read()
    except OSError as e:
        return f"No se pudo leer {ruta}: {e}"
    texto = datos.decode("utf-8", errors="replace")
    if len(datos) >= max_bytes and "\n" in texto:
        texto = texto.split("\n", 1)[1]   # la primera línea quedó cortada
    return texto
