# Instalación de FaroLink en Android y Windows

Guía para una persona o un asistente que prepara el entorno de laboratorio. El **APK se instala en Android**; en Windows se instala el **MSI**. La versión de referencia es 0.2.14. Este procedimiento no valida otros teléfonos ni una distribución pública.

## Requisitos

- Windows 11, un teléfono Android 8 o posterior compatible con Android Open Accessory y un cable USB de datos. Las pruebas físicas se realizaron con un Motorola One Fusion con Android 11.
- Para compilar: Android SDK Platform 37 y Platform Tools, JVM 25 para el daemon de Gradle, JDK 17 completo con `jpackage`, Visual Studio 2022 Build Tools con C++, CMake y las dependencias del proyecto. La compilación puede necesitar conexión para descargar herramientas; la transmisión no usa red.
- Abre PowerShell en la raíz del repositorio. Configura `FAROLINK_JDK17` con la ruta local del JDK 17; no cambies variables globales del sistema.

## 1. Compilar y comprobar

```powershell
$env:FAROLINK_JDK17 = 'C:\ruta\al\jdk-17'
.\gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :desktop:packageMsi --no-daemon --console=plain
```

Comprueba que Gradle termina con `BUILD SUCCESSFUL`. La compilación de Desktop ejecuta también las pruebas nativas. Los artefactos resultantes son:

- Android: `app\build\outputs\apk\debug\app-debug.apk`.
- Windows: `desktop\build\compose\binaries\main\msi\FaroLink-0.2.14.msi`.

El APK de depuración y el MSI son para laboratorio; no son instaladores firmados para una distribución pública. Genera ambos desde el mismo estado del código. Para compararlos o entregarlos, consulta `Get-FileHash -Algorithm SHA256` sobre cada archivo.

## 2. Instalar en Windows

1. Cierra FaroLink Desktop y cualquier aplicación que esté usando la cámara virtual.
2. Ejecuta `desktop\build\compose\binaries\main\msi\FaroLink-0.2.14.msi` y sigue el asistente. Acepta la elevación de Windows cuando corresponda.
3. Abre **FaroLink** desde el menú Inicio y comprueba que indica la versión 0.2.14. Si se requiere iniciarlo desde PowerShell, usa `Start-Process 'C:\Program Files\FaroLink\FaroLink.exe'` cuando esa sea la ruta instalada.
4. Si Windows Installer informa que ya existe otra compilación con la misma versión (error 1638), no desinstales ni elimines datos automáticamente. Revisa la instalación y genera una versión de actualización superior antes de reinstalar.

El MSI instala la aplicación y el componente de cámara virtual, pero **no instala el controlador AOA**. En el equipo de laboratorio se asoció WinUSB de Microsoft a `USB\VID_18D1&PID_2D01&MI_00` y se configuró su identificador de interfaz; actualmente usa el controlador de accesorio que instala SuperDisplay, por lo que desinstalar ese programa puede impedir la conexión. FaroLink requiere por ahora la depuración USB activada en el teléfono. Los detalles y la reversión están en la sección «Asociación USB del equipo de laboratorio» del README. No modifiques `MI_01`, no desactives la comprobación de firmas y no supongas que otro equipo tiene la misma asociación.

## 3. Instalar en Android

1. Conecta el teléfono con el cable de datos, desbloquéalo y habilita la depuración USB si vas a usar ADB. Acepta en el teléfono la huella de la PC cuando Android la muestre.
2. Localiza `adb.exe` en `platform-tools` del Android SDK. Si está en `PATH`, ejecuta:

   ```powershell
   adb devices
   adb install -r app\build\outputs\apk\debug\app-debug.apk
   ```

   `adb devices` debe mostrar el teléfono como `device` y la instalación debe responder `Success`. Si aparece `unauthorized`, confirma la depuración en el teléfono. La opción `-r` actualiza sin borrar deliberadamente los datos de la aplicación.
3. Abre **FaroLink** en Android y comprueba la versión y el identificador de compilación frente a Desktop. Concede el permiso de cámara cuando lo solicite el flujo de la aplicación.
4. Antes de probar AOA, si ADB mantiene ocupado el USB, detén su servidor con `adb kill-server`. Esto también finaliza otras sesiones ADB activas; coordínalo si se están utilizando. ADB sirve para instalación y diagnóstico, no transporta el vídeo de FaroLink.

También puedes transferir el APK al teléfono e instalarlo manualmente siguiendo los permisos de instalación que muestre Android.

## 4. Vincular y verificar

1. Abre FaroLink Desktop y FaroLink en el teléfono. En Desktop elige **Modo seguro FaroLink**; en Android escanea el QR antes de que caduque.
2. Compara la huella que muestra Android con la de la PC y confírmala solo si coincide. Acepta el permiso de accesorio USB si Android lo solicita.
3. En Desktop, selecciona **Permitir** o **Rechazar**. La cámara de transmisión solo debe iniciarse después de permitir. Para una PC ya vinculada, usa los botones de reconexión y vuelve a autorizar salvo que hayas activado explícitamente la autorización recordada.
4. Comprueba la vista previa y el vídeo en Desktop. Si se utiliza la cámara virtual, selecciona **FaroLink** en la aplicación de Windows o en el navegador. Prueba **Detener transmisión** y verifica que el vídeo desaparece.

   Windows permite por defecto una sola aplicación por cámara. Si la segunda no puede abrir FaroLink, cierra la primera. Las versiones recientes de Windows 11 tienen la opción **Permitir que varias aplicaciones usen la cámara al mismo tiempo**, en **Configuración > Bluetooth y dispositivos > Cámaras > opciones avanzadas**; no se ha comprobado con la cámara virtual de FaroLink.

Si aparece un error de acceso USB, cierra las aplicaciones que puedan usar el dispositivo y revisa el controlador y la conexión. FaroLink reintenta el acceso durante un tiempo limitado; no se deben cerrar procesos ajenos ni modificar controladores de forma automática. Las opciones de 60 FPS son experimentales: se deben comparar los FPS de captura, codificación, envío y recepción; las pruebas prolongadas y la recuperación tras desconectar el cable aún están pendientes.

## 5. Pruebas instrumentadas opcionales

Con el Motorola conectado y ADB autorizado, instala el APK de pruebas y ejecuta:

```powershell
adb install -r -t app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
adb shell am instrument -w com.farolink.app.test/androidx.test.runner.AndroidJUnitRunner
```

Comprueba que el resultado termine en `OK` y registra por separado las pruebas físicas de conexión, rechazo, orientación y rendimiento. Las pruebas instrumentadas no demuestran por sí mismas que una transmisión de 60 FPS sea estable.
