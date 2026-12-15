"""
Advanced WhatsApp - Actualizador (estilo ERIK)
==============================================
Baja la versión nueva y la deja lista mientras la app sigue andando; lo único que corta es el reinicio del final.
Lo usa ui/dialogo_actualizar.py. Sin interfaz: todo se informa por el callback `avisar`.

Es para la app que corre desde la carpeta del proyecto (pythonw main.py, la que instala INSTALAR_DEPENDENCIAS.bat).
La versión empaquetada (Setup .exe) se sigue actualizando con los releases de GitHub: ver app/updater.py.

De dónde sale la versión nueva: GitHub (`main`) con Git. Si la carpeta no vino con Git (se bajó como zip) o la PC
no tiene Git, como ERIK: se baja el zip de `main` y se copia encima solo lo que cambió, guardando lo reemplazado para
volver todo atrás si algo no se puede escribir. El commit instalado así queda en `.commit_instalado`.
No pide usuario ni clave: si hace falta, falla y sigue.

Cómo actualiza, en orden: baja → prepara una copia aparte → instala dependencias si cambiaron → revisa que la copia
arranque (compila, importa todo y chequea el gateway) → recién ahí toca la carpeta de la app. Si algo falla antes,
queda como estaba.

ACTUALIZAR_ADVANCEDWHATSAPP.bat queda para emergencias: si la app no abre, o si hay que reemplazar una librería que la
app tiene en uso (Windows no deja: hay que cerrarla). `abrir_emergencia()` lo abre y espera a que la app se cierre.
"""
import importlib.metadata
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import zipfile
from dataclasses import dataclass
from html import escape
from typing import Callable, Optional

from app.config import APP_VERSION, BASE_DIR

PROJECT_ROOT = BASE_DIR
RAMA = "main"
REMOTA = f"origin/{RAMA}"
REPO_URL = "https://github.com/elulikk/advanced-whatsapp"
ZIP_URL = f"https://codeload.github.com/elulikk/advanced-whatsapp/zip/refs/heads/{RAMA}"
RAW_URL = f"https://raw.githubusercontent.com/elulikk/advanced-whatsapp/{RAMA}"
API_COMMIT_URL = f"https://api.github.com/repos/elulikk/advanced-whatsapp/commits/{RAMA}"
MARCA_COMMIT = ".commit_instalado"     # sin Git: el commit de GitHub que se instaló con el zip
BAT_EMERGENCIA = "ACTUALIZAR_ADVANCEDWHATSAPP.bat"
PARAMETRO_REINICIO = "--esperar-pid="   # main.py espera a que termine ese proceso antes de arrancar

PASOS = ("Bajar la versión nueva", "Preparar las dependencias", "Revisar que arranque", "Instalar")
PASO_BAJAR, PASO_DEPENDENCIAS, PASO_REVISAR, PASO_INSTALAR = range(len(PASOS))
# Hasta dónde llega la barra al terminar cada paso (por mil)
TOPES = (450, 700, 920, 1000)

SEGUNDOS_GIT = 60
SEGUNDOS_BAJAR = 600
SEGUNDOS_PIP = 1800
SEGUNDOS_REVISION = 300

# Lo que se importa en la copia nueva para saber que arranca (sin abrir ventanas ni tocar los datos de la app)
MODULOS_REVISION = ("app.config", "app.db", "app.gateway_manager", "app.webhook_server", "app.updater",
                    "app.actualizador", "app.ui.main_window", "app.ui.settings_view", "app.ui.update_ui",
                    "app.ui.dialogo_actualizar")
CARPETAS_CODIGO = ("app", "main.py")

Avisar = Callable[[int, Optional[float], str], None]


class ErrorActualizacion(RuntimeError):
    """No se pudo actualizar. `emergencia` = conviene seguir con ACTUALIZAR_ADVANCEDWHATSAPP.bat."""

    def __init__(self, mensaje: str, emergencia: bool = False):
        super().__init__(mensaje)
        self.emergencia = emergencia


class Cancelada(Exception):
    """La persona canceló antes de que se tocara la carpeta de la app."""


def _log(texto: str) -> None:
    print(f"[Actualizador] {texto}")


# ─── Commit con el que arrancó la app ─────────────────────────────────────────

def leer_head(raiz: str = PROJECT_ROOT) -> str:
    """Commit de HEAD leyendo los archivos de .git (sin lanzar git: se usa al arrancar y tiene que ser instantáneo)."""
    git_dir = os.path.join(raiz, ".git")
    try:
        with open(os.path.join(git_dir, "HEAD"), encoding="utf-8") as f:
            head = f.read().strip()
        if not head.startswith("ref:"):
            return head
        ref = head[4:].strip()
        try:
            with open(os.path.join(git_dir, *ref.split("/")), encoding="utf-8") as f:
                return f.read().strip()
        except OSError:
            with open(os.path.join(git_dir, "packed-refs"), encoding="utf-8") as f:
                for linea in f:
                    partes = linea.split()
                    if len(partes) == 2 and partes[1] == ref:
                        return partes[0]
    except OSError:
        pass
    return ""


