"""
Ayudas para compilar y publicar el APK de Android solo (lo usa .github/workflows/android.yml).

    python tools/android_ci.py version            -> "0.6.5 14" (versionName versionCode)
    python tools/android_ci.py subir              -> sube el parche y el versionCode en build.gradle.kts e imprime la nueva
    python tools/android_ci.py notas --desde TAG  -> notas del release: commits que tocaron android/ o gateway/ desde TAG

En el celular no alcanza con bajar los cambios de GitHub como en la PC: hay que compilar el APK. El workflow lo hace
cada vez que llega a main un cambio de android/ o gateway/, con la misma clave de firma que el APK instalado.
"""

import argparse
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
GRADLE = os.path.join(ROOT, "android", "app", "build.gradle.kts")
RUTAS_ANDROID = ("android", "gateway/server.js", "gateway/extras.js", "gateway/package.json", "gateway/package-lock.json")

_NAME = re.compile(r'(versionName\s*=\s*")(\d+)\.(\d+)\.(\d+)(")')
_CODE = re.compile(r"(versionCode\s*=\s*)(\d+)")


def leer_version(texto: str):
    """(versionName, versionCode) del build.gradle.kts."""
    n, c = _NAME.search(texto), _CODE.search(texto)
    if not n or not c:
        raise ValueError("No se encontró versionName/versionCode en build.gradle.kts")
    return f"{n.group(2)}.{n.group(3)}.{n.group(4)}", int(c.group(2))


def subir_version(texto: str):
    """Sube el parche (0.6.5 -> 0.6.6) y el versionCode (+1). Devuelve (texto nuevo, versionName, versionCode)."""
    nombre, codigo = leer_version(texto)
    mayor, menor, parche = (int(x) for x in nombre.split("."))
    nuevo = f"{mayor}.{menor}.{parche + 1}"
    texto = _NAME.sub(lambda m: f"{m.group(1)}{nuevo}{m.group(5)}", texto, count=1)
    texto = _CODE.sub(lambda m: f"{m.group(1)}{codigo + 1}", texto, count=1)
    return texto, nuevo, codigo + 1


def armar_notas(version: str, commits: list) -> str:
    lineas = [f"Advanced WhatsApp {version} para Android, compilada sola a partir de main.", ""]
    if commits:
        lineas.append("Cambios:")
        lineas += [f"- {c}" for c in commits]
    else:
        lineas.append("Recompilada con los últimos cambios del gateway y la app.")
    lineas += ["", "Se instala desde la app: Ajustes › Actualizaciones › «Actualizar Advanced WhatsApp»."]
    return "\n".join(lineas) + "\n"


def commits_desde(tag: str) -> list:
    rango = f"{tag}..HEAD" if tag else "HEAD"
    try:
        out = subprocess.run(["git", "-C", ROOT, "log", "--no-merges", "--format=%s", "-n", "40", rango, "--",
                              *RUTAS_ANDROID], capture_output=True, text=True, encoding="utf-8", check=True).stdout
    except (OSError, subprocess.CalledProcessError):
        return []
    return [s.strip() for s in out.splitlines() if s.strip() and "[skip ci]" not in s]


def _leer(path):
    with open(path, encoding="utf-8", newline="") as f:
        return f.read()


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("version")
    sub.add_parser("subir")
    p = sub.add_parser("notas")
    p.add_argument("--desde", default="", help="tag del release anterior (android-v…)")
    p.add_argument("--version", default="")
    args = ap.parse_args()

    texto = _leer(GRADLE)
    if args.cmd == "version":
        nombre, codigo = leer_version(texto)
        print(nombre, codigo)
    elif args.cmd == "subir":
        texto, nombre, codigo = subir_version(texto)
        with open(GRADLE, "w", encoding="utf-8", newline="") as f:
            f.write(texto)
        print(nombre, codigo)
    else:
        version = args.version or leer_version(texto)[0]
        sys.stdout.write(armar_notas(version, commits_desde(args.desde)))


if __name__ == "__main__":
    main()
