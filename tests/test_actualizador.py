"""Botón «Actualizar Advanced WhatsApp» estilo ERIK (app/actualizador.py y app/ui/dialogo_actualizar.py): sobre
repositorios de prueba en carpetas temporales. No toca la carpeta de la app, ni ~/.magsapp, ni la app abierta."""
import json
import os
import shutil
import subprocess

import pytest

from app import actualizador
from app.actualizador import Actualizador, Cancelada, ErrorActualizacion, Estado

RAIZ = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
con_git = pytest.mark.skipif(actualizador.ruta_git() is None, reason="sin Git")

CHANGELOG = """# Changelog

## Sin publicar

### Nuevo
{nuevo}
## 2026-12-01 — PC

### Arreglos
- **Viejo**: algo de antes que
  sigue en otra línea.
"""


def git(carpeta, *args):
    r = subprocess.run(["git", "-C", str(carpeta), "-c", "user.name=p", "-c", "user.email=p@p", *args],
                       capture_output=True, text=True, encoding="utf-8")
    assert r.returncode == 0, r.stderr
    return r.stdout.strip()


def escribir(carpeta, version, nuevo="", **extra):
    archivos = {
        "main.py": "def main():\n    return 0\n",
        "requirements.txt": "requests\n",
        "app/__init__.py": "",
        "app/config.py": f'APP_VERSION = "{version}"\n',
        "CHANGELOG.md": CHANGELOG.format(nuevo=nuevo),
        **{k.replace("__", "/"): v for k, v in extra.items()},
    }
    for ruta, texto in archivos.items():
        destino = carpeta / ruta
        destino.parent.mkdir(parents=True, exist_ok=True)
        destino.write_text(texto, encoding="utf-8")


@pytest.fixture
def repos(tmp_path):
    """(carpeta donde se publica, carpeta instalada en 1.0.0)."""
    publica = tmp_path / "publica"
    publica.mkdir()
    git(publica, "init", "-q", "-b", "main")
    git(publica, "config", "core.autocrlf", "false")
    escribir(publica, "1.0.0")
    git(publica, "add", "-A")
    git(publica, "commit", "-qm", "1.0.0")
    instalada = tmp_path / "instalada"
    subprocess.run(["git", "clone", "-q", "-c", "core.autocrlf=false", str(publica), str(instalada)], check=True)
    return publica, instalada


def publicar(publica, version, mensaje="", nuevo="", **extra):
    escribir(publica, version, nuevo, **extra)
    git(publica, "add", "-A")
    git(publica, "commit", "-qm", mensaje or version)


def act_de(instalada, version="1.0.0"):
    """Actualizador de la carpeta de prueba, como si la app hubiera arrancado con su HEAD de ahora."""
    return Actualizador(str(instalada), version, actualizador.leer_head(str(instalada)))


class Avances(list):
    def __call__(self, paso, fraccion, detalle):
        self.append((paso, fraccion, detalle))


# ─── Versiones y novedades ────────────────────────────────────────────────────

def test_version_se_lee_sin_ejecutar():
    assert actualizador.leer_version('X = 1\nAPP_VERSION = "1.10.0"  # nota') == "1.10.0"
    assert actualizador.tupla_version("1.10.0") > actualizador.tupla_version("1.9.9")


def test_novedades_son_los_puntos_nuevos_del_changelog():
    viejo = CHANGELOG.format(nuevo="- **Uno**: ya estaba.\n")
    nuevo = CHANGELOG.format(nuevo="- **Uno**: ya estaba.\n- **Dos**: recién\n  salido.\n")
    assert actualizador.novedades_desde(nuevo, viejo) == (("Nuevo", ("**Dos**: recién salido.",)),)
    assert actualizador.novedades_desde(viejo, viejo) == ()
    assert actualizador.markdown_a_html("**a** `b` <c>") == "<b>a</b> <code>b</code> &lt;c&gt;"


def test_novedades_del_changelog_real():
    with open(os.path.join(RAIZ, "CHANGELOG.md"), encoding="utf-8") as f:
        novedades = actualizador.novedades_desde(f.read(), "")
    assert novedades and all(t and p for t, p in novedades)


def test_version_para_mostrar():
    assert Estado("1.0.0", "1.2.0", True).version == "1.2.0"
    assert Estado("1.0.0", "1.0.0", True, cambios=("a", "b")).version == "1.0.0 + 2 cambios"
    assert "- **" not in Estado("1.0.0", "1.0.0", True, novedades=(("Nuevo", ("**x**",)),)).notes