def leer_marca(raiz: str = PROJECT_ROOT) -> str:
    """Sin Git: el commit que se instaló con el zip (o "" si nunca se actualizó así)."""
    try:
        with open(os.path.join(raiz, MARCA_COMMIT), encoding="utf-8") as f:
            return f.read().strip()
    except OSError:
        return ""


COMMIT_AL_ARRANCAR = leer_head()
MARCA_AL_ARRANCAR = leer_marca()


@dataclass(frozen=True)
class Estado:
    """Resultado de buscar: qué hay instalado, qué hay publicado y qué trae."""
    instalada: str = APP_VERSION
    nueva: str = ""
    hay_nueva: bool = False
    falta_reiniciar: bool = False   # la carpeta ya tiene otra versión que la que está corriendo
    origen: str = ""                # «github» o "" si no se pudo consultar
    novedades: tuple = ()           # ((título, (punto, ...)), ...) que agrega el CHANGELOG nuevo
    cambios: tuple = ()             # títulos de los commits que faltan
    error: str = ""

    # Lo que usan el aviso de arriba y la notificación (mismos nombres que updater.UpdateInfo)
    @property
    def version(self) -> str:
        if self.nueva and tupla_version(self.nueva) > tupla_version(self.instalada):
            return self.nueva
        n = len(self.cambios)
        if self.hay_nueva and n:
            return f"{self.instalada} + {n} cambio{'s' if n != 1 else ''}"
        return self.nueva or self.instalada

    @property
    def notes(self) -> str:
        partes = [f"{t}\n" + "\n".join(f"- {_sin_markdown(p)}" for p in puntos) for t, puntos in self.novedades]
        if self.cambios:
            partes.append("Cambios\n" + "\n".join(f"- {c}" for c in self.cambios))
        return "\n\n".join(partes)

    page_url = f"{REPO_URL}/commits/{RAMA}"


@dataclass(frozen=True)
class Resultado:
    version: str
    origen: str
    guardo_cambios: bool = False    # había archivos cambiados a mano y quedaron en `git stash`


def tupla_version(texto: str) -> tuple:
    return tuple(int(n) for n in re.findall(r"\d+", texto or ""))


# ─── Versiones y novedades ────────────────────────────────────────────────────

def leer_version(codigo_config: str) -> str:
    """APP_VERSION dentro del texto de app/config.py."""
    m = re.search(r'^APP_VERSION\s*=\s*["\']([^"\']+)["\']', codigo_config or "", re.M)
    return m.group(1) if m else ""


def version_en_carpeta(raiz: str = PROJECT_ROOT) -> str:
    try:
        with open(os.path.join(raiz, "app", "config.py"), encoding="utf-8") as f:
            return leer_version(f.read())
    except OSError as e:
        _log(f"No se pudo leer la versión de {raiz}: {e}")
        return ""


def novedades_desde(changelog_nuevo: str, changelog_instalado: str) -> tuple:
    """Puntos del CHANGELOG.md nuevo que no están en el instalado, agrupados por su título."""
    vistos = {ln.strip() for ln in (changelog_instalado or "").splitlines() if ln.strip()}
    grupos: dict = {}
    seccion = sub = ""
    punto: list = []

    def cerrar():
        if punto and punto[0] not in vistos:
            titulo = " · ".join(t for t in (seccion if seccion.lower() != "sin publicar" else "", sub) if t)
            grupos.setdefault(titulo or "Novedades", []).append(" ".join(p.strip() for p in punto)[2:])
        punto.clear()

    for linea in (changelog_nuevo or "").splitlines():
        limpia = linea.strip()
        if linea.startswith("## ") or linea.startswith("### "):
            cerrar()
            if linea.startswith("## "):
                seccion, sub = limpia[3:].strip(), ""
            else:
                sub = limpia[4:].strip()
        elif linea.startswith("- "):
            cerrar()
            punto.append(limpia)
        elif punto and limpia and linea[:1].isspace():
            punto.append(limpia)   # el punto sigue en la línea de abajo
        else:
            cerrar()
    cerrar()
    return tuple((t, tuple(p)) for t, p in grupos.items())


def _sin_markdown(texto: str) -> str:
    return re.sub(r"\*\*(.+?)\*\*|`([^`]+)`", lambda m: m.group(1) or m.group(2), texto)


def markdown_a_html(texto: str) -> str:
    """Negritas y `código` del CHANGELOG para mostrarlos en la ventana."""
    html = escape(texto)
    html = re.sub(r"\*\*(.+?)\*\*", r"<b>\1</b>", html)
    return re.sub(r"`([^`]+)`", r"<code>\1</code>", html)


