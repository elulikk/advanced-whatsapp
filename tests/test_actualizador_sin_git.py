"""Actualizar sin Git (carpeta bajada como zip o PC sin Git): el zip de main de GitHub, copiado encima solo lo que
cambió y con vuelta atrás si algo no se puede escribir (app/actualizador.py)."""
import os
import sys
import zipfile

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import pytest

from app import actualizador
from app.actualizador import Actualizador, ErrorActualizacion


def escribir(carpeta, archivos):
    for ruta, texto in archivos.items():
        destino = carpeta / ruta
        destino.parent.mkdir(parents=True, exist_ok=True)
        destino.write_bytes(texto.encode("utf-8"))   # sin pasar \n a \r\n: igual que lo que trae el zip


BASE = {"main.py": "print('hola')\n", "app/__init__.py": "", "app/config.py": 'APP_VERSION = "1.0.0"\n',
        "CHANGELOG.md": "# Changelog\n\n## Sin publicar\n\n### Nuevo\n- **Algo viejo**\n", "requirements.txt": "requests\n"}


@pytest.fixture
def instalada(tmp_path):
    carpeta = tmp_path / "instalada"
    escribir(carpeta, BASE)
    return carpeta


def zip_de_github(tmp_path, archivos, sha="abc123def456"):
    """Como el de codeload: todo dentro de una carpeta y el commit en el comentario."""
    ruta = tmp_path / "main.zip"
    with zipfile.ZipFile(ruta, "w") as zf:
        for nombre, texto in archivos.items():
            zf.writestr(f"advanced-whatsapp-main/{nombre}", texto)
        zf.comment = sha.encode()
    return ruta


class Avances(list):
    def __call__(self, paso, fraccion, detalle):
        self.append((paso, fraccion, detalle))


def sin_red(monkeypatch, act, textos, zip_path=None):
    monkeypatch.setattr(act, "tiene_git", lambda: False)
    monkeypatch.setattr(act, "_http_texto", lambda url: textos[url.rsplit("/", 1)[-1]])
    monkeypatch.setattr(act, "_commit_de_github", lambda: textos.get("sha", ""))
    if zip_path:
        import shutil
        monkeypatch.setattr(act, "_bajar_zip", lambda destino, avisar: shutil.copyfile(zip_path, destino))
    monkeypatch.setattr(act, "_revisar", lambda copia, avisar, instalo: None)
    monkeypatch.setattr(act, "_dependencias", lambda copia, avisar: False)


def test_busca_por_version_sin_git(monkeypatch, instalada):
    act = Actualizador(str(instalada), "1.0.0")
    sin_red(monkeypatch, act, {"config.py": 'APP_VERSION = "1.1.0"\n',
                               "CHANGELOG.md": BASE["CHANGELOG.md"] + "- **Lectura sin IA**: fotos\n"})
    estado = act.buscar()
    assert estado.hay_nueva and estado.nueva == "1.1.0" and not estado.error
    assert "Lectura sin IA" in estado.notes


def test_misma_version_y_mismo_commit_no_hay_nueva(monkeypatch, instalada):
    (instalada / actualizador.MARCA_COMMIT).write_text("sha1", encoding="utf-8")
    act = Actualizador(str(instalada), "1.0.0")
    sin_red(monkeypatch, act, {"config.py": BASE["app/config.py"], "sha": "sha1"})
    assert not act.buscar().hay_nueva


def test_misma_version_con_commit_nuevo_si_hay(monkeypatch, instalada):
    (instalada / actualizador.MARCA_COMMIT).write_text("sha1", encoding="utf-8")
    act = Actualizador(str(instalada), "1.0.0")
    sin_red(monkeypatch, act, {"config.py": BASE["app/config.py"], "sha": "sha2", "CHANGELOG.md": BASE["CHANGELOG.md"]})
    assert act.buscar().hay_nueva


def test_sin_conexion_queda_el_error(monkeypatch, instalada):
    act = Actualizador(str(instalada), "1.0.0")
    monkeypatch.setattr(act, "tiene_git", lambda: False)

    def falla(url):
        raise ErrorActualizacion("No se pudo conectar con GitHub: sin red")
    monkeypatch.setattr(act, "_http_texto", falla)
    estado = act.buscar()
    assert not estado.hay_nueva and "GitHub" in estado.error


def test_actualiza_copiando_solo_lo_que_cambio(monkeypatch, tmp_path, instalada):
    nuevos = {**BASE, "app/config.py": 'APP_VERSION = "1.1.0"\n', "app/nuevo.py": "X = 1\n"}
    act = Actualizador(str(instalada), "1.0.0")
    sin_red(monkeypatch, act, {}, zip_de_github(tmp_path, nuevos))
    propio = instalada / "notas_mias.txt"
    propio.write_text("no se toca", encoding="utf-8")
    avances = Avances()
    resultado = act.actualizar(avances)
    assert resultado.version == "1.1.0" and resultado.origen == "github-zip"
    assert actualizador.version_en_carpeta(str(instalada)) == "1.1.0"
    assert (instalada / "app" / "nuevo.py").read_text(encoding="utf-8") == "X = 1\n"
    assert propio.read_text(encoding="utf-8") == "no se toca"
    assert (instalada / actualizador.MARCA_COMMIT).read_text(encoding="utf-8") == "abc123def456"
    assert any("2 archivos" in d for _, _, d in avances)


def test_si_no_se_puede_escribir_vuelve_todo_atras(monkeypatch, tmp_path, instalada):
    nuevos = {**BASE, "app/config.py": 'APP_VERSION = "1.1.0"\n', "main.py": "print('nuevo')\n"}
    act = Actualizador(str(instalada), "1.0.0")
    sin_red(monkeypatch, act, {}, zip_de_github(tmp_path, nuevos))
    copiar = actualizador.shutil.copyfile

    def copia_que_falla(origen, destino, *a, **k):
        if destino.endswith("main.py"):
            raise PermissionError("en uso")
        return copiar(origen, destino, *a, **k)
    monkeypatch.setattr(actualizador.shutil, "copyfile", copia_que_falla)
    with pytest.raises(ErrorActualizacion, match="Quedó como estaba"):
        act.actualizar(Avances())
    assert actualizador.version_en_carpeta(str(instalada)) == "1.0.0"
    assert (instalada / "main.py").read_text(encoding="utf-8") == "print('hola')\n"
    assert not (instalada / actualizador.MARCA_COMMIT).exists()


def test_lo_que_deja_la_revision_no_se_copia(tmp_path):
    escribir(tmp_path, {"app/a.py": "", "app/__pycache__/a.pyc": "x", "_datos_revision/x": "y",
                        "pip_informe.json": "{}", "gateway/node_modules/m/i.js": ""})
    assert sorted(actualizador._archivos_de(str(tmp_path))) == [os.path.join("app", "a.py")]
