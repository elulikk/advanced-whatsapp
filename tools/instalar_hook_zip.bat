@echo off
REM Instala en este repositorio el hook de Git que, despues de cada commit, arma el zip de Advanced WhatsApp para
REM instalar a mano (tools\zip_de_commit.sh) y deja solo los ultimos 3 en dist\.
REM Los hooks no viajan con el repo: se corre una vez en cada PC donde se commitea.
cd /d "%~dp0.."
if not exist ".git" (
    echo Esta carpeta no es un repositorio de Git.
    pause
    exit /b 1
)
copy /y "tools\git-hooks\post-commit" ".git\hooks\post-commit" >nul
if errorlevel 1 (
    echo No se pudo instalar el hook.
    pause
    exit /b 1
)
echo Listo: despues de cada commit queda el zip en dist\ ^(los ultimos 3^).