# ─── Procesos ─────────────────────────────────────────────────────────────────

def _sin_ventana() -> dict:
    return {"creationflags": subprocess.CREATE_NO_WINDOW} if os.name == "nt" else {}


def python_de_consola() -> str:
    """El python.exe junto al pythonw.exe que corre la app (pip escribe en la salida)."""
    exe = sys.executable or "python"
    candidato = os.path.join(os.path.dirname(exe), "python.exe")
    return candidato if os.path.isfile(candidato) else exe


def ruta_git() -> Optional[str]:
    encontrado = shutil.which("git")
    if encontrado:
        return encontrado
    candidato = os.path.join(os.environ.get("ProgramFiles", r"C:\Program Files"), "Git", "cmd", "git.exe")
    return candidato if os.path.isfile(candidato) else None


def ruta_node() -> Optional[str]:
    encontrado = shutil.which("node")
    if encontrado:
        return encontrado
    candidato = os.path.join(os.environ.get("ProgramFiles", r"C:\Program Files"), "nodejs", "node.exe")
    return candidato if os.path.isfile(candidato) else None


def _entorno_git() -> dict:
    # Sin esto Git podría abrir una ventana pidiendo la cuenta; y el progreso se lee en inglés
    return {**os.environ, "GIT_TERMINAL_PROMPT": "0", "GCM_INTERACTIVE": "Never", "LC_ALL": "C"}


def correr_con_lineas(comando: list, al_leer: Callable[[str], None], cancelar: threading.Event,
                      timeout: float, cwd: Optional[str] = None, env: Optional[dict] = None) -> tuple:
    """Corre un comando y entrega cada línea (también las que se reescriben con \\r). Devuelve (código, salida)."""
    proceso = subprocess.Popen(comando, cwd=cwd, env=env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                               stderr=subprocess.STDOUT, **_sin_ventana())
    lineas: list = []

    def leer():
        resto = b""
        while True:
            bloque = proceso.stdout.read1(4096)
            if not bloque:
                break
            partes = re.split(rb"[\r\n]+", resto + bloque)
            resto = partes.pop()
            for parte in partes:
                _una(parte)
        _una(resto)

    def _una(parte: bytes):
        texto = parte.decode("utf-8", errors="replace").strip()
        if texto:
            lineas.append(texto)
            al_leer(texto)

    lector = threading.Thread(target=leer, daemon=True, name="advancedwhatsapp-actualizador-lector")
    lector.start()
    limite = time.monotonic() + timeout
    while proceso.poll() is None:
        if cancelar.is_set() or time.monotonic() > limite:
            proceso.kill()
            proceso.wait(10)
            if cancelar.is_set():
                raise Cancelada()
            raise ErrorActualizacion(f"«{os.path.basename(comando[0])}» tardó demasiado y se cortó.")
        time.sleep(0.05)
    lector.join(5)
    return proceso.returncode, "\n".join(lineas[-60:])


