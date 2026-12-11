@echo off
chcp 65001 >nul
setlocal EnableExtensions
title Actualizar Advanced WhatsApp

REM Baja la version nueva de Advanced WhatsApp (main de GitHub) en la carpeta de este .bat y la vuelve a abrir.
REM Instala las dependencias solo si cambiaron. Los datos (~/.magsapp) no se tocan.
REM Lo normal es el boton "Actualizar Advanced WhatsApp" de adentro de la app; este .bat queda para emergencias
REM (si la app no abre, o si la app lo llama con /esperar porque hay que reemplazar algo que tiene en uso).

REM Corre desde una copia en TEMP: la actualizacion reemplaza este mismo .bat y cmd lo lee de a pedazos.
set "ESPERAR="
if /i "%~1"=="/copia" (
    cd /d "%~2"
    set "ESPERAR=%~3"
    goto :empezar
)
set "ESPERAR=%~1"
copy /y "%~f0" "%TEMP%\advancedwhatsapp_actualizar.bat" >nul 2>&1
if errorlevel 1 (
    cd /d "%~dp0"
    goto :empezar
)
"%TEMP%\advancedwhatsapp_actualizar.bat" /copia "%~dp0." %1
exit /b

:empezar
echo ============================================================
echo   Actualizar Advanced WhatsApp
echo ============================================================
echo.

REM --- La app no puede estar abierta mientras se actualiza (escucha en el puerto 5015) ---
set "VUELTAS=0"
:esperar_cierre
netstat -ano | findstr /R /C:"127.0.0.1:5015 .*LISTENING" >nul 2>&1
if errorlevel 1 goto :cerrado
if /i not "%ESPERAR%"=="/esperar" goto :abierto
set /a VUELTAS+=1
if %VUELTAS% equ 1 echo Esperando a que Advanced WhatsApp se cierre...
if %VUELTAS% gtr 30 goto :abierto
ping -n 3 127.0.0.1 >nul
goto :esperar_cierre

:abierto
echo Advanced WhatsApp esta abierto en esta PC. Cerralo ^(clic derecho en el icono de la bandeja ^> Salir^)
echo y volve a ejecutar este actualizador.
pause
exit /b 1

:cerrado
REM El puerto se libera antes que el proceso: unos segundos mas para que suelte sus archivos
if /i "%ESPERAR%"=="/esperar" ping -n 6 127.0.0.1 >nul

if not exist ".git" (
    echo Esta carpeta no vino de GitHub: no se puede actualizar con este .bat.
    pause
    exit /b 1
)
set "GIT=git"
where git >nul 2>&1
if %errorLevel% neq 0 set "GIT=%ProgramFiles%\Git\cmd\git.exe"
if not "%GIT%"=="git" if not exist "%GIT%" (
    echo No hay Git en esta PC. Instalalo ^(winget install Git.Git^) y volve a probar.
    pause
    exit /b 1
)

copy /y requirements.txt "%TEMP%\advancedwhatsapp_requirements_antes.txt" >nul 2>&1
echo Bajando la version nueva de GitHub...
"%GIT%" fetch origin main
if errorlevel 1 (
    echo.
    echo No se pudo conectar con GitHub. Advanced WhatsApp queda como estaba.
    pause
    exit /b 1
)
"%GIT%" merge --ff-only FETCH_HEAD
if not errorlevel 1 goto :dependencias
REM No se pudo avanzar: archivos cambiados a mano. Si no hay commits propios sin subir y estamos en main,
REM se guardan esos cambios con git stash y se deja la carpeta igual a main. Si no, no se toca nada.
"%GIT%" merge-base --is-ancestor HEAD FETCH_HEAD
if errorlevel 1 (
    echo.
    echo Esta carpeta tiene commits propios que no estan en GitHub: no se pisan.
    pause
    exit /b 1
)
for /f "delims=" %%r in ('"%GIT%" rev-parse --abbrev-ref HEAD') do set "RAMA=%%r"
if /i not "%RAMA%"=="main" (
    echo.
    echo Hay archivos cambiados sin commitear en la rama "%RAMA%": no se pisan.
    pause
    exit /b 1
)
echo Hay archivos cambiados en esta carpeta: se guardan aparte ^(git stash^) y se deja la app igual a GitHub.
"%GIT%" stash push -u -m "Advanced WhatsApp: cambios locales antes de actualizar" >nul 2>&1
"%GIT%" reset --hard FETCH_HEAD
if errorlevel 1 (
    echo No se pudo actualizar desde GitHub. Advanced WhatsApp queda como estaba.
    pause
    exit /b 1
)

:dependencias
REM --- Dependencias, solo si cambiaron ---------------------------------------
fc /b requirements.txt "%TEMP%\advancedwhatsapp_requirements_antes.txt" >nul 2>&1
if %errorLevel% equ 0 goto :abrir
echo Cambiaron las dependencias: instalandolas ^(puede tardar unos minutos^)...
python -m pip install -r requirements.txt
if %errorLevel% neq 0 (
    echo.
    echo Hubo un error instalando las dependencias. Revisa la conexion a internet y volve a probar.
    pause
    exit /b 1
)

:abrir
echo.
echo Listo. Abriendo Advanced WhatsApp...
call "%CD%\INICIAR_ADVANCEDWHATSAPP.bat"
exit /b 0
