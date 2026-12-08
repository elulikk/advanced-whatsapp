"""Actualizador en modo código fuente (git), con repos de prueba de verdad."""
import os
import subprocess

import pytest

from app import updater

pytestmark = pytest.mark.skipif(updater.git_exe() is None, reason="hace falta git")

NL = chr(10)


def g(cwd, *args):
    return subprocess.run(["git", "-C", str(cwd), *args], check=True, capture_output=True, text=True).stdout.strip()


def escribir(root, rel, texto):
    p = os.path.join(root, rel)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "w", encoding="utf-8") as f:
        f.write(texto + NL)


@pytest.fixture
def repos(tmp_path):
    """Remoto (bare) + «publicador» que sube a main + «instalada» clonada del remoto."""
    remoto, pub, inst = tmp_path / "remoto.git", tmp_path / "pub", tmp_path / "inst"
    subprocess.run(["git", "init", "--bare", "-b", "main", str(remoto)], check=True, capture_output=True)
    subprocess.run(["git", "clone", str(remoto), str(pub)], check=True, capture_output=True)
    g(pub, "config", "user.email", "t@t")
    g(pub, "config", "user.name", "t")
    g(pub, "checkout", "-b", "main")
    escribir(pub, "app/config.py", 'APP_VERSION = "1.0.0"')
    escribir(pub, "app/__init__.py", "")
    escribir(pub, "main.py", "print('hola')")
    escribir(pub, "requirements.txt", "")
    g(pub, "add", ".")
    g(pub, "commit", "-m", "inicial")
    g(pub, "push", "-u", "origin", "main")
    subprocess.run(["git", "clone", str(remoto), str(inst)], check=True, capture_output=True)
    g(inst, "config", "user.email", "t@t")
    g(inst, "config", "user.name", "t")
    return pub, inst


def publicar(pub, rel, texto, msg):
    escribir(pub, rel, texto)
    g(pub, "add", ".")
    g(pub, "commit", "-m", msg)
    g(pub, "push", "origin", "main")


def test_al_dia_no_hay_nada(repos):
    _pub, inst = repos
    assert updater.check_source_update("1.0.0", root=str(inst)) is None


def test_encuentra_cambios_y_aplica(repos):
    pub, inst = repos
    publicar(pub, "main.py", "print('chau')", "Mejora del día")
    upd = updater.check_source_update("1.0.0", root=str(inst))
    assert upd and upd.commits == 1 and upd.blocker == "" and not upd.deps_changed
    assert upd.version == "1.0.0 + 1 cambio"
    assert "Mejora del día" in upd.notes
    pasos = []
    updater.apply_source_update(upd, root=str(inst), say=pasos.append)
    assert g(inst, "rev-parse", "HEAD") == upd.new_head
    assert pasos and "chau" in (inst / "main.py").read_text(encoding="utf-8")


def test_version_nueva_se_muestra(repos):
    pub, inst = repos
    publicar(pub, "app/config.py", 'APP_VERSION = "1.1.0"', "1.1.0")
    assert updater.check_source_update("1.0.0", root=str(inst)).version == "1.1.0"


def test_no_pisa_cambios_locales(repos):
    pub, inst = repos
    publicar(pub, "main.py", "print('chau')", "cambio")
    escribir(inst, "main.py", "print('mio')")
    upd = updater.check_source_update("1.0.0", root=str(inst))
    assert "modificados" in upd.blocker
    with pytest.raises(updater.UpdateError):
        updater.apply_source_update(upd, root=str(inst))
    assert "mio" in (inst / "main.py").read_text(encoding="utf-8")


def test_no_pisa_commits_propios(repos):
    pub, inst = repos
    publicar(pub, "main.py", "print('chau')", "cambio")
    escribir(inst, "otro.py", "x = 1")
    g(inst, "add", ".")
    g(inst, "commit", "-m", "propio")
    upd = updater.check_source_update("1.0.0", root=str(inst))
    assert "propio" in upd.blocker


def test_si_no_compila_vuelve_atras(repos):
    pub, inst = repos
    antes = g(inst, "rev-parse", "HEAD")
    publicar(pub, "main.py", "def roto(:", "roto")
    upd = updater.check_source_update("1.0.0", root=str(inst))
    with pytest.raises(updater.UpdateError, match="como estaba"):
        updater.apply_source_update(upd, root=str(inst))
    assert g(inst, "rev-parse", "HEAD") == antes


def test_version_para_mostrar():
    assert updater.display_version("1.2.0", "1.1.0", 4) == "1.2.0"
    assert updater.display_version("1.1.0", "1.1.0", 2) == "1.1.0 + 2 cambios"
    assert updater.display_version("", "1.1.0", 1) == "1.1.0 + 1 cambio"
    assert updater.version_from_config('x = 1' + NL + 'APP_VERSION = "2.0.0"') == "2.0.0"
