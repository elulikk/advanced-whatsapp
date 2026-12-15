#!/bin/sh
# Arma dist/AdvancedWhatsapp_<fecha>_<commit>.zip con lo commiteado (sin datos, claves ni config.ini: solo lo que está
# en Git) y deja solo los ZIPS_GUARDADOS más nuevos. Sirve para instalar Advanced WhatsApp a mano en una PC sin
# GitHub: se descomprime y se ejecuta INSTALAR_DEPENDENCIAS.bat; después el botón «Actualizar» sigue funcionando
# aunque no haya Git (baja el zip de main). dist/ está en .gitignore: nunca se sube.
# Lo corre el hook post-commit (tools/instalar_hook_zip.bat lo instala); también se puede correr a mano.
ZIPS_GUARDADOS=3

raiz=$(git rev-parse --show-toplevel) || exit 0
cd "$raiz" || exit 0
mkdir -p dist
nombre="dist/AdvancedWhatsapp_$(date +%Y%m%d-%H%M)_$(git rev-parse --short HEAD).zip"
if git archive --format=zip --prefix=AdvancedWhatsapp/ -o "$nombre" HEAD; then
    echo "[Advanced WhatsApp] Zip para instalar a mano: $nombre"
else
    echo "[Advanced WhatsApp] No se pudo armar el zip del commit (el commit quedó hecho igual)." >&2
    rm -f "$nombre"
fi
# Los más viejos se borran (orden por fecha de modificación, el más nuevo primero). No toca los de build_portable.py
ls -t dist/AdvancedWhatsapp_*.zip 2>/dev/null | tail -n +$((ZIPS_GUARDADOS + 1)) | while read -r viejo; do
    rm -f "$viejo"
done
exit 0
