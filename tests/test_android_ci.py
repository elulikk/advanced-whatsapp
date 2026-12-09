"""Versiones y notas del APK que compila GitHub Actions (tools/android_ci.py)."""
import importlib.util
import os

_spec = importlib.util.spec_from_file_location(
    "android_ci", os.path.join(os.path.dirname(__file__), "..", "tools", "android_ci.py"))
android_ci = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(android_ci)

GRADLE = 'defaultConfig {\r\n        versionCode = 14\r\n        versionName = "0.6.5"\r\n    }\r\n'


def test_leer_version():
    assert android_ci.leer_version(GRADLE) == ("0.6.5", 14)


def test_subir_version_respeta_el_resto():
    texto, nombre, codigo = android_ci.subir_version(GRADLE)
    assert (nombre, codigo) == ("0.6.6", 15)
    assert texto == GRADLE.replace("14", "15").replace("0.6.5", "0.6.6")


def test_notas():
    notas = android_ci.armar_notas("0.6.6", ["Arreglo X"])
    assert "0.6.6" in notas and "- Arreglo X" in notas
    assert "Recompilada" in android_ci.armar_notas("0.6.6", [])


def test_el_build_real_tiene_version():
    with open(android_ci.GRADLE, encoding="utf-8") as f:
        nombre, codigo = android_ci.leer_version(f.read())
    assert nombre.count(".") == 2 and codigo > 0
