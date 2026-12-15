"""
Advanced WhatsApp - Leer el texto de una foto sin IA (como ERIK)
===============================================================
Usa el lector que trae Windows (Windows.Media.Ocr): es gratis, funciona sin conexión, la foto no sale de la PC y no
hay que instalar nada. Se lo llama por PowerShell, así no suma dependencias. `read_text(path)` devuelve el texto
("" si no tiene) o lanza RuntimeError con un motivo para mostrar. Bloqueante: se llama desde el hilo de media_service.
"""

import base64
import json
import os
import subprocess
import tempfile

from PySide6.QtCore import Qt
from PySide6.QtGui import QImageReader

TIMEOUT_S = 45
MAX_SIDE = 4000       # el lector de Windows rechaza imágenes más grandes que su tope
COMFORT_SIDE = 1600   # las imágenes más chicas se agrandan: la letra muy chica no la reconoce

_SCRIPT = r"""
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding $false
Add-Type -AssemblyName System.Runtime.WindowsRuntime
[void][Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]
[void][Windows.Media.Ocr.OcrEngine, Windows.Foundation, ContentType = WindowsRuntime]
[void][Windows.Graphics.Imaging.BitmapDecoder, Windows.Graphics, ContentType = WindowsRuntime]
$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and
    $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' } | Select-Object -First 1
function Wait-Operacion($operacion, $tipo) {
    $tarea = $asTask.MakeGenericMethod($tipo).Invoke($null, @($operacion))
    [void]$tarea.Wait()
    $tarea.Result
}
$motor = [Windows.Media.Ocr.OcrEngine]::TryCreateFromUserProfileLanguages()
if ($null -eq $motor) {
    $idioma = [Windows.Media.Ocr.OcrEngine]::AvailableRecognizerLanguages | Select-Object -First 1
    if ($null -ne $idioma) { $motor = [Windows.Media.Ocr.OcrEngine]::TryCreateFromLanguage($idioma) }
}
if ($null -eq $motor) { Write-Output 'SIN_MOTOR'; exit 0 }
$archivo = Wait-Operacion ([Windows.Storage.StorageFile]::GetFileFromPathAsync($env:ADVANCEDWHATSAPP_OCR_RUTA)) ([Windows.Storage.StorageFile])
$flujo = Wait-Operacion ($archivo.OpenAsync([Windows.Storage.FileAccessMode]::Read)) ([Windows.Storage.Streams.IRandomAccessStream])
$deco = Wait-Operacion ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync($flujo)) ([Windows.Graphics.Imaging.BitmapDecoder])
$mapa = Wait-Operacion ($deco.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap])
$res = Wait-Operacion ($motor.RecognizeAsync($mapa)) ([Windows.Media.Ocr.OcrResult])
$lineas = @(foreach ($l in $res.Lines) {
    $r = @($l.Words | ForEach-Object { $_.BoundingRect })
    @{ t = $l.Text; x = ($r | Measure-Object X -Minimum).Minimum; y = ($r | Measure-Object Y -Minimum).Minimum
       b = ($r | ForEach-Object { $_.Y + $_.Height } | Measure-Object -Maximum).Maximum }
})
$flujo.Dispose()
Write-Output (ConvertTo-Json -Compress -InputObject @{ lineas = $lineas })
"""


def order_lines(lines: list) -> str:
    """Arma el texto por renglones: los pedazos que están a la misma altura (concepto e importe de un ticket, por
    ejemplo) van en el mismo renglón, de izquierda a derecha."""
    rows: list = []
    for line in sorted(lines, key=lambda i: i["y"] + i["b"]):
        center, height = (line["y"] + line["b"]) / 2, line["b"] - line["y"]
        last = rows[-1] if rows else None
        if last and abs(center - last["center"]) < min(height, last["height"]) * 0.5:
            last["parts"].append(line)
        else:
            rows.append({"center": center, "height": height, "parts": [line]})
    return "\n".join("   ".join(p["t"].strip() for p in sorted(r["parts"], key=lambda i: i["x"]))
                     for r in rows).strip()


def _prepare(path: str, dest: str) -> None:
    """Copia la imagen a PNG, derecha (según su EXIF) y de un tamaño que el lector entienda bien."""
    reader = QImageReader(path)
    reader.setAutoTransform(True)
    reader.setDecideFormatFromContent(True)
    image = reader.read()
    if image.isNull():
        raise RuntimeError("el archivo no es una imagen que se pueda abrir")
    side = max(image.width(), image.height())
    new = MAX_SIDE if side > MAX_SIDE else min(COMFORT_SIDE, side * 3) if side < COMFORT_SIDE else side
    if new != side:
        image = image.scaled(new, new, Qt.KeepAspectRatio, Qt.SmoothTransformation)
    if not image.save(dest, "PNG"):
        raise RuntimeError("no se pudo preparar la imagen")


def read_text(path: str) -> str:
    """Texto de la imagen ("" si no tiene). Lanza RuntimeError con un motivo para mostrar."""
    if os.name != "nt":
        raise RuntimeError("leer texto sin IA solo funciona en Windows")
    with tempfile.TemporaryDirectory(prefix="aw_ocr_", ignore_cleanup_errors=True) as folder:
        png = os.path.join(os.path.realpath(folder), "imagen.png")
        _prepare(path, png)
        code = base64.b64encode(_SCRIPT.encode("utf-16-le")).decode("ascii")
        try:
            res = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-EncodedCommand", code],
                                 capture_output=True, stdin=subprocess.DEVNULL, timeout=TIMEOUT_S,
                                 env={**os.environ, "ADVANCEDWHATSAPP_OCR_RUTA": png},
                                 creationflags=subprocess.CREATE_NO_WINDOW)
        except subprocess.TimeoutExpired as e:
            raise RuntimeError("el lector de Windows tardó demasiado") from e
        except OSError as e:
            raise RuntimeError(f"no se pudo abrir el lector de Windows ({e})") from e
    out = res.stdout.decode("utf-8", "replace").strip()
    if out == "SIN_MOTOR":
        raise RuntimeError("esta PC no tiene el lector de texto de Windows: agregá el idioma español en "
                           "Configuración de Windows › Hora e idioma")
    if res.returncode != 0 or not out:
        raise RuntimeError("el lector de Windows falló: " + res.stderr.decode("utf-8", "replace").strip()[-300:])
    try:
        lines = json.loads(out)["lineas"] or []
        return order_lines([lines] if isinstance(lines, dict) else lines)   # PowerShell desarma la lista de un solo renglón
    except (ValueError, KeyError, TypeError) as e:
        raise RuntimeError("el lector de Windows devolvió algo inesperado") from e