def test_leer_head_sin_lanzar_git(repos):
    _, instalada = repos
    assert actualizador.leer_head(str(instalada)) == git(instalada, "rev-parse", "HEAD")
    git(instalada, "pack-refs", "--all")
    assert actualizador.leer_head(str(instalada)) == git(instalada, "rev-parse", "HEAD")
    assert actualizador.leer_head(str(instalada / "no")) == ""


# ─── GitHub ───────────────────────────────────────────────────────────────────

@con_git
def test_buscar_al_dia_y_con_version_nueva(repos):
    publica, instalada = repos
    act = act_de(instalada)
    assert act.buscar() == Estado("1.0.0", "1.0.0", False, False, "github")
    publicar(publica, "1.0.0", "Mejora del día", nuevo="- **Algo nuevo**: sí.\n")
    e = act.buscar()
    assert e.hay_nueva and e.origen == "github" and e.cambios == ("Mejora del día",)
    assert e.novedades == (("Nuevo", ("**Algo nuevo**: sí.",)),)
    assert e.version == "1.0.0 + 1 cambio"
    publicar(publica, "1.2.0")
    assert act.buscar().nueva == "1.2.0"


@con_git
def test_buscar_avisa_si_la_carpeta_ya_tiene_otra_version_que_la_abierta(repos):
    publica, instalada = repos
    act = act_de(instalada)
    publicar(publica, "1.1.0")
    git(instalada, "pull", "-q")
    e = act.buscar()
    assert e.falta_reiniciar and not e.hay_nueva and e.nueva == "1.1.0"


@con_git
def test_actualizar_deja_la_version_nueva_y_repone_borrados(repos):
    publica, instalada = repos
    publicar(publica, "1.2.0", app__nuevo="")
    os.remove(instalada / "main.py")
    avances = Avances()
    r = act_de(instalada).actualizar(avances)
    assert (r.version, r.guardo_cambios) == ("1.2.0", False)
    assert actualizador.version_en_carpeta(str(instalada)) == "1.2.0"
    assert (instalada / "main.py").exists() and (instalada / "app" / "nuevo").exists()
    assert [p for p, f, _ in avances if f == 1.0] == [0, 1, 2, 3]
    assert git(instalada, "status", "--porcelain") == ""


@con_git
@pytest.mark.parametrize("roto", ["def main(:\n", "import modulo.que.no.hay\n"])
def test_si_la_version_nueva_no_arranca_no_se_instala(repos, roto, monkeypatch):
    publica, instalada = repos
    monkeypatch.setattr(Actualizador, "_instalar_dependencias", lambda *a: None)
    monkeypatch.setattr(actualizador, "MODULOS_REVISION", ("app.roto",))
    publicar(publica, "1.2.0", **{"app/roto.py": roto})
    with pytest.raises(ErrorActualizacion, match="no arranca"):
        act_de(instalada).actualizar(Avances())
    assert actualizador.version_en_carpeta(str(instalada)) == "1.0.0"
    assert git(instalada, "status", "--porcelain") == ""


@con_git
@pytest.mark.skipif(actualizador.ruta_node() is None, reason="sin Node")
def test_si_el_gateway_nuevo_no_compila_no_se_instala(repos):
    publica, instalada = repos
    publicar(publica, "1.2.0", **{"gateway/server.js": "const x = ;\n"})
    with pytest.raises(ErrorActualizacion, match="no arranca"):
        act_de(instalada).actualizar(Avances())
    assert actualizador.version_en_carpeta(str(instalada)) == "1.0.0"


@con_git
def test_cambios_a_mano_en_main_se_guardan_con_stash(repos):
    publica, instalada = repos
    publicar(publica, "1.2.0", **{"main.py": "def main():\n    return 2\n"})
    (instalada / "main.py").write_text("# tocado a mano\n", encoding="utf-8")
    r = act_de(instalada).actualizar(Avances())
    assert r.guardo_cambios and "return 2" in (instalada / "main.py").read_text(encoding="utf-8")
    assert "antes de actualizar" in git(instalada, "stash", "list")


@con_git
def test_en_una_rama_de_trabajo_avanza_si_no_hay_nada_propio(repos):
    publica, instalada = repos
    git(instalada, "checkout", "-qb", "trabajo")
    publicar(publica, "1.2.0")
    act_de(instalada).actualizar(Avances())
    assert actualizador.version_en_carpeta(str(instalada)) == "1.2.0"
    assert git(instalada, "rev-parse", "--abbrev-ref", "HEAD") == "trabajo"


@con_git
def test_en_una_rama_de_trabajo_no_se_pisa_lo_sin_commitear(repos):
    publica, instalada = repos
    git(instalada, "checkout", "-qb", "trabajo")
    publicar(publica, "1.2.0", **{"main.py": "def main():\n    return 2\n"})
    (instalada / "main.py").write_text("# en curso\n", encoding="utf-8")
    with pytest.raises(ErrorActualizacion, match="sin commitear"):
        act_de(instalada).actualizar(Avances())
    assert (instalada / "main.py").read_text(encoding="utf-8") == "# en curso\n"
    assert git(instalada, "stash", "list") == ""


