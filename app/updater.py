"""
Advanced WhatsApp - Actualizaciones automáticas
===============================================
Busca versiones nuevas en GitHub Releases, baja el instalador y lo lanza en silencio.

Convención de publicación (la usa tools/publicar_release.py):
  - Un release por plataforma, con tag propio: ``pc-v1.1.0`` (PC) y ``android-v0.5.0`` (Android).
  - PC:      asset ``AdvancedWhatsapp-Setup-<versión>.exe`` (+ opcional ``AdvancedWhatsapp-Setup-<versión>.exe.sha256``).
  - Android: asset ``AdvancedWhatsapp-Android-<versión>.apk`` (+ opcional ``.apk.sha256``).
Si corre desde la carpeta del proyecto (sin empaquetar) se actualiza con git, como ERIK: ver «Modo código fuente».
Esta parte no usa Qt: es la lógica pura (comparar versiones, elegir asset, parsear la respuesta, bajar y verificar).
"""

import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import urllib.error
import urllib.request
from dataclasses import dataclass
from typing import Callable, List, Optional, Tuple

DEFAULT_REPO = "elulikk/advanced-whatsapp"
TAG_PREFIX = "pc-v"
ASSET_RE = re.compile(r"^AdvancedWhatsapp-Setup-(\d+\.\d+\.\d+(?:[-+][0-9A-Za-z.\-+]*)?)\.exe$")
CHECK_INTERVAL_S = 3 * 3600      # cada 3 h, como ERIK
STARTUP_DELAY_MS = 20000

# Silencioso: sin ventanas ni mensajes, sin reiniciar Windows. El [Run] del .iss reabre la app al terminar.
INSTALLER_ARGS = ["/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART"]


class UpdateError(Exception):
    """Error con mensaje listo para mostrar al usuario."""


@dataclass
class UpdateInfo:
    version: str
    tag: str
    notes: str
    page_url: str
    asset_name: str
    asset_url: str
    asset_size: int
    sha256_url: str = ""


def parse_version(text: str) -> Optional[Tuple[int, int, int, tuple]]:
    """'pc-v1.2.3' o 'v1.2.3-beta.1' -> tupla comparable. Sin pre-release gana sobre cualquier pre-release."""
    if not text:
        return None
    m = re.search(r"(\d+)\.(\d+)(?:\.(\d+))?(?:-([0-9A-Za-z.\-]+))?", str(text))
    if not m:
        return None
    pre = m.group(4)
    if pre:
        parts = tuple((0, int(p), "") if p.isdigit() else (1, 0, p) for p in pre.split("."))
    else:
        parts = ((2, 0, ""),)
    return int(m.group(1)), int(m.group(2)), int(m.group(3) or 0), parts


def is_newer(candidate: str, current: str) -> bool:
    a, b = parse_version(candidate), parse_version(current)
    if a is None or b is None:
        return False
    return a > b


def pick_asset(assets: List[dict], pattern=ASSET_RE) -> Tuple[Optional[dict], Optional[dict]]:
    """Devuelve (asset del instalador, asset .sha256 o None) buscando por nombre."""
    main = next((a for a in assets if pattern.match(str(a.get("name", "")))), None)
    if not main:
        return None, None
    want = main["name"].lower() + ".sha256"
    sha = next((a for a in assets if str(a.get("name", "")).lower() == want), None)
    return main, sha


def select_release(releases: List[dict], current: str, prefix: str = TAG_PREFIX,
                   pattern=ASSET_RE) -> Optional[UpdateInfo]:
    """
    De la lista de releases de GitHub elige la versión más nueva (tag que empieza con `prefix` y con el asset
    esperado) y la devuelve solo si es mayor que `current`. Ignora borradores y pre-releases.
    """
    best: Optional[UpdateInfo] = None
    for rel in releases or []:
        if not isinstance(rel, dict) or rel.get("draft") or rel.get("prerelease"):
            continue
        tag = str(rel.get("tag_name", ""))
        if prefix and not tag.startswith(prefix):
            continue
        main, sha = pick_asset(rel.get("assets") or [], pattern)
        if not main or not main.get("browser_download_url"):
            continue
        version = pattern.match(main["name"]).group(1)
        if parse_version(version) is None:
            continue
        if best is None or is_newer(version, best.version):
            best = UpdateInfo(
                version=version, tag=tag, notes=str(rel.get("body") or "").strip(),
                page_url=str(rel.get("html_url") or ""), asset_name=main["name"],
                asset_url=main["browser_download_url"], asset_size=int(main.get("size") or 0),
                sha256_url=(sha or {}).get("browser_download_url", ""))
    if best and is_newer(best.version, current):
        return best
    return None


