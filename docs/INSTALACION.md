# Instalación de FaroLink en Android y Windows

Guía para una persona o un asistente que prepara el entorno de laboratorio. El **MSI se instala en Windows** y el **APK, en Android**. La versión de referencia es 0.2.32.

## Antes de empezar

- **Controlador USB:** el MSI no instala el controlador que FaroLink necesita para comunicarse con el teléfono. En una PC nueva, la aplicación se abre, pero es probable que no conecte. Consulta [Controlador USB](#controlador-usb).
- **Equipos probados:** solo una PC con Windows 11 y un Motorola One Fusion con Android 11. No se ha comprobado en una PC limpia ni con otros teléfonos.
- **Compilaciones de laboratorio:** el MSI no está firmado y el APK es de depuración. Windows puede mostrar una advertencia de editor desconocido.

Si ya tienes el MSI y el APK, pasa a [Instalar en Windows](#2-instalar-en-windows).

## Requisitos

Para usar FaroLink:

- Windows 11 y permiso de administrador para instalar.
- Un teléfono con Android 8 o posterior, compatible con Android Open Accessory (AOA).
- La depuración USB activada en el teléfono. Por ahora es necesaria para conectar, no solo para instalar.
- Un cable USB de datos. La transmisión no usa red.

Para compilar:

- Android SDK con Platform 37 y Platform Tools. Gradle lo localiza con `sdk.dir` en `local.properties`, que crea Android Studio, o con la variable `ANDROID_HOME`.
- JDK 17 completo, con `jpackage`.
- JVM 25 para el daemon de Gradle. Gradle intenta descargarla si no la encuentra.
- Visual Studio 2022 Build Tools con C++ y CMake.
- Conexión a internet la primera vez, para descargar dependencias.

## 1. Compilar y comprobar

Abre PowerShell en la raíz del repositorio. Las variables siguientes solo afectan a esa ventana.

1. Indica la ruta del JDK 17:

   ```powershell
   $env:FAROLINK_JDK17 = 'C:\ruta\al\jdk-17'
   ```

2. Si `cmake --version` no responde, añade el CMake que incluye Visual Studio:

   ```powershell
   $vs = & "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe" -latest -products * -property installationPath
   $env:PATH = "$vs\Common7\IDE\CommonExtensions\Microsoft\CMake\CMake\bin;$env:PATH"
   ```

3. Compila y ejecuta las pruebas:

   ```powershell
   .\gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :desktop:packageMsi --no-daemon --console=plain
   ```

El resultado debe terminar con `BUILD SUCCESSFUL`. La compilación de Desktop ejecuta también las pruebas nativas. Los archivos generados son:

- Windows: `desktop\build\compose\binaries\main\msi\FaroLink-0.2.32.msi`
- Android: `app\build\outputs\apk\debug\app-debug.apk`

Si vas a entregarlos, genera ambos desde el mismo estado del código y anota su huella con `Get-FileHash -Algorithm SHA256`.

## 2. Instalar en Windows

1. Cierra FaroLink Desktop y cualquier aplicación que esté usando su cámara virtual.
2. Ejecuta el MSI, sigue el asistente hasta el final y acepta el permiso de administrador. Si no ves la petición, busca un escudo parpadeando en la barra de tareas:

   ```powershell
   Start-Process .\desktop\build\compose\binaries\main\msi\FaroLink-0.2.32.msi
   ```

3. Abre **FaroLink** desde Inicio. El título de la ventana debe empezar por **FaroLink Desktop 0.2.32**.

**Actualizar:** instala un MSI con una versión superior; reemplaza a la anterior. Los teléfonos vinculados se guardan aparte, en `%LOCALAPPDATA%\FaroLink`. En la actualización de 0.2.12 a 0.2.13 se conservaron.

**Usar una webcam USB:** en la pantalla de inicio, pulsa **Ver webcams USB** y **Usar** junto a la cámara. Si otra aplicación la tiene abierta, ciérrala antes. **Desconectar** la apaga.

**Versiones distintas en la PC y el teléfono:** no hace falta actualizar ambas a la vez. Desde la 0.2.26, si dejan de ser compatibles, el mensaje dice cuál actualizar.

**Error 1638:** ya hay otra compilación instalada con la misma versión. No desinstales ni borres datos: genera un MSI con una versión superior.

## 3. Instalar en Android

> **Si FaroLink ya está instalado en el teléfono:** un APK compilado en otra PC suele tener otra firma, y Android lo rechaza con `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. Desinstalar la aplicación anterior borra su vínculo con la PC. Conserva la que tienes si funciona, o compila con la misma clave.

1. En el teléfono, activa las opciones de desarrollador y la **depuración USB**. La ubicación depende del fabricante.
2. Conecta el cable, desbloquea el teléfono y acepta la huella de la PC cuando Android la muestre.
3. Instala el APK. Si `adb` no está en `PATH`, usa la ruta completa a `platform-tools\adb.exe` del Android SDK:

   ```powershell
   adb devices
   adb install -r app\build\outputs\apk\debug\app-debug.apk
   ```

   `adb devices` debe mostrar el teléfono como `device`, y la instalación debe responder `Success`. Si aparece `unauthorized`, acepta la depuración en el teléfono.
4. Abre **FaroLink** en Android y comprueba la versión.

También puedes copiar el APK al teléfono y abrirlo allí, con los permisos de instalación que pida Android.

ADB solo sirve para instalar y diagnosticar; no transporta el vídeo. Mientras está abierto puede bloquear la conexión de FaroLink, y el paso siguiente explica cómo cerrarlo.

## 4. Vincular el teléfono

1. Conecta el teléfono y abre FaroLink en ambos equipos.
2. En la PC, pulsa **Restablecer conexión**. Cierra ADB, lo que también corta otras aplicaciones que lo estén usando, y conserva los teléfonos vinculados.
3. En la PC, pulsa **Vincular teléfono** (o **Vincular otro teléfono**) para mostrar el QR. Vence en 5 minutos.
4. En el teléfono, pulsa **Vincular una PC** (o **Vincular otra PC**) y **Usar modo seguro**, concede el permiso de cámara y escanea el QR.
5. Compara la huella completa con la de la PC. Pulsa **Coincide, conectar** solo si son iguales. Acepta el acceso al accesorio USB si Android lo pide.
6. En la PC, pulsa **Permitir**. La transmisión no empieza antes. Si activas **Recordar este dispositivo**, las próximas conexiones de ese teléfono se autorizan sin preguntar.

**Para comprobarlo:** el vídeo debe verse en la PC. Pulsa **Detener transmisión** en el teléfono; la imagen y el indicador de cámara deben apagarse.

### Volver a conectar

Conectar el cable no basta para recuperar el vídeo:

1. En la PC, pulsa **Restablecer conexión** y después **Reconectar teléfono vinculado**.
2. En el teléfono, pulsa **Reconectar con PC vinculada**. Si hay varias, pulsa **Reconectar con** el nombre de la PC que tiene el cable.

### Usar el teléfono con varias PC

Vincula cada PC una vez con su propio QR; las anteriores se conservan. El teléfono las llama «PC 1», «PC 2» y así sucesivamente: usa **Cambiar nombre** para distinguirlas. Solo se conecta a una a la vez. Requiere la aplicación de Android 0.2.19 o posterior; las anteriores recuerdan una sola PC.

### Quitar un vínculo

En la PC, busca el teléfono en **Teléfonos vinculados** y pulsa **Olvidar**. En el teléfono, usa **Olvidar PC** debajo de la PC correspondiente; las demás se conservan. Para volver a conectar hará falta otro QR.

## 5. Usar FaroLink como cámara

1. En la PC, activa el interruptor **Cámara virtual** si está apagado.
2. En la aplicación de Windows o en el navegador, elige la cámara **FaroLink**.

Windows permite por defecto una sola aplicación por cámara. Si la segunda no puede abrir FaroLink, cierra la primera. Las versiones recientes de Windows 11 tienen la opción **Permitir que varias aplicaciones usen la cámara al mismo tiempo**, en **Configuración > Bluetooth y dispositivos > Cámaras > opciones avanzadas**; no se ha comprobado con la cámara virtual de FaroLink.

Los perfiles de 60 FPS son experimentales.

## Si no conecta

En la PC, busca **Asistente de conexión**, pulsa **Ver diagnóstico** y después **Actualizar**. Explica el estado de ADB y del controlador sin cambiar nada en Windows, y **Copiar informe** reúne los datos para pedir ayuda, con el historial de conexión desde que abriste FaroLink. Si el vídeo se congela, pulsa **Desconectar** y copia el informe antes de cerrar la ventana: el historial no se guarda en disco.

| Qué ocurre | Qué hacer |
| --- | --- |
| Acceso denegado o ADB abierto | Pulsa **Restablecer conexión** y conecta enseguida. Algunos programas, como SuperDisplay, vuelven a abrir ADB a los pocos segundos. |
| Falta WinUSB o el controlador | Consulta [Controlador USB](#controlador-usb). |
| El teléfono solo aparece para transferir archivos | Activa la depuración USB. |
| La grabación con audio de la PC queda en silencio | Haz la prueba hablando: algunos micrófonos eliminan el ruido y no entregan nada cuando nadie habla. Si la voz tampoco se graba, comprueba el micrófono con otra aplicación, por ejemplo Grabadora de sonidos. Si tampoco se oye, revisa en Windows las mejoras de audio y el controlador del micrófono. |
| Errores 31, 121, 433 o 1167 | Se cortó la comunicación. Revisa el cable y sigue [Volver a conectar](#volver-a-conectar). |
| «FaroLink Desktop ya está abierto» | Usa la ventana que ya tienes. Si la acabas de cerrar, espera unos segundos y pulsa **Reintentar**. |

No cierres procesos que no reconozcas ni cambies controladores para probar.

## Controlador USB

FaroLink necesita que Windows asocie un controlador compatible con WinUSB a la interfaz `USB\VID_18D1&PID_2D01&MI_00`, que aparece cuando el teléfono entra en modo accesorio.

- **En la PC de laboratorio** se usa el controlador que instaló SuperDisplay. Desinstalar ese programa puede impedir la conexión.
- **En otra PC** no hay todavía una instalación automática. El ajuste manual que se hizo originalmente y su reversión están en la sección «Asociación USB del equipo de laboratorio» del [README](../README.md). El [diseño de la reparación](DISENO-REPARACION-WINUSB.md) describe la solución prevista.

No modifiques `MI_01`, que corresponde a ADB, ni desactives la comprobación de firmas de Windows.

## Pruebas instrumentadas opcionales

Se ejecutan en el teléfono, con ADB autorizado. Abren pantallas y usan los datos de la aplicación instalada, así que es preferible un teléfono de pruebas. El APK de la aplicación y el de pruebas deben tener la misma firma.

```powershell
adb install -r -t app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
adb shell am instrument -w com.farolink.app.test/androidx.test.runner.AndroidJUnitRunner
```

El resultado debe terminar en `OK`. Estas pruebas no sustituyen la comprobación física de la conexión, la orientación o el rendimiento.