@con_git
def test_con_commits_propios_no_se_pisa_nada(repos):
    publica, instalada = repos
    publicar(publica, "1.2.0")
    (instalada / "propio.txt").write_text("x", encoding="utf-8")
    git(instalada, "add", "-A")
    git(instalada, "commit", "-qm", "propio")
    act = act_de(instalada)
    assert "commits propios" in act.buscar().error
    with pytest.raises(ErrorActualizacion, match="commits propios"):
        act.actualizar(Avances())


@con_git
def test_cancelar_antes_de_instalar_no_toca_nada(repos):
    publica, instalada = repos
    publicar(publica, "1.2.0")
    act = act_de(instalada)

    def avisar(paso, fraccion, detalle):
        if paso == actualizador.PASO_REVISAR:
            act.cancelar.set()
    with pytest.raises(Cancelada):
        act.actualizar(avisar)
    assert actualizador.version_en_carpeta(str(instalada)) == "1.0.0"
    assert act.buscar().hay_nueva   # después de cancelar se puede volver a buscar


@con_git
def test_sin_github_devuelve_error(repos):
    publica, instalada = repos
    shutil.move(str(publica), str(publica) + "_x")
    e = act_de(instalada).buscar()
    assert "GitHub" in e.error and not e.hay_nueva


def test_sin_git_busca_en_el_zip_de_github(tmp_path, monkeypatch):
    """Sin Git ya no es un error: se consulta GitHub por HTTP (ver test_actualizador_sin_git.py)."""
    escribir(tmp_path, "1.0.0")
    act = Actualizador(str(tmp_path), "1.0.0", "")
    monkeypatch.setattr(act, "tiene_git", lambda: False)
    monkeypatch.setattr(act, "_http_texto", lambda url: 'APP_VERSION = "1.0.0"\n')
    e = act.buscar()
    assert e.origen == "github-zip" and not e.error and not e.hay_nueva


# ─── Dependencias ─────────────────────────────────────────────────────────────

def _pip_falso(monkeypatch, instalar):
    """pip de mentira: --report escribe lo que habría que instalar; lo demás queda anotado."""
    pedidos = []

    def correr(comando, al_leer, cancelar, timeout, cwd=None, env=None):
        pedidos.append(comando)
        if "--report" in comando:
            with open(comando[comando.index("--report") + 1], "w", encoding="utf-8") as f:
                json.dump({"install": [{"metadata": {"name": n, "version": v}} for n, v in instalar]}, f)
        return 0, ""
    monkeypatch.setattr(actualizador, "correr_con_lineas", correr)
    return pedidos


def test_dependencias_iguales_no_llaman_a_pip(tmp_path, monkeypatch):
    for c in ("a", "b"):
        (tmp_path / c).mkdir()
    (tmp_path / "a" / "requirements.txt").write_bytes(b"requests\r\n# nota\r\n")
    (tmp_path / "b" / "requirements.txt").write_bytes(b"requests\n")
    pedidos = _pip_falso(monkeypatch, [])
    assert Actualizador(str(tmp_path / "a"), "1.0.0", "")._dependencias(str(tmp_path / "b"), Avances()) is False
    assert pedidos == []


def test_dependencia_nueva_se_instala_y_una_en_uso_va_por_emergencia(tmp_path, monkeypatch):
    (tmp_path / "requirements.txt").write_text("x\n", encoding="utf-8")
    pedidos = _pip_falso(monkeypatch, [("paquete-que-no-existe-awa", "1")])
    Actualizador(str(tmp_path / "otra"), "1.0.0", "")._dependencias(str(tmp_path), Avances())
    assert len(pedidos) == 2
    pedidos = _pip_falso(monkeypatch, [("PySide6", "99")])
    with pytest.raises(ErrorActualizacion) as e:
        Actualizador(str(tmp_path / "otra"), "1.0.0", "")._dependencias(str(tmp_path), Avances())
    assert e.value.emergencia and len(pedidos) == 1


# ─── Emergencia ───────────────────────────────────────────────────────────────