def parse_sha256(text: str) -> str:
    """Primer hash de 64 caracteres hex de un .sha256 (con o sin nombre de archivo al lado)."""
    m = re.search(r"\b([0-9a-fA-F]{64})\b", text or "")
    return m.group(1).lower() if m else ""


def normalize_repo(repo: str) -> str:
    """Acepta 'dueño/repo' o la URL de GitHub; devuelve 'dueño/repo' o '' si no sirve."""
    r = (repo or "").strip()
    r = re.sub(r"^https?://github\.com/", "", r).strip("/")
    r = re.sub(r"\.git$", "", r)
    return r if re.fullmatch(r"[\w.\-]+/[\w.\-]+", r) else ""


def _get(url: str, timeout: int = 15) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "AdvancedWhatsapp-Updater",
                                               "Accept": "application/vnd.github+json"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read()


def fetch_releases(repo: str) -> List[dict]:
    repo = normalize_repo(repo)
    if not repo:
        raise UpdateError("El repositorio de actualizaciones no es válido (formato dueño/repo).")
    try:
        data = json.loads(_get(f"https://api.github.com/repos/{repo}/releases?per_page=30").decode("utf-8"))
    except urllib.error.HTTPError as e:
        if e.code == 404:
            raise UpdateError("No se encontraron releases: para buscar actualizaciones hace falta que el repositorio "
                              f"{repo} sea público (o corregí el dueño/repo en config.ini).")
        if e.code in (403, 429):
            raise UpdateError("GitHub limitó las consultas por ahora. Probá de nuevo en un rato.")
        raise UpdateError(f"GitHub respondió con el error {e.code}.")
    except (urllib.error.URLError, TimeoutError, OSError):
        raise UpdateError("No se pudo conectar con GitHub. Revisá tu conexión a internet.")
    except ValueError:
        raise UpdateError("La respuesta de GitHub no se pudo leer.")
    return data if isinstance(data, list) else []


def check_for_update(repo: str, current: str) -> Optional[UpdateInfo]:
    return select_release(fetch_releases(repo), current)


def updates_dir() -> str:
    from app.config import DATA_DIR
    d = os.path.join(DATA_DIR, "updates")
    os.makedirs(d, exist_ok=True)
    return d


