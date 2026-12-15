@echo off
setlocal EnableDelayedExpansion

rem Usa el JDK 17 de Adoptium que haya instalado
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-17.0.21.9-hotspot
for /d %%D in ("C:\Program Files\Eclipse Adoptium\jdk-17*") do set "JAVA_HOME=%%D"

if "%ANDROID_HOME%"=="" (
    set ANDROID_HOME=C:\Android\android-sdk
)

cd /d "%~dp0"

set "ADB=%ANDROID_HOME%\platform-tools\adb.exe"

echo === Verificando dispositivo conectado ^(USB o emulador^) ===
"%ADB%" devices

set DEVICE_FOUND=
for /f "skip=1 tokens=1,2" %%a in ('"%ADB%" devices') do (
    if "%%b"=="device" set DEVICE_FOUND=1
)

rem --- Paso 2: si no hay USB, buscar el celular solo en la red (depuracion inalambrica) ---
if not defined DEVICE_FOUND (
    echo.
    echo No hay nada por USB ni emulador. Buscando el celular en la red WiFi...
    set MDNS_ADDR=
    for %%T in (1 2) do (
        if not defined MDNS_ADDR (
            "%ADB%" mdns services > "%TEMP%\playez_mdns.txt" 2>nul
            for /f "tokens=1,2,3" %%a in ('findstr /c:"_adb-tls-connect" "%TEMP%\playez_mdns.txt"') do set MDNS_ADDR=%%c
            if not defined MDNS_ADDR timeout /t 2 /nobreak >nul
        )
    )
    if defined MDNS_ADDR (
        echo Celular encontrado en !MDNS_ADDR!. Conectando...
        "%ADB%" connect !MDNS_ADDR!
        for /f "skip=1 tokens=1,2" %%a in ('"%ADB%" devices') do (
            if "%%b"=="device" set DEVICE_FOUND=1
        )
    ) else (
        echo No se encontro el celular con la busqueda automatica.
    )
)

rem --- Paso 3: respaldo con la direccion guardada en wifi_device.txt ---
if not defined DEVICE_FOUND (
    if exist "wifi_device.txt" (
        set /p WIFI_ADDR=<wifi_device.txt
        echo Probando la direccion guardada !WIFI_ADDR! ...
        "%ADB%" connect !WIFI_ADDR!
        for /f "skip=1 tokens=1,2" %%a in ('"%ADB%" devices') do (
            if "%%b"=="device" set DEVICE_FOUND=1
        )
    ) else (
        echo No existe wifi_device.txt con la IP:puerto del celular.
    )
)

if not defined DEVICE_FOUND (
    echo.
    echo No se encontro ningun dispositivo ^(USB, emulador ni WiFi^). Cancelando.
    echo Revisa que la Depuracion inalambrica este activa y que el celular y la PC esten en el mismo WiFi.
    exit /b 1
)

echo.
echo === Compilando e instalando ===
call gradlew.bat installDebug

if %ERRORLEVEL% EQU 0 (
    echo.
    echo Listo. La app se instalo.
    "%ADB%" shell am start -n com.playez.app/.MainActivity
) else (
    echo.
    echo Algo fallo. Revisa el mensaje de error arriba.
)

endlocal