def test_emergencia_abre_el_bat_que_espera(tmp_path, monkeypatch):
    abiertos = []
    monkeypatch.setattr(actualizador.subprocess, "Popen", lambda c, **k: abiertos.append((c, k)))
    with pytest.raises(ErrorActualizacion):
        actualizador.abrir_emergencia(str(tmp_path))
    (tmp_path / actualizador.BAT_EMERGENCIA).write_text("")
    actualizador.abrir_emergencia(str(tmp_path))
    assert abiertos[0][0][-1] == "/esperar" and abiertos[0][1]["cwd"] == str(tmp_path)
    with open(os.path.join(RAIZ, actualizador.BAT_EMERGENCIA), "rb") as f:
        bat = f.read()
    assert b"/esperar" in bat and b"5015" in bat


def test_reinicio_usa_el_parametro_que_espera_main():
    with open(os.path.join(RAIZ, "main.py"), encoding="utf-8") as f:
        assert actualizador.PARAMETRO_REINICIO in f.read()


# ─── Ventana ──────────────────────────────────────────────────────────────────

class CtlFalso:
    def __init__(self):
        self.estados, self.cerrado = [], 0

    def fijar(self, estado):
        self.estados.append(estado)

    def cerrar_para_reiniciar(self):
        self.cerrado += 1


@pytest.fixture
def dialogo():
    os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
    from PySide6.QtWidgets import QApplication
    QApplication.instance() or QApplication([])
    from app.ui.dialogo_actualizar import DialogoActualizar
    ctl = CtlFalso()
    d = DialogoActualizar(ctl=ctl, buscar_al_abrir=False, act=Actualizador(RAIZ, "1.0.0", ""))
    d.ctl_falso = ctl
    d.show()
    yield d
    d._trabajando = False
    d.close()


def test_ventana_muestra_que_hay_y_el_avance(dialogo):
    dialogo.mostrar_estado(Estado("1.0.0", "1.2.0", True, False, "github", (("Nuevo", ("**Resumen**",)),), ("c1",)))
    assert dialogo.btn_accion.isVisible() and "1.2.0" in dialogo.lbl_titulo.text()
    assert "Resumen" in dialogo.visor.toPlainText() and "c1" in dialogo.visor.toPlainText()
    assert dialogo.ctl_falso.estados[-1].nueva == "1.2.0"
    dialogo._mostrar_progreso(True)
    dialogo._al_avanzar(0, 1.0, "x")
    dialogo._al_avanzar(1, -1.0, "y")
    assert dialogo.barra.value() == 450 and dialogo.lbl_porcentaje.text() == "45 %"
    assert dialogo.lbl_pasos[0].property("marca") == "hecho" and dialogo.lbl_pasos[1].property("marca") == "ahora"
    dialogo._al_avanzar(0, 0.1, "z")
    assert dialogo.barra.value() == 450   # nunca retrocede


def test_ventana_al_fallar_ofrece_la_emergencia_y_se_puede_cerrar(dialogo):
    dialogo.mostrar_estado(Estado("1.0.0", "1.2.0", True, False, "github"))
    dialogo._mostrar_progreso(True)
    dialogo._al_avanzar(2, -1.0, "x")
    dialogo._al_fallar("se rompió", True)
    assert dialogo.btn_emergencia.isVisible() and dialogo.btn_cerrar.isEnabled()
    assert dialogo.lbl_pasos[2].property("marca") == "error"
    dialogo.reject()
    assert not dialogo.isVisible()


def test_ventana_reinicia_al_terminar_aunque_no_se_pueda_cerrar_en_el_medio(dialogo, monkeypatch):
    import app.ui.dialogo_actualizar as da
    from app.actualizador import Resultado
    hechos = []
    monkeypatch.setattr(da.actualizador, "lanzar_reinicio", lambda *a: hechos.append("lanzar"))
    monkeypatch.setattr(da.actualizador, "salir_aunque_quede_algo", lambda *a: hechos.append("seguro"))
    monkeypatch.setattr(da.QApplication, "exit", staticmethod(lambda c: hechos.append("exit")))
    dialogo._trabajando = True
    dialogo._al_terminar(Resultado("1.2.0", "github"))
    assert dialogo.ctl_falso.estados[-1].falta_reiniciar
    dialogo.reject()
    assert dialogo.isVisible()
    dialogo._reiniciar()
    dialogo._reiniciar()
    assert hechos == ["lanzar", "seguro", "exit"] and dialogo.ctl_falso.cerrado == 1


def test_botones_segun_el_estado():
    from app.ui.dialogo_actualizar import hay_algo_para_hacer, texto_boton
    assert texto_boton(Estado("1.0.0", "1.2.0", True)) == "Actualizar a v1.2.0"
    assert texto_boton(Estado("1.0.0", "1.0.0", True)) == "Actualizar Advanced WhatsApp"
    assert "Reiniciar" in texto_boton(Estado("1.0.0", "1.2.0", False, True))
    assert not hay_algo_para_hacer(Estado("1.0.0", "1.0.0"))
