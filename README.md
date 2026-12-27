# FaroLink

FaroLink transmite la cámara de un teléfono Android a una PC mediante USB. Su modo seguro solicita autorización en la PC antes de abrir la cámara de transmisión. No requiere cuentas, nube ni conexión de red para la sesión. La versión actual es un **prototipo de laboratorio**: la cámara virtual ya se probó con Cámara de Windows, pero las pruebas completas siguen pendientes.

## Alcance y funcionamiento previsto

La versión actual, 0.2.40, se centra en Motorola One Fusion con Android 11 y Windows 11. La PC funciona como host Android Open Accessory (AOA). Android y Desktop intercambian mensajes por USB usando TLS 1.3 con identidades autenticadas; la clave privada Android permanece en Android Keystore y la identidad de Windows se protege con DPAPI para el usuario actual.

1. Abre FaroLink Desktop y genera un QR de un solo uso, con una vigencia de cinco minutos.
2. Abre FaroLink en Android, elige el modo seguro y escanea el QR. Compara la huella mostrada en el teléfono con la de la PC y confírmala solo si coincide.
3. Conecta el teléfono mediante un cable USB-C de datos y acepta el permiso de accesorio USB en Android cuando aparezca.
4. Desktop muestra «¿Permitir la cámara de [nombre del teléfono]?». Pulsa **Permitir** o **Rechazar**. La falta de respuesta durante 60 segundos equivale a rechazar.
5. Tras permitir y conceder el permiso de cámara de Android, el teléfono intenta codificar vídeo H.264 y Desktop intenta mostrarlo. El escáner de QR es un uso local de cámara independiente y se cierra al completar el escaneo.
6. Usa **Detener transmisión** o **Desconectar** para terminar. La aplicación también intenta cerrar la sesión al salir, bloquear el teléfono o perder el cable.

Un dispositivo vinculado vuelve a solicitar autorización en cada sesión salvo que se active expresamente **Recordar este dispositivo**. Se puede revocar el vínculo desde Desktop. FaroLink no pretende guardar imágenes, IP ni tokens QR, y solo guarda vídeo o audio cuando el usuario inicia una grabación en el teléfono; la inspección final de almacenamiento y la validación de los tiempos de cierre siguen pendientes.

