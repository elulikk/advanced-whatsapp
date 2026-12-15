"""Pruebas de app/logger.py: archivo por día, hora en cada línea, cambio a medianoche y errores sin repetir."""
import io
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import pytest

from app import logger


@pytest.fixture
def carpeta(tmp_path, monkeypatch):
    monkeypatch.setattr(logger, "LOGS_DIR", str(tmp_path / "logs"))
    logger._vistos.clear()
    logger._memoria.clear()
    return tmp_path / "logs"


def test_ruta_del_dia_por_anio_mes_y_dia(carpeta):
    t = time.mktime((2026, 12, 5, 10, 0, 0, 0, 0, -1))
    assert logger.ruta_del_dia(t) == os.path.join(str(carpeta), "2026", "12_DICIEMBRE", "05.txt")


def test_cada_linea_lleva_la_hora_y_llega_a_la_memoria(carpeta):
    flujo = logger._ArchivoDelDia()
    flujo.write("hola")
    flujo.write(" mundo\nsegunda\n")
    flujo.flush()
    with open(flujo.ruta, encoding="utf-8") as f:
        lineas = f.read().splitlines()
    assert len(lineas) == 2
    assert lineas[0][8:] == " hola mundo" and lineas[0][2] == ":"
    assert lineas[1].endswith(" segunda")
    assert [l[9:] for l in logger.ultimas_lineas()] == ["hola mundo", "segunda"]


def test_cambia_de_archivo_a_la_medianoche(carpeta, monkeypatch):
    flujo = logger._ArchivoDelDia()
    primero = flujo.ruta
    manana = time.time() + 86400
    monkeypatch.setattr(logger.time, "time", lambda: manana)
    flujo.write("ya es otro día\n")
    assert flujo.ruta != primero
    assert flujo.ruta == logger.ruta_del_dia(manana)


def test_un_error_repetido_se_anota_una_vez_por_minuto(carpeta, monkeypatch):
    salida = io.StringIO()
    monkeypatch.setattr(sys, "stderr", salida)
    for _ in range(5):
        logger.log_error("No se pudo leer algo", OSError("disco"))
    assert salida.getvalue().count("[ERROR]") == 1
    assert "OSError: disco" in salida.getvalue()
    # pasado el minuto vuelve a anotarse, con la cuenta de los salteados
    logger._vistos["ERROR|No se pudo leer algo|OSError"][0] -= logger.SEGUNDOS_SIN_REPETIR + 1
    logger.log_error("No se pudo leer algo", OSError("disco"))
    assert "se repitió 4 veces" in salida.getvalue()


def test_oyente_roto_no_corta_el_registro(carpeta):
    def roto(_):
        raise RuntimeError("ventana cerrada")
    recibidas = []
    logger.escuchar(roto)
    logger.escuchar(recibidas.append)
    try:
        flujo = logger._ArchivoDelDia()
        flujo.write("uno\ndos\n")
    finally:
        logger.quitar_oyente(recibidas.append)
    assert len(recibidas) == 2
    assert roto not in logger._oyentes


def test_limpia_los_dias_viejos(carpeta):
    viejo = carpeta / "2020" / "01_ENERO" / "01.txt"
    viejo.parent.mkdir(parents=True)
    viejo.write_text("x")
    hace_mucho = time.time() - 100 * 86400
    os.utime(viejo, (hace_mucho, hace_mucho))
    nuevo = carpeta / "2026" / "12_DICIEMBRE" / "15.txt"
    nuevo.parent.mkdir(parents=True)
    nuevo.write_text("y")
    assert logger.limpiar_viejos(60, str(carpeta)) == 1
    assert not viejo.exists() and not viejo.parent.exists()
    assert nuevo.exists()


def test_leer_cola_corta_la_primera_linea_incompleta(tmp_path):
    ruta = tmp_path / "gateway.log"
    ruta.write_text("".join(f"linea {i}\n" for i in range(1000)), encoding="utf-8")
    cola = logger.leer_cola(str(ruta), max_bytes=100)
    assert cola.splitlines()[-1] == "linea 999"
    assert all(l.startswith("linea ") for l in cola.splitlines())