def sha256_of(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def _silent_remove(path: str):
    try:
        os.remove(path)
    except OSError:
        pass


def download_installer(info: UpdateInfo, progress: Callable[[int, int], None] = None,
                       cancelled: Callable[[], bool] = None) -> str:
    """Baja el Setup a ~/.magsapp/updates/, verifica tamaño y SHA-256 (si hay) y devuelve la ruta."""
    dest = os.path.join(updates_dir(), info.asset_name)
    part = dest + ".part"
    expected_sha = ""
    if info.sha256_url:
        try:
            expected_sha = parse_sha256(_get(info.sha256_url).decode("utf-8", "replace"))
        except Exception:
            expected_sha = ""
        if not expected_sha:
            raise UpdateError("No se pudo leer el archivo de verificación (.sha256) del release.")
    try:
        req = urllib.request.Request(info.asset_url, headers={"User-Agent": "AdvancedWhatsapp-Updater"})
        with urllib.request.urlopen(req, timeout=30) as r, open(part, "wb") as out:
            total = int(r.headers.get("Content-Length") or info.asset_size or 0)
            done = 0
            while True:
                if cancelled and cancelled():
                    raise UpdateError("Descarga cancelada.")
                chunk = r.read(1 << 17)
                if not chunk:
                    break
                out.write(chunk)
                done += len(chunk)
                if progress:
                    progress(done, total)
        size = os.path.getsize(part)
        if info.asset_size and size != info.asset_size:
            raise UpdateError(f"La descarga quedó incompleta ({size} de {info.asset_size} bytes).")
        if expected_sha and sha256_of(part) != expected_sha:
            raise UpdateError("La descarga está dañada: no coincide el SHA-256 del release.")
        os.replace(part, dest)
        return dest
    except UpdateError:
        _silent_remove(part)
        raise
    except (urllib.error.URLError, TimeoutError, OSError) as e:
        _silent_remove(part)
        raise UpdateError(f"No se pudo bajar la actualización: {e}")


def cleanup_old_installers(keep: str = ""):
    """Borra instaladores viejos de ~/.magsapp/updates/ (salvo `keep`)."""
    try:
        d = updates_dir()
        for n in os.listdir(d):
            p = os.path.join(d, n)
            if p != keep and (n.endswith(".exe") or n.endswith(".part")):
                _silent_remove(p)
    except OSError:
        pass


_DETACHED = 0x00000008 | 0x00000200 if sys.platform == "win32" else 0   # DETACHED_PROCESS | CREATE_NEW_PROCESS_GROUP
_NO_WINDOW = 0x08000000 if sys.platform == "win32" else 0                # CREATE_NO_WINDOW


def launch_installer(path: str):
    """Lanza el Setup en silencio, desligado de esta app (el .iss reabre Advanced WhatsApp al terminar)."""
    subprocess.Popen([path] + INSTALLER_ARGS, close_fds=True, creationflags=_DETACHED)


# ── Modo código fuente (git), con el mismo ADN que el actualizador de ERIK ──
# La app instalada desde la carpeta del proyecto (pythonw main.py) no tiene Setup: se actualiza trayendo origin/main
# con git. Solo avanza si se puede sin pisar nada (fast-forward, sin commits propios ni archivos modificados);
# si algo falla, vuelve al commit de antes y queda como estaba.

SOURCE_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
GIT_REMOTE = "origin"
GIT_BRANCH = "main"
DEP_FILES = ("requirements.txt",)


@dataclass
class SourceUpdate:
    version: str          # lo que se muestra: la APP_VERSION nueva, o la actual + cantidad de cambios
    commits: int
    notes: str
    page_url: str
    old_head: str
    new_head: str
    deps_changed: bool
    blocker: str = ""     # motivo por el que no se puede aplicar solo ("" = se puede)


def git_exe() -> Optional[str]:
    return shutil.which("git")


def is_source_install(root: str = SOURCE_ROOT) -> bool:
    return (not getattr(sys, "frozen", False) and os.path.isdir(os.path.join(root, ".git"))
            and git_exe() is not None)


def _git(root: str, *args: str, timeout: int = 60) -> subprocess.CompletedProcess:
    env = dict(os.environ, GIT_TERMINAL_PROMPT="0")
    try:
        return subprocess.run([git_exe() or "git", "-C", root, *args], capture_output=True, text=True,
                              encoding="utf-8", errors="replace", timeout=timeout, creationflags=_NO_WINDOW, env=env)
    except (OSError, subprocess.TimeoutExpired) as e:
        return subprocess.CompletedProcess(args, 1, "", str(e))


def _git_out(root: str, *args: str, timeout: int = 60) -> str:
    r = _git(root, *args, timeout=timeout)
    if r.returncode:
        last = (r.stderr or "").strip().splitlines()
        raise UpdateError(f"git {args[0]} falló: {last[-1] if last else 'sin detalle'}")
    return r.stdout.strip()


def version_from_config(text: str) -> str:
    m = re.search(r'^APP_VERSION\s*=\s*"([^"]+)"', text or "", re.M)
    return m.group(1) if m else ""


def display_version(remote_version: str, current: str, commits: int) -> str:
    """'1.1.0' si la versión subió; si no, '1.0.0 + 3 cambios' (las mejoras diarias no siempre suben la versión)."""
    if remote_version and is_newer(remote_version, current):
        return remote_version
    return f"{current} + {commits} cambio{'s' if commits != 1 else ''}"


def source_blockers(root: str = SOURCE_ROOT, ref: str = f"{GIT_REMOTE}/{GIT_BRANCH}") -> str:
    """'' si se puede avanzar a `ref` sin pisar nada; si no, el motivo para mostrar."""
    own = int(_git_out(root, "rev-list", "--count", f"{ref}..HEAD") or 0)
    if own:
        return (f"Esta copia tiene {own} commit{'s' if own != 1 else ''} propio{'s' if own != 1 else ''} que no "
                "están en GitHub: subilos o actualizá a mano con git.")
    if _git_out(root, "status", "--porcelain", "--untracked-files=no"):
        return "Hay archivos modificados sin commitear: guardalos (commit) antes de actualizar."
    return ""


def check_source_update(current: str, repo: str = DEFAULT_REPO, root: str = SOURCE_ROOT) -> Optional[SourceUpdate]:
    """Trae origin/main y devuelve la actualización si hay cambios nuevos (o None si está al día)."""
    if _git(root, "fetch", "--quiet", GIT_REMOTE, GIT_BRANCH, timeout=120).returncode:
        raise UpdateError("No se pudo consultar GitHub (git fetch). Revisá tu conexión a internet.")
    ref = f"{GIT_REMOTE}/{GIT_BRANCH}"
    head = _git_out(root, "rev-parse", "HEAD")
    new = _git_out(root, "rev-parse", ref)
    behind = int(_git_out(root, "rev-list", "--count", f"HEAD..{ref}") or 0)
    if head == new or not behind:
        return None
    changed = [c for c in _git_out(root, "diff", "--name-only", "HEAD", ref).splitlines() if c.strip()]
    if not changed:   # solo merges sin cambios de archivos: nada que traer
        return None
    commits = int(_git_out(root, "rev-list", "--count", "--no-merges", f"HEAD..{ref}") or 0) or behind
    notes = _git_out(root, "log", "--no-merges", "--format=- %s", "-n", "40", f"HEAD..{ref}")
    try:
        remote_version = version_from_config(_git_out(root, "show", f"{ref}:app/config.py"))
    except UpdateError:
        remote_version = ""
    return SourceUpdate(
        version=display_version(remote_version, current, commits), commits=commits,
        notes=notes or "Sin descripción de los cambios.",
        page_url=f"https://github.com/{normalize_repo(repo) or DEFAULT_REPO}/commits/{GIT_BRANCH}",
        old_head=head, new_head=new, deps_changed=any(c in DEP_FILES for c in changed),
        blocker=source_blockers(root, ref))


def console_python() -> str:
    """python.exe al lado de pythonw.exe (pip y compileall necesitan consola para escribir su salida)."""
    exe = sys.executable or "python"
    alt = os.path.join(os.path.dirname(exe), "python.exe")
    return alt if os.path.basename(exe).lower() == "pythonw.exe" and os.path.isfile(alt) else exe


def _run_py(args: List[str], root: str, timeout: int) -> subprocess.CompletedProcess:
    try:
        return subprocess.run([console_python(), *args], cwd=root, capture_output=True, text=True, encoding="utf-8",
                              errors="replace", timeout=timeout, creationflags=_NO_WINDOW)
    except (OSError, subprocess.TimeoutExpired) as e:
        return subprocess.CompletedProcess(args, 1, "", str(e))


def apply_source_update(upd: SourceUpdate, root: str = SOURCE_ROOT, say: Callable[[str], None] = None):
    """Avanza por fast-forward, instala dependencias si cambiaron y verifica que compile. Si algo falla vuelve atrás."""
    say = say or (lambda _t: None)
    block = source_blockers(root, upd.new_head)
    if block:
        raise UpdateError(block)
    before = _git_out(root, "rev-parse", "HEAD")
    say("Aplicando los cambios…")
    r = _git(root, "merge", "--ff-only", "--quiet", upd.new_head)
    if r.returncode:
        last = (r.stderr or "").strip().splitlines()
        raise UpdateError(f"No se pudo aplicar la actualización ({last[-1] if last else 'git'}). Quedó todo como estaba.")

    def back(msg: str):
        _git(root, "reset", "--keep", before)
        raise UpdateError(msg + " Quedó todo como estaba.")

    if upd.deps_changed:
        say("Instalando dependencias nuevas…")
        r = _run_py(["-m", "pip", "install", "-q", "--disable-pip-version-check", "-r",
                     os.path.join(root, "requirements.txt")], root, timeout=900)
        if r.returncode:
            back("No se pudieron instalar las dependencias nuevas.")
    say("Revisando la versión nueva…")
    r = _run_py(["-m", "compileall", "-q", "app", "main.py"], root, timeout=300)
    if r.returncode:
        back("La versión nueva no compila.")


def relaunch_source(root: str = SOURCE_ROOT):
    """Abre de nuevo la app; la nueva espera a que esta termine de cerrarse (--esperar-pid)."""
    subprocess.Popen([sys.executable, os.path.join(root, "main.py"), f"--esperar-pid={os.getpid()}"],
                     cwd=root, close_fds=True, creationflags=_DETACHED)