El prototipo incorpora una cámara virtual para que aplicaciones de Windows puedan seleccionar FaroLink. Se comprobó video en Cámara de Windows y en una página local abierta en Brave; falta probar aplicaciones de videollamadas. En la prueba, Brave solo pudo abrir la cámara después de cerrar Cámara de Windows, porque Windows reserva cada cámara para una aplicación en modo normal. Consulta la [guía de instalación](docs/INSTALACION.md) si necesitas usarla en dos. La grabación local y su audio están implementados, con las pruebas pendientes que se indican en [Grabación local y audio](#grabación-local-y-audio). El teléfono no aparece como micrófono en Windows. La captura de webcams UVC y Debian quedan fuera de esta versión. USB-C identifica el conector y no garantiza soporte AOA ni transferencia de datos.

Para probar la cámara virtual, abre FaroLink Desktop: la cámara se activa automáticamente. Conecta el teléfono y autoriza la transmisión; después selecciona FaroLink como cámara en la aplicación que quieras usar. Sin una sesión autorizada, la salida debe mostrarse en negro. Windows controla los permisos de acceso de las aplicaciones a la cámara virtual. Al desactivarla o cerrar Desktop deja de estar disponible.

El MSI incluye el registro del componente y su retirada al desinstalar; esta operación requiere validación de instalación y desinstalación en el equipo de laboratorio.

## Estado de las pruebas

| Comprobación | Resultado observado |
| --- | --- |
| Interfaz adaptable 0.2.3 | En el Motorola se comprobaron el inicio y el selector en horizontal, la vista previa junto a los controles, el cambio de cámara, el giro durante la sesión y la parada. Pasaron cinco pruebas instrumentadas, incluidas dos de interfaz; faltan pruebas con texto ampliado y teclado. |
| Compilación 0.2.2 y verificaciones automáticas | APK y MSI compilados; 27 pruebas JVM y tres pruebas nativas aprobadas. `:app:lintDebug` aprobó; `:app:testDebugUnitTest` no contiene pruebas. Las pruebas instrumentadas disponibles se ejecutaron en 0.2.1, no en 0.2.2. |
| Compilación de APK y MSI, pruebas unitarias y arranque nativo de Media Foundation | Aprobadas el 17 de noviembre de 2026 para la compilación `92e6f287d9a8`. |
| Android Keystore y negociación TLS 1.3 de prueba sin red | Aprobadas en Motorola One Fusion, Android 11; no son una prueba USB de extremo a extremo. |
| Instalación y apertura del APK y Desktop 0.2.0 | Aprobadas en el equipo de laboratorio; la actualización del MSI requirió elevación de administrador. |
| Consulta y cambio físico a AOA | Aprobados; el teléfono informó AOA versión 2. |
| Apertura de la interfaz AOA en Windows | Aprobada en el equipo de laboratorio con WinUSB y su GUID; ADB permaneció conectado. |
| Vinculación y autorización reales por USB | El usuario confirmó haber recibido el diálogo y pulsado Permitir y, en otro intento, Rechazar; el registro del intento rechazado no mostró inicio del codificador. Faltan más pruebas de privacidad. |
| Vídeo real por USB | El usuario y la PC observaron vídeo de ambas cámaras. Una sesión posterior se interrumpió con un error TLS; tras corregir la lectura USB, otra sesión se mantuvo activa más de diez minutos. |
| Cámara virtual en Windows | El usuario confirmó video en Cámara de Windows y pantalla negra al detener con 0.2.1; con 0.2.2 confirmó ambas cámaras y orientación horizontal corregida. Brave reprodujo video en una página local después de cerrar Cámara de Windows; la apertura simultánea produjo `NotReadableError`. El 22 de diciembre de 2026 se comprobó que dos lectores en modo compartido reciben imagen a la vez y que Windows rechaza un segundo lector en modo normal. |
| Duración y rendimiento | En 0.2.2 el usuario confirmó diez minutos con video estable y sin congelamientos perceptibles; no se midieron fps ni congelamientos automáticamente. Una sesión anterior registró aproximadamente 18 fps, por debajo de la meta de 20. |
| Parada desde Desktop | El codificador se detuvo después de desconectar. Falta medir el plazo con precisión; una corrección posterior del mensaje de cierre está pendiente de prueba física. |
| Reconexiones, almacenamiento y reinstalación | Pendientes de las pruebas completas. |

Para la interfaz 0.2.3 se modificaron `FaroLinkAndroidApp.kt`, `StreamingCamera.kt` y `QrScannerScreen.kt`; `ResponsiveScreensTest.kt` comprueba que los botones sigan accesibles en espacios reducidos. Se ejecutó `gradlew.bat :protocol:test :desktop:test :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug :desktop:packageMsi --no-daemon --console=plain`, con resultado satisfactorio. Las cinco pruebas instrumentadas se ejecutaron con `adb shell am instrument -w com.farolink.app.test/androidx.test.runner.AndroidJUnitRunner` y pasaron en el Motorola. Las pruebas físicas de texto ampliado y teclado quedan pendientes.

La versión experimental 0.2.8 añade selección de perfiles, medición de FPS, recuperación de calidad y soporte de dimensiones variables en el decodificador y la cámara virtual. Los cambios abarcan Android, Desktop, el protocolo y los componentes nativos. En el Motorola se observaron cerca de 30 FPS de captura y 28–29 recibidos en 1080p/30; 720p/60 falló y se recuperó a 30 FPS. La compatibilidad y estabilidad de 60 FPS siguen sin demostrarse, así como las pruebas prolongadas por perfil y la grabación. Se ejecutaron `:protocol:test`, `:desktop:test`, `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`, `:app:assembleDebugAndroidTest` y `:desktop:packageMsi`, además de tres pruebas nativas y siete pruebas instrumentadas en el Motorola; todas terminaron correctamente. La compilación y las pruebas automáticas no prueban que 60 FPS funcione.

La ruta experimental de superficie para 60 FPS capturó aproximadamente 59 FPS en 1080p; el usuario observó unos 45 FPS enviados y 38,5 recibidos. En 720p observó 59 FPS de captura, pero el cable se desconectó antes de terminar la medición. La prueba de diez minutos, la estabilidad y las pruebas físicas de recuperación tras retirar el cable siguen pendientes. La versión 0.2.10 incorpora una corrección de encuadre de la vista previa y reintentos limitados al recuperar el acceso USB, pendientes de validación física.

En 0.2.12, el usuario confirmó que la vista previa del teléfono funciona correctamente después de corregir la orientación; las mediciones prolongadas y la recuperación USB siguen pendientes.

El MSI de prueba incluye el bridge, libusb y bibliotecas de ejecución C++; el instalador no instala un controlador AOA. El código del host actual reconoce el Motorola de laboratorio. No se ha verificado el funcionamiento con otros modelos ni con equipos Windows limpios.

## Pendientes de desarrollo

La lista distingue lo implementado que falta validar de lo que aún es una propuesta. El detalle y las prioridades están en [pendientes](docs/PENDIENTES.md).

1. **Compatibilidad con más teléfonos Android:** el asistente ya detecta candidatos y comprueba AOA; falta revisar la instalación acotada del controlador y validar distintos fabricantes y versiones.
2. **Cámaras USB UVC:** **Ver webcams USB** muestra en Desktop las que Windows ya reconoce, sin abrirlas ni cambiar su controlador. **Usar** enciende una y la muestra en FaroLink, con los mismos fondos, detección de rostros y cámara virtual que el teléfono. No captura su micrófono. Falta probarlo con una webcam real.
3. **Grabación:** implementada en MP4 en `Películas/FaroLink`, solo por acción explícita del usuario. El cambio de cámara hasta 30 FPS y la grabación a 60 FPS en 640 × 480, 720p y 1080p se probaron con las cámaras reales de un Motorola. Falta la recuperación ante fallos.
4. **Controles de cámara y audio:** la grabación admite el micrófono del teléfono o una entrada de Windows, con silencio; el audio está desactivado hasta que el usuario lo elige. Falta medir los tiempos de parada y validar el audio de Windows y su sincronía.
5. **Fondo virtual:** el desenfoque está implementado en Desktop, desactivado hasta que se elige por primera vez. Se probó con el Motorola, pero falta juzgar el recorte con buena luz. También se puede poner una imagen propia, vista ya con el Motorola.
6. **Reconocimiento de rostros:** implementado en Desktop, desactivado de inicio y probado con una sola persona real. También puede guardar una foto de cada rostro nuevo, si se activa. La edad y el género no están incluidos.

Antes de ampliar funciones se mantienen como prioritarias las pruebas de estabilidad, desconexión y reconexión, privacidad, cámara virtual e instalación en un equipo limpio.

### Avance de controles de cámara

Se añadió un control de zoom para la captura CameraX de hasta 30 FPS, limitado al rango informado por la cámara; al cambiar de cámara se restablece. El código afectado está en `FaroLinkViewModel.kt`, `ZoomLimits.kt`, `StreamingCamera.kt` y `FaroLinkAndroidApp.kt`. La ruta experimental de 60 FPS también permite zoom desde el 22 de diciembre de 2026, probado a 640 × 480 en un Motorola.

Validación: `gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :desktop:packageMsi --no-daemon --console=plain` terminó correctamente, y las pruebas instrumentadas se ejecutaron en el Motorola One Fusion con Android 11 sin fallos. El usuario confirmó en el teléfono y en Desktop que el zoom funciona. No se midieron el encuadre ni la latencia, y las pruebas del zoom no forman parte de este cambio.

### Reconexión tras pérdida USB

Android cierra el canal anterior antes de abrir uno nuevo; Desktop vuelve a intentar la transición a accesorio a intervalos y descarta mensajes de la sesión perdida. Se modificaron `AndroidConnection.kt`, `NativeUsbHost.kt`, `UsbSwitchRetry.kt` y `DesktopViewModel.kt`. `gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --console=plain` terminó correctamente. Queda pendiente comprobar físicamente el retiro y la reconexión del cable y la recuperación de vídeo; para reconectar debe existir previamente un vínculo completado y seleccionarse la reconexión en ambos dispositivos.

### Iconos de acciones

Los controles de conexión, reconexión, cámara, zoom, grabación, micrófono y ajustes usan iconos vectoriales con sus etiquetas de texto. Se modificaron `FaroLinkAndroidApp.kt` y los recursos `app/src/main/res/drawable/ic_action_*.xml` La apariencia en dispositivo queda pendiente de revisión. Los botones principales de Desktop usan los mismos trazos (`DesktopIcons.kt`). El icono de la aplicación y del instalador se dibuja en `AppIcon.kt` y Gradle genera el `.ico` al empaquetar, sin guardar imágenes en el repositorio.

Se ejecutó `gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --console=plain`, con resultado satisfactorio; tras el último ajuste se repitieron las tareas de Android, también satisfactoriamente.

### Grabación local y audio

Android graba un MP4 en `Películas/FaroLink` solo cuando el usuario pulsa **Grabar**; sin esa acción no se guarda audio ni video. La grabación usa CameraX `VideoCapture` (hasta 30 FPS), muestra duración, estado y errores aparte de la transmisión, y se detiene y guarda si termina la sesión o se cambia a un modo sin soporte. El audio puede venir del micrófono del teléfono (pide `RECORD_AUDIO` al elegirlo) o de una entrada de Windows elegida en el teléfono; solo hay una fuente a la vez y se puede silenciar. El audio de la PC viaja por el canal TLS con el protocolo versión 4, se alinea por marcas de tiempo, se rellena con silencio en los huecos y se une al MP4 al detener. Si la fuente remota se pierde, la grabación continúa en silencio y se avisa. Android y Desktop deben actualizarse juntos.

Validación: `gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --console=plain` terminó correctamente. El usuario confirmó en el Motorola One Fusion que la grabación y el audio del micrófono del teléfono funcionan. Pendiente: probar el audio de la PC con altavoces, audífonos con cable e inalámbricos; medir sincronización, niveles, ruido y eco; comprobar el cambio de cámara durante la grabación y la pérdida de la fuente. Un cierre brusco del proceso puede dejar un MP4 sin finalizar.

### Asistente de conexión y detección genérica de teléfonos

Desktop ya no busca solo el Motorola. Lee la lista de dispositivos USB de Windows (sin abrirlos), elige el teléfono si hay uno solo o deja elegir si hay varios, y cambia al modo accesorio de Android con los identificadores del dispositivo elegido. El panel **Asistente de conexión** muestra el dispositivo, el controlador de Windows, si el puerto local de ADB está ocupado y si el teléfono admite AOA (**Comprobar teléfono**, que solo consulta la versión), con una explicación por cada problema. **Cerrar ADB** comprueba que el servicio local responde al protocolo de ADB y solicita su cierre solo al pulsarlo; puede interrumpir otras herramientas de depuración. **Copiar informe** genera un resumen sin números de serie. Los perfiles por fabricante (`CompatibilityProfiles.kt`) son pistas: solo Motorola está verificado; Samsung, Oppo y los demás están sin probar, y cualquier dispositivo USB se puede elegir a mano. Asus y Lenovo no se eligen automáticamente porque sus periféricos de PC comparten identificador. Se modificaron `Main.kt`, `NativeUsbHost.kt`, `NativeUsb.kt`, las fuentes nativas `devices.cpp`, `aoa.hpp`, `jni.cpp`, `diagnostic.cpp` y `CMakeLists.txt`, y se añadieron `UsbDevices.kt`, `CompatibilityProfiles.kt` y `ConnectionAssistant.kt`.

Validación: `gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:connectedDebugAndroidTest --no-daemon --console=plain` terminó correctamente, y `farolink-usb-diagnostic --list` listó los dispositivos reales de la PC. Pendiente: conectar un Samsung y un Oppo y comprobar si admiten AOA; la vinculación con el Motorola a través del asistente y los perfiles de los demás fabricantes no se han verificado en hardware.

### Desenfoque e imagen de fondo

En horizontal, Desktop consulta el modelo dos veces por imagen, la segunda como si la persona estuviera más lejos, para no perder el cuerpo de quien está cerca de la cámara. El contorno de la persona se ajusta a los cambios de color de la imagen y se estabiliza entre fotogramas. Donde el modelo no ve a nadie, el sitio real nunca se descubre, aunque sus colores se parezcan a los de la persona.

**Desenfocar fondo** cambia la vista previa y la cámara virtual, así que lo ven las demás personas en una videollamada. Todo se procesa en la PC, sin red. El teléfono sigue enviando la imagen real por el canal cifrado, y los MP4 que graba conservan el fondo real. Si no se puede separar a la persona, se desenfoca la imagen entera; si tampoco es posible, no se muestra. Tras un fallo, el modelo se vuelve a abrir cada pocos segundos. Una PC lenta muestra menos imágenes, sin acumular retraso.

La elección se recuerda al volver a abrir Desktop, en `%LOCALAPPDATA%\FaroLink\background-blur.txt`. Si ese archivo está dañado, el desenfoque se activa. La intensidad (Normal, Fuerte o Máxima) se elige debajo del interruptor y se guarda en `background-strength.txt`, en la misma carpeta. Con Normal aún se distinguen las formas grandes.

**Fondo con imagen** pone una imagen JPG, PNG o BMP en lugar del sitio, en vez de desenfocarlo; solo puede estar activa una de las dos opciones. La imagen se recorta para llenar el vídeo, sin deformarse. Desktop guarda una copia reducida en `%LOCALAPPDATA%\FaroLink\background-image.jpg`, sin los metadatos de la original; borra ese archivo para quitarla. Si no se puede separar a la persona, solo se ve la imagen elegida. Si falta la copia, se desenfoca el fondo.

Usa ONNX Runtime 1.32.0 (licencia MIT) y el modelo PP-HumanSeg publicado por OpenCV (Apache 2.0). `scripts/build-native.ps1` descarga el modelo y comprueba su hash. El código está en `BackgroundBlur.kt`, `BackgroundStage.kt` y `OnnxPersonSegmenter.kt`; las pruebas y mediciones, en [pendientes](docs/PENDIENTES.md).

### Registro de la cámara virtual

La versión de desarrollo acepta el servidor COM instalado cuando su DLL es idéntica a la incluida en la compilación; conserva el rechazo si falta el registro o la DLL no coincide. Se modificó `desktop/src/main/kotlin/com/farolink/desktop/usb/NativeUsb.kt` y se añadieron pruebas en `VirtualCameraRegistrationTest.kt`. El diagnóstico `native/usb-host/src/camera_diagnostic.cpp`, incorporado a `CMakeLists.txt`, permite consultar la enumeración de FaroLink y abrir su fuente con `--open` sin mostrar otras cámaras.

En el equipo de laboratorio se comprobó que las DLL instalada y de desarrollo tenían el mismo SHA-256, Desktop informó que la cámara virtual estaba activa y `build/native/Release/farolink-camera-diagnostic.exe --open` encontró una cámara FaroLink y abrió su fuente correctamente. Windows agrega un sufijo al nombre de las cámaras virtuales; el diagnóstico contempla ese nombre. También se ejecutaron `gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --console=plain` y `gradlew.bat :desktop:buildUsbNative --no-daemon --console=plain`, con resultado satisfactorio. Queda pendiente confirmar vídeo real en una aplicación de videollamadas y el uso simultáneo entre aplicaciones; esta comprobación no mide la calidad de imagen ni modifica el registro de Windows.

### Interfaz adaptable de Desktop

La pantalla de Desktop permite desplazarse cuando el contenido supera la ventana, reorganiza botones en varias filas y apila los paneles de vinculación y vídeo en anchuras reducidas. El asistente mantiene visibles los teléfonos y cualquier dispositivo seleccionado; los demás USB se pueden mostrar u ocultar. Se modificaron `desktop/src/main/kotlin/com/farolink/desktop/Main.kt` y `desktop/src/main/kotlin/com/farolink/desktop/usb/AssistantDeviceGroups.kt`; `AssistantDeviceGroupsTest.kt` comprueba que los dispositivos adicionales sigan accesibles y que uno seleccionado no desaparezca al contraer la lista.

Se ejecutaron `gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --console=plain` y, después de los últimos ajustes, `gradlew.bat :desktop:test --no-daemon --console=plain`: ambas verificaciones terminaron correctamente. La revisión visual de la ventana de desarrollo confirmó el desplazamiento, el acceso a los diagnósticos y botones del asistente y la expansión de otros dispositivos. Queda pendiente comprobar físicamente todos los tamaños, escalados de texto y estados de vinculación y transmisión.

### Grabación a 60 FPS

A 60 FPS la cámara trasera usa una ruta propia (Camera2) sin el grabador de CameraX, por lo que la grabación estaba desactivada. Ahora `StreamRecorder` guarda en un MP4 de `Películas/FaroLink` el mismo H.264 que se transmite, solo cuando el usuario pulsa **Grabar**, con el micrófono del teléfono (AAC) o el audio de la PC unido al terminar. El formato del codificador se conserva porque el codificador lo informa una sola vez, al arrancar; antes la grabación nunca lo recibía y se quedaba en "Iniciando…" sin poder detenerse. Ahora se pide un fotograma clave al empezar, el botón de detener se muestra desde "Iniciando…", y una grabación sin imagen se cancela a los 6 segundos sin dejar archivo. Se modificaron `FaroLinkViewModel.kt`, `SurfaceStreamingCamera.kt` y `FaroLinkAndroidApp.kt`, y se añadió `StreamRecorder.kt`.

Validación: `gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:connectedDebugAndroidTest --no-daemon --console=plain` terminó correctamente con 13 pruebas instrumentadas en el Motorola One Fusion, incluidas cuatro que alimentan la grabación con un codificador H.264 real: guarda al detener, añade pista de audio con el micrófono, detener antes de recibir imagen no deja archivo y se cancela sola. Con el arreglo del formato quitado, la prueba principal falló con el mismo síntoma. Pendiente: grabar con la cámara real a 60 FPS; la sincronía entre audio y video no está medida; la orientación queda fija al empezar y un cierre brusco puede dejar un MP4 sin finalizar.

## Instalación de laboratorio

La [guía de instalación paso a paso](docs/INSTALACION.md) incluye instrucciones para asistentes y para instalación manual en Android y Windows.

### PC con Windows

1. Obtén el MSI generado en `desktop/build/compose/binaries/main/msi/FaroLink-0.2.40.msi`.
2. Ejecútalo y acepta la solicitud de administrador de Windows si aparece. La actualización de una instalación por equipo puede requerir elevación.
3. Abre **FaroLink** desde Inicio. Comprueba que la ventana indique la versión 0.2.40.
4. Para el Motorola probado se asoció manualmente WinUSB de Microsoft a la interfaz AOA `USB\VID_18D1&PID_2D01&MI_00`. El MSI no instala esa asociación. La configuración concreta se documenta a continuación y todavía no se ha validado en otro equipo.

### Asociación USB del equipo de laboratorio

La interfaz `USB\VID_18D1&PID_2D01&MI_00` pasó de no tener controlador (código 28) a usar `winusb.inf` de Microsoft. En su clave `Device Parameters` se agregó el valor `DeviceInterfaceGUIDs` de tipo `REG_MULTI_SZ`, con el único GUID `{79D82357-D1A6-4CC3-9F32-2D8AD15E5007}`. La interfaz `MI_01` de ADB no se modificó. El ajuste está ligado a esta instancia y puede requerirse de nuevo en otro puerto.

El 22 de diciembre de 2026 se comprobó que la instancia actual del equipo de laboratorio ya no usa ese paquete, sino `superdisplay_aoap.inf`, instalado con SuperDisplay. Desinstalar SuperDisplay puede dejar a FaroLink sin controlador. La reversión siguiente corresponde al ajuste original. Consulta el [diseño de la reparación](docs/DISENO-REPARACION-WINUSB.md).

Para revertirlo, en Administrador de dispositivos localiza solo la interfaz AOA `MI_00`, selecciona **Desinstalar dispositivo** y no retires paquetes compartidos de Microsoft. Con privilegios de administrador, elimina el valor `DeviceInterfaceGUIDs` únicamente si contiene exclusivamente el GUID indicado; no alteres otros valores ni la interfaz ADB. Revisa la instancia exacta antes de actuar.

### Teléfono Android

1. Obtén el APK de depuración en `app/build/outputs/apk/debug/app-debug.apk`. Es una compilación de laboratorio, no una publicación firmada de producción.
2. Instálalo desde Android Studio o, con depuración USB autorizada y Android SDK Platform Tools, ejecuta:

   ```powershell
   adb install -r app\build\outputs\apk\debug\app-debug.apk
   ```

3. Abre **FaroLink**, comprueba la versión y sigue el flujo de vinculación. Si ya tenías una versión firmada con otra clave, lee antes la advertencia de la guía: desinstalarla borra el vínculo. La depuración ADB sirve para instalar y diagnosticar; la sesión FaroLink no se transporta mediante ADB. ADB puede mantener ocupado el dispositivo durante la negociación AOA y debe cerrarse temporalmente para probarla.

Los permisos para instalar APK y para usar la cámara se muestran en Android según la configuración del teléfono. El flujo físico completo aún está pendiente de verificación.

## Compilación y pruebas

En Windows se necesitan Android SDK Platform 37, Gradle con JVM 25, un JDK 17 completo con `jpackage`, Visual Studio 2022 Build Tools con C++, CMake disponible en `PATH` y acceso a las dependencias de desarrollo. `FAROLINK_JDK17` debe apuntar al JDK 17 completo. El script descarga libusb 1.0.29 si hace falta y comprueba su SHA-256.

```powershell
$env:FAROLINK_JDK17 = 'C:\ruta\al\jdk-17'
.\scripts\verify.ps1 -DeviceTests
```

Para la comprobación de Android previa al commit se ejecutó `gradlew.bat :app:lintDebug :app:testDebugUnitTest --no-daemon --console=plain`. Para la compilación 0.2.2 se ejecutó `scripts\verify.ps1` sin `-DeviceTests` para no interrumpir la sesión física.

El teléfono debe estar conectado y autorizado para ejecutar las pruebas instrumentadas. Sin `-DeviceTests`, el comando omite esas pruebas. Los resultados automáticos y artefactos permanecen en directorios `build`; una compilación correcta no sustituye la prueba física. El identificador visible se deriva de las fuentes incluidas en la compilación: recompila e instala ambos artefactos desde el mismo estado antes de comparar resultados.

Antes del primer commit se validó una copia sin imágenes con:

```powershell
.\gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :desktop:packageMsi --no-daemon --console=plain
```

Se compilaron el APK y el MSI; pasaron 26 pruebas JVM y la prueba nativa de inicio de Media Foundation. `lintDebug` terminó con 0 errores y 34 advertencias. La tarea de pruebas unitarias de Android no tenía casos; las pruebas instrumentadas de Keystore se habían ejecutado por separado en el Motorola. El APK limpio conserva los iconos adaptativos XML necesarios para Android 8 o posterior.

### Rostros

**Detectar rostros** cuenta las caras que ve el teléfono y las enmarca en la vista previa, con el nombre de quien esté registrado. Los recuadros no llegan a la cámara virtual. Con un fondo activo, Desktop busca caras aunque esta opción esté apagada, sin reconocerlas ni guardar nada, y solo muestra a quien haya enseñado la suya: así un objeto del cuarto no se confunde con una persona. Mientras hay alguien visible, también muestra lo que aparece de nuevo delante del cuarto, como una mano cerca de la cámara; durante unos 10 segundos podría verse así a otra persona o un objeto. **Registrar persona** pide un nombre y confirmar que la persona está presente y acepta; desde entonces Desktop la reconoce y anota cuándo aparece. Una cara no registrada cuenta como «desconocido» y no se guarda nada de ella, salvo con **Capturar rostros nuevos**. Si hay personas registradas, Desktop calcula también la descripción numérica de los desconocidos para compararla, y la descarta enseguida.

**Capturar rostros nuevos** guarda una foto de la cabeza de cada persona sin registrar, una sola vez mientras la detección siga activa. Se apaga junto con **Detectar rostros**. Necesita verla de frente en varias miradas, alrededor de un segundo. Mientras está activo, la descripción numérica de esas caras se mantiene solo en memoria, para no repetir la foto y poder usar **Poner nombre**; al ponerlo, con el consentimiento de la persona, la foto se borra.

- **Qué se guarda:** nombre, fecha de aceptación, una descripción numérica de la cara y la hora de entrada y salida. Es un dato biométrico. De las personas registradas no se guardan fotos; de las nuevas, solo con la captura activada, hasta 100.
- **Dónde:** en `%LOCALAPPDATA%\FaroLink\faces.dpapi`, y las fotos en la carpeta `faces`, cifrado todo con DPAPI para la cuenta de Windows. No sale de la PC. Desinstalar FaroLink no borra esos archivos: usa antes **Borrar todos los datos de rostros**.
- **Cuánto tiempo:** cada visita y cada foto se borran a los 30 días, o al abrir Desktop si estaba cerrado. Borrar a una persona elimina también su historial.
- **Límites:** puede confundir a personas parecidas o aceptar una foto. No sirve como control de acceso ni de asistencia. El aviso solo se ve en Desktop: informa a quienes estén frente al teléfono y comprueba la ley aplicable antes de usarlo con empleados, clientes o menores.

## Privacidad y límites

El QR contiene un token temporal y una huella de la PC; el token no se guarda deliberadamente. Los vínculos guardan identidades públicas y preferencias de autorización. La clave de Windows protegida con DPAPI está ligada a la cuenta local. Si no se puede abrir el almacén, Desktop informa el error en lugar de iniciar una sesión sin identidad.

La implementación aún requiere auditoría y pruebas físicas: no se garantiza seguridad ni funcionamiento de producción mientras la entrega figure como incompleta. No se debe habilitar el modo de prueba de Windows ni desactivar la verificación de firmas como paso general de instalación.