class Actualizador:
    """Busca y aplica versiones en `raiz`. La interfaz usa uno por búsqueda; las pruebas, uno sobre una carpeta aparte."""

    def __init__(self, raiz: str = PROJECT_ROOT, instalada: str = APP_VERSION, commit_abierto: Optional[str] = None):
        self.raiz = raiz
        self.instalada = instalada
        # Commit con el que arrancó la app que está abierta (para saber si ya se bajó algo y falta reiniciar)
        self.commit_abierto = COMMIT_AL_ARRANCAR if commit_abierto is None else commit_abierto
        self.cancelar = threading.Event()

    # ─── Git ──────────────────────────────────────────────────────────────────

    def _git(self, *args: str, timeout: float = SEGUNDOS_GIT) -> subprocess.CompletedProcess:
        git = ruta_git()
        if not git:
            raise ErrorActualizacion("No hay Git en esta PC.")
        try:
            return subprocess.run([git, "-C", self.raiz, *args], capture_output=True, text=True, encoding="utf-8",
                                  errors="replace", timeout=timeout, env=_entorno_git(), stdin=subprocess.DEVNULL,
                                  **_sin_ventana())
        except (OSError, subprocess.SubprocessError) as e:
            raise ErrorActualizacion(f"Git no respondió: {e}") from e

    def _git_ok(self, *args: str) -> bool:
        return self._git(*args).returncode == 0

    def tiene_git(self) -> bool:
        return os.path.exists(os.path.join(self.raiz, ".git")) and ruta_git() is not None

    def _traer_de_github(self, avisar: Optional[Avisar] = None) -> None:
        def al_leer(linea: str):
            m = re.search(r"(Receiving|Resolving)\D*(\d+)%", linea)
            if m and avisar:
                base, tramo = (0.0, 0.7) if m.group(1) == "Receiving" else (0.7, 0.2)
                avisar(PASO_BAJAR, base + tramo * int(m.group(2)) / 100, linea)
        # Con el destino explícito la referencia queda en origin/main aunque otro `git fetch` corra a la vez
        codigo, salida = correr_con_lineas(
            [ruta_git(), "-C", self.raiz, "fetch", "--progress", "--no-tags", "origin",
             f"+refs/heads/{RAMA}:refs/remotes/{REMOTA}"],
            al_leer, self.cancelar, SEGUNDOS_BAJAR, env=_entorno_git())
        if codigo != 0:
            detalle = salida.splitlines()[-1] if salida else f"código {codigo}"
            raise ErrorActualizacion(f"No se pudo conectar con GitHub: {detalle}")

    def _al_dia_con_github(self) -> bool:
        return self._git_ok("merge-base", "--is-ancestor", REMOTA, "HEAD")

    def _con_commits_propios(self) -> bool:
        return not self._git_ok("merge-base", "--is-ancestor", "HEAD", REMOTA)

    def _archivo(self, ref: str, ruta: str) -> str:
        r = self._git("show", f"{ref}:{ruta}")
        return r.stdout if r.returncode == 0 else ""

    def _head(self) -> str:
        r = self._git("rev-parse", "HEAD")
        return r.stdout.strip() if r.returncode == 0 else ""

    # ─── Buscar ───────────────────────────────────────────────────────────────

    def buscar(self) -> Estado:
        """Consulta si hay una versión nueva. Nunca lanza: los problemas van en `error`."""
        self.cancelar.clear()
        en_carpeta = version_en_carpeta(self.raiz)
        if not self.tiene_git():
            return self._buscar_sin_git(en_carpeta)
        try:
            falta = bool(self.commit_abierto) and self._head() != self.commit_abierto
            self._traer_de_github()
            if self._al_dia_con_github():
                return Estado(self.instalada, en_carpeta, False, falta, "github")
            if self._con_commits_propios():
                raise ErrorActualizacion("Esta carpeta tiene commits propios que no están en GitHub: no se pisan. "
                                         "Subilos (o traé los de main) y volvé a probar.")
            nueva = leer_version(self._archivo(REMOTA, "app/config.py"))
            cambios = self._git("log", "--no-merges", "--format=%s", "-n", "40", f"HEAD..{REMOTA}").stdout
            return Estado(self.instalada, nueva, True, False, "github",
                          novedades_desde(self._archivo(REMOTA, "CHANGELOG.md"), self._archivo("HEAD", "CHANGELOG.md")),
                          tuple(c.strip() for c in cambios.splitlines() if c.strip()))
        except (ErrorActualizacion, Cancelada) as e:
            return Estado(self.instalada, en_carpeta, False, False, error=str(e) or "Se canceló la búsqueda.")

    # ─── Actualizar ───────────────────────────────────────────────────────────

    def actualizar(self, avisar: Avisar) -> Resultado:
        """Deja la versión nueva en la carpeta. Lanza ErrorActualizacion o Cancelada; la app no se reinicia acá."""
        self.cancelar.clear()
        if not self.tiene_git():
            return self._actualizar_sin_git(avisar)
        trabajo = tempfile.mkdtemp(prefix="advancedwhatsapp_actualizar_")
        copia = os.path.join(trabajo, "copia")
        zip_nuevo = os.path.join(trabajo, "advancedwhatsapp.zip")
        try:
            avisar(PASO_BAJAR, 0.0, "Conectando…")
            self._traer_de_github(avisar)
            if self._con_commits_propios():
                raise ErrorActualizacion("Esta carpeta tiene commits propios que no están en GitHub: no se pisan.")
            destino = self._git("rev-parse", REMOTA).stdout.strip()
            r = self._git("archive", "--format=zip", "-o", zip_nuevo, destino, timeout=SEGUNDOS_BAJAR)
            if r.returncode != 0:
                raise ErrorActualizacion(f"Git no pudo preparar la copia: {r.stderr.strip()[-300:]}")
            self._descomprimir(zip_nuevo, copia)
            version = version_en_carpeta(copia)
            if not version or not os.path.isfile(os.path.join(copia, "main.py")):
                raise ErrorActualizacion("La copia bajada está incompleta.")
            avisar(PASO_BAJAR, 1.0, f"Advanced WhatsApp {version} bajada")

            instalo = self._dependencias(copia, avisar)
            self._revisar(copia, avisar, instalo)

            self._seguir()
            avisar(PASO_INSTALAR, None, "Copiando los archivos…")
            guardo = self._aplicar_git(destino)
            if self._head() != destino:
                raise ErrorActualizacion("La carpeta no quedó en la versión nueva.", emergencia=True)
            avisar(PASO_INSTALAR, 1.0, f"Advanced WhatsApp {version} instalada")
            _log(f"Advanced WhatsApp {self.instalada} a {version} ({destino[:8]}).")
            return Resultado(version, "github", guardo)
        except (ErrorActualizacion, Cancelada):
            raise
        except Exception as e:
            _log(f"Error inesperado: {e}")
            raise ErrorActualizacion(f"Error inesperado: {e}", emergencia=True) from e
        finally:
            shutil.rmtree(trabajo, ignore_errors=True)

    def _seguir(self):
        if self.cancelar.is_set():
            raise Cancelada()

    # ─── Sin Git: el zip de GitHub ────────────────────────────────────────────

    @staticmethod
    def _http_texto(url: str) -> str:
        import requests
        try:
            r = requests.get(url, timeout=20, headers={"User-Agent": "AdvancedWhatsapp-actualizador"})
        except requests.RequestException as e:
            raise ErrorActualizacion(f"No se pudo conectar con GitHub: {e}") from e
        if r.status_code != 200:
            raise ErrorActualizacion(f"GitHub respondió {r.status_code} al pedir {url.rsplit('/', 1)[-1]}")
        return r.text

    def _commit_de_github(self) -> str:
        """El último commit de main según la API de GitHub ("" si no responde: se compara solo la versión)."""
        try:
            return json.loads(self._http_texto(API_COMMIT_URL)).get("sha", "")
        except (ErrorActualizacion, ValueError) as e:
            _log(f"No se pudo leer el último commit de GitHub: {e}")
            return ""

    def _buscar_sin_git(self, en_carpeta: str) -> Estado:
        try:
            nueva = leer_version(self._http_texto(f"{RAW_URL}/app/config.py"))
            if not nueva:
                raise ErrorActualizacion("GitHub no devolvió la versión publicada.")
            marca = leer_marca(self.raiz)
            falta = (tupla_version(en_carpeta) != tupla_version(self.instalada)) or (
                self.raiz == PROJECT_ROOT and marca != MARCA_AL_ARRANCAR)
            sha = self._commit_de_github() if marca else ""
            hay = tupla_version(nueva) > tupla_version(en_carpeta) or bool(marca and sha and sha != marca)
            if not hay:
                return Estado(self.instalada, en_carpeta, False, falta, "github-zip")
            try:
                with open(os.path.join(self.raiz, "CHANGELOG.md"), encoding="utf-8") as f:
                    changelog_actual = f.read()
            except OSError:
                changelog_actual = ""
            return Estado(self.instalada, nueva, True, False, "github-zip",
                          novedades_desde(self._http_texto(f"{RAW_URL}/CHANGELOG.md"), changelog_actual))
        except (ErrorActualizacion, Cancelada) as e:
            return Estado(self.instalada, en_carpeta, False, False, error=str(e) or "Se canceló la búsqueda.")

    def _bajar_zip(self, destino: str, avisar: Avisar) -> None:
        import requests
        try:
            with requests.get(ZIP_URL, stream=True, timeout=30,
                              headers={"User-Agent": "AdvancedWhatsapp-actualizador"}) as r:
                if r.status_code != 200:
                    raise ErrorActualizacion(f"GitHub respondió {r.status_code} al bajar la versión nueva.")
                total = int(r.headers.get("Content-Length") or 0)
                hecho = 0
                with open(destino, "wb") as f:
                    for pedazo in r.iter_content(256 * 1024):
                        self._seguir()
                        f.write(pedazo)
                        hecho += len(pedazo)
                        avisar(PASO_BAJAR, min(0.95, hecho / total) if total else None,
                               f"Bajando… {hecho / 1_048_576:.1f} MB")
        except requests.RequestException as e:
            raise ErrorActualizacion(f"No se pudo bajar la versión nueva de GitHub: {e}") from e

    def _actualizar_sin_git(self, avisar: Avisar) -> Resultado:
        trabajo = tempfile.mkdtemp(prefix="advancedwhatsapp_actualizar_")
        zip_nuevo = os.path.join(trabajo, "advancedwhatsapp.zip")
        extraido = os.path.join(trabajo, "extraido")
        try:
            avisar(PASO_BAJAR, 0.0, "Conectando con GitHub…")
            self._bajar_zip(zip_nuevo, avisar)
            try:
                with zipfile.ZipFile(zip_nuevo) as zf:
                    sha = (zf.comment or b"").decode("ascii", "ignore").strip()   # GitHub deja el commit acá
            except (OSError, zipfile.BadZipFile) as e:
                raise ErrorActualizacion(f"No se pudo abrir lo que se bajó: {e}") from e
            self._descomprimir(zip_nuevo, extraido)
            raices = [os.path.join(extraido, d) for d in os.listdir(extraido)]
            copia = raices[0] if len(raices) == 1 and os.path.isdir(raices[0]) else extraido
            version = version_en_carpeta(copia)
            if not version or not os.path.isfile(os.path.join(copia, "main.py")):
                raise ErrorActualizacion("La copia bajada está incompleta.")
            avisar(PASO_BAJAR, 1.0, f"Advanced WhatsApp {version} bajada")

            instalo = self._dependencias(copia, avisar)
            self._revisar(copia, avisar, instalo)

            self._seguir()
            avisar(PASO_INSTALAR, None, "Copiando los archivos que cambiaron…")
            cambiados = self._aplicar_copia(copia, trabajo)
            if sha:
                try:
                    with open(os.path.join(self.raiz, MARCA_COMMIT), "w", encoding="utf-8") as f:
                        f.write(sha)
                except OSError as e:
                    _log(f"No se pudo guardar el commit instalado: {e}")
            avisar(PASO_INSTALAR, 1.0, f"Advanced WhatsApp {version} instalada ({cambiados} archivos)")
            _log(f"Advanced WhatsApp {self.instalada} a {version} sin Git ({sha[:8] or 'commit desconocido'}).")
            return Resultado(version, "github-zip")
        except (ErrorActualizacion, Cancelada):
            raise
        except Exception as e:
            _log(f"Error inesperado: {e}")
            raise ErrorActualizacion(f"Error inesperado: {e}", emergencia=True) from e
        finally:
            shutil.rmtree(trabajo, ignore_errors=True)

    def _aplicar_copia(self, copia: str, trabajo: str) -> int:
        """Copia encima solo lo que cambió; si algo no se puede escribir, vuelve todo atrás. Devuelve cuántos copió."""
        respaldo = os.path.join(trabajo, "respaldo")
        hechos: list = []
        try:
            for relativo in _archivos_de(copia):
                origen, destino = os.path.join(copia, relativo), os.path.join(self.raiz, relativo)
                if os.path.isfile(destino):
                    if _iguales(origen, destino):
                        continue
                    guardado = os.path.join(respaldo, relativo)
                    os.makedirs(os.path.dirname(guardado), exist_ok=True)
                    shutil.copy2(destino, guardado)
                os.makedirs(os.path.dirname(destino), exist_ok=True)
                hechos.append(relativo)
                shutil.copyfile(origen, destino)
        except OSError as e:
            self._volver_atras(hechos, respaldo)
            raise ErrorActualizacion(f"No se pudo escribir en la carpeta de Advanced WhatsApp: {e}. "
                                     "Quedó como estaba.", emergencia=True) from e
        return len(hechos)

    def _volver_atras(self, hechos: list, respaldo: str) -> None:
        for relativo in hechos:
            destino, guardado = os.path.join(self.raiz, relativo), os.path.join(respaldo, relativo)
            try:
                if os.path.isfile(guardado):
                    shutil.copy2(guardado, destino)
                elif os.path.isfile(destino):
                    os.remove(destino)
            except OSError as e:
                _log(f"No se pudo volver atrás {relativo}: {e}")

    def _descomprimir(self, archivo: str, destino: str) -> None:
        try:
            with zipfile.ZipFile(archivo) as zf:
                zf.extractall(destino)
        except (OSError, zipfile.BadZipFile) as e:
            raise ErrorActualizacion(f"No se pudo abrir lo que se bajó: {e}") from e
        self._seguir()

    # ─── Dependencias ─────────────────────────────────────────────────────────

    @staticmethod
    def _lineas_requirements(raiz: str) -> list:
        try:
            with open(os.path.join(raiz, "requirements.txt"), encoding="utf-8") as f:
                return [ln.strip() for ln in f if ln.strip() and not ln.strip().startswith("#")]
        except OSError:
            return []

    def _dependencias(self, copia: str, avisar: Avisar) -> bool:
        """Instala lo que pida requirements.txt solo si cambió. Devuelve si instaló."""
        self._seguir()
        if self._lineas_requirements(copia) == self._lineas_requirements(self.raiz):
            avisar(PASO_DEPENDENCIAS, 1.0, "Sin cambios")
            return False
        self._instalar_dependencias(copia, avisar)
        return True

    def _instalar_dependencias(self, copia: str, avisar: Avisar) -> None:
        requisitos = os.path.join(copia, "requirements.txt")
        avisar(PASO_DEPENDENCIAS, None, "Viendo qué hace falta instalar…")
        informe = os.path.join(copia, "pip_informe.json")
        comun = [python_de_consola(), "-m", "pip", "install", "--disable-pip-version-check", "--no-input"]
        codigo, salida = correr_con_lineas(
            comun + ["--dry-run", "--report", informe, "-r", requisitos],
            lambda ln: avisar(PASO_DEPENDENCIAS, None, ln[:120]), self.cancelar, SEGUNDOS_PIP, cwd=copia)
        if codigo != 0:
            raise ErrorActualizacion(f"pip no pudo resolver las dependencias:\n{salida[-600:]}", emergencia=True)
        with open(informe, encoding="utf-8") as f:
            faltan = [(i["metadata"]["name"], i["metadata"]["version"]) for i in json.load(f).get("install", [])]
        if not faltan:
            avisar(PASO_DEPENDENCIAS, 1.0, "Ya estaba todo instalado")
            return
        en_uso = [nombre for nombre, _ in faltan if _version_instalada(nombre)]
        if en_uso:
            # Windows no deja reemplazar librerías cargadas: pip quedaría a medias
            raise ErrorActualizacion("Hay que reemplazar librerías que Advanced WhatsApp está usando "
                                     f"({', '.join(en_uso)}): se hace con la app cerrada.", emergencia=True)
        hechas = [0]

        def al_leer(linea: str):
            if re.match(r"(Collecting|Downloading|Using cached)\b", linea):
                hechas[0] += 1
            avisar(PASO_DEPENDENCIAS, min(0.95, hechas[0] / (2 * len(faltan) + 1)), linea[:120])
        codigo, salida = correr_con_lineas(comun + ["-r", requisitos], al_leer, self.cancelar, SEGUNDOS_PIP, cwd=copia)
        if codigo != 0:
            raise ErrorActualizacion(f"No se pudieron instalar las dependencias:\n{salida[-600:]}", emergencia=True)
        avisar(PASO_DEPENDENCIAS, 1.0, "Instaladas: " + ", ".join(n for n, _ in faltan))

    # ─── Revisión ─────────────────────────────────────────────────────────────

    def _revisar(self, copia: str, avisar: Avisar, instalo: bool) -> None:
        """Compila e importa la versión nueva en otro proceso y chequea el gateway: si no arranca, no se instala."""
        self._seguir()
        avisar(PASO_REVISAR, None, "Probando la versión nueva…")
        codigo, salida = self._probar_arranque(copia)
        if codigo != 0 and not instalo and "ModuleNotFoundError" in salida:
            self._instalar_dependencias(copia, avisar)
            codigo, salida = self._probar_arranque(copia)
        if codigo == 0:
            avisar(PASO_REVISAR, 0.8, "Revisando el gateway…")
            codigo, salida = self._probar_gateway(copia)
        if codigo != 0:
            _log(f"La versión nueva no arranca:\n{salida}")
            ultima = salida.splitlines()[-1] if salida else f"código {codigo}"
            raise ErrorActualizacion("La versión nueva no arranca en esta PC, así que no se instaló. "
                                     f"Advanced WhatsApp sigue como estaba.\n{ultima}")
        avisar(PASO_REVISAR, 1.0, "Arranca bien")

    def _probar_arranque(self, copia: str) -> tuple:
        carpetas = [c for c in CARPETAS_CODIGO if os.path.exists(os.path.join(copia, c))]
        modulos = [m for m in MODULOS_REVISION if _existe_modulo(copia, m)]
        programa = ("import compileall, importlib, os, sys\n"
                    "sys.path.insert(0, os.getcwd())\n"
                    f"for c in {carpetas!r}:\n"
                    "    ok = compileall.compile_dir(c, quiet=1) if os.path.isdir(c) else compileall.compile_file(c, quiet=1)\n"
                    "    if not ok: sys.exit('no compila: ' + c)\n"
                    f"for m in {modulos!r}:\n"
                    "    importlib.import_module(m)\n"
                    # Sin esperar hilos que algún módulo haya dejado corriendo
                    "sys.stdout.flush(); os._exit(0)\n")
        # Los datos van a una carpeta de prueba (~ apunta ahí): no se toca ~/.magsapp
        datos = os.path.join(copia, "_datos_revision")
        os.makedirs(datos, exist_ok=True)
        env = {**os.environ, "USERPROFILE": datos, "HOME": datos, "QT_QPA_PLATFORM": "offscreen",
               "PYTHONIOENCODING": "utf-8", "PYTHONDONTWRITEBYTECODE": "1"}
        env.pop("PYTHONPATH", None)
        return correr_con_lineas([python_de_consola(), "-c", programa], lambda _ln: None, self.cancelar,
                                 SEGUNDOS_REVISION, cwd=copia, env=env)

    def _probar_gateway(self, copia: str) -> tuple:
        """`node --check` del gateway nuevo (lo arranca la app nueva al abrir)."""
        server = os.path.join(copia, "gateway", "server.js")
        node = ruta_node()
        if not (node and os.path.isfile(server)):
            return 0, ""
        return correr_con_lineas([node, "--check", server], lambda _ln: None, self.cancelar, SEGUNDOS_GIT, cwd=copia)

    # ─── Instalar ─────────────────────────────────────────────────────────────

    def _aplicar_git(self, destino: str) -> bool:
        """Avanza la carpeta a `destino` (origin/main). Devuelve si tuvo que guardar cambios hechos a mano."""
        # Para Git un archivo borrado es un cambio local: se repone antes
        borrados = [a for a in self._git("ls-files", "-z", "-d").stdout.split("\0") if a]
        if borrados:
            self._git("checkout", "--", *borrados)
        r = self._git("merge", "--ff-only", destino)
        if r.returncode == 0:
            return False
        detalle = (r.stderr or r.stdout).strip()[-400:]
        rama = self._git("rev-parse", "--abbrev-ref", "HEAD").stdout.strip()
        if rama != RAMA:
            # Rama de trabajo (la PC donde se programa): no se toca lo que esté sin commitear
            raise ErrorActualizacion(f"Hay archivos cambiados sin commitear en la rama «{rama}» y no se pisan.\n{detalle}")
        if self._con_commits_propios():
            raise ErrorActualizacion(f"Esta carpeta tiene commits propios que no están en GitHub.\n{detalle}")
        # Archivos cambiados a mano: se guardan aparte, como hace ACTUALIZAR_ADVANCEDWHATSAPP.bat
        r = self._git("-c", "user.name=Advanced WhatsApp", "-c", "user.email=advancedwhatsapp@localhost", "stash",
                      "push", "-u", "-m", f"Advanced WhatsApp: cambios locales antes de actualizar desde {self.instalada}")
        if r.returncode != 0:
            raise ErrorActualizacion(f"No se pudieron guardar los archivos cambiados a mano: {r.stderr.strip()[-300:]}",
                                     emergencia=True)
        r = self._git("reset", "--hard", destino)
        if r.returncode != 0:
            raise ErrorActualizacion(f"Git no pudo instalar la versión nueva: {r.stderr.strip()[-300:]}", emergencia=True)
        _log("Había archivos cambiados a mano: quedaron guardados con git stash.")
        return True


# ─── Auxiliares ───────────────────────────────────────────────────────────────

def _version_instalada(paquete: str) -> str:
    try:
        return importlib.metadata.version(paquete)
    except importlib.metadata.PackageNotFoundError:
        return ""


def _archivos_de(carpeta: str):
    """Los archivos de la versión bajada, sin lo que dejó la revisión (bytecode, datos de prueba, informe de pip)."""
    for actual, subcarpetas, archivos in os.walk(carpeta):
        subcarpetas[:] = [s for s in subcarpetas if s not in ("__pycache__", "_datos_revision", ".git", "node_modules")]
        for nombre in archivos:
            if nombre != "pip_informe.json":
                yield os.path.relpath(os.path.join(actual, nombre), carpeta)


def _iguales(a: str, b: str) -> bool:
    if os.path.getsize(a) != os.path.getsize(b):
        return False
    with open(a, "rb") as fa, open(b, "rb") as fb:
        return fa.read() == fb.read()


def _existe_modulo(raiz: str, modulo: str) -> bool:
    base = os.path.join(raiz, *modulo.split("."))
    return os.path.isfile(base + ".py") or os.path.isfile(os.path.join(base, "__init__.py"))


# ─── Reinicio y emergencia ────────────────────────────────────────────────────

def lanzar_reinicio(raiz: str = PROJECT_ROOT) -> None:
    """Abre la app nueva, que espera a que esta termine antes de arrancar (main.py, --esperar-pid)."""
    from app.windows_integration import pythonw_executable
    subprocess.Popen([pythonw_executable(), os.path.join(raiz, "main.py"), f"{PARAMETRO_REINICIO}{os.getpid()}"],
                     cwd=raiz, close_fds=True, **_sin_ventana())


def abrir_emergencia(raiz: str = PROJECT_ROOT) -> None:
    """Abre ACTUALIZAR_ADVANCEDWHATSAPP.bat en su ventana; con /esperar aguarda a que esta app se cierre."""
    ruta = os.path.join(raiz, BAT_EMERGENCIA)
    if not os.path.isfile(ruta):
        raise ErrorActualizacion(f"Falta {BAT_EMERGENCIA} en {raiz}.")
    _log("Se abre el actualizador de emergencia.")
    subprocess.Popen(["cmd", "/c", ruta, "/esperar"], cwd=raiz,
                     creationflags=getattr(subprocess, "CREATE_NEW_CONSOLE", 0))


def salir_aunque_quede_algo(segundos: float = 25.0) -> None:
    """Si el cierre se traba (un hilo, el gateway), el proceso termina igual y la app nueva puede abrir."""
    def forzar():
        _log("El cierre tardó demasiado: se termina el proceso.")
        os._exit(0)
    reloj = threading.Timer(segundos, forzar)
    reloj.daemon = True
    reloj.start()
