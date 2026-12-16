# FaroLink: pendientes y plan de validación

Actualizado el 15 de diciembre de 2026. Referencia: código y documentación locales, último commit `adff56a`, con cambios de pruebas sin confirmar. Este documento es una fotografía del estado, no un resultado de pruebas nuevas. Las prioridades propuestas no son fechas ni asignaciones de personas.

## Estado actual

- **Conexión y vídeo:** transmisión USB cifrada y autorización por sesión implementadas. El Motorola One Fusion con Android 11 ha mostrado vídeo en Windows; la estabilidad y reconexión de las últimas modificaciones requieren pruebas físicas.
- **Cámara virtual:** se observó vídeo en Cámara de Windows y en Brave por separado. La apertura simultánea produjo un error y aún no está resuelta o validada en videollamadas.
- **Controles y grabación:** existen cambio de cámara, zoom en la ruta CameraX y grabación MP4 local por acción explícita. El micrófono del teléfono fue confirmado por el usuario; se implementaron audio desde Windows y grabación en la ruta experimental de 60 FPS, todavía pendientes de las pruebas físicas indicadas abajo.
- **Compatibilidad:** hay asistente de conexión y detección de candidatos Android; Motorola es el único equipo documentado como probado. La compatibilidad depende de AOA, controladores y hardware.
- **Documentación:** el README contiene afirmaciones antiguas que dicen que la grabación y el audio no existen, aunque sus secciones posteriores describen su implementación. Es necesario reconciliarlas sin eliminar resultados históricos.

## Prioridad 1: seguridad y funcionamiento básico

- [ ] **Vinculación y privacidad.** Probar vinculación inicial, huella incorrecta, QR vencido, rechazo, vencimiento de autorización y revocación. Resultado esperado: la cámara y el audio no se inician sin autorización; un vínculo revocado no reconecta.
- [ ] **Pérdida y reconexión USB.** Retirar y reconectar el cable durante una sesión, probar el botón de reconexión en ambos dispositivos y repetir con y sin autorización recordada. Resultado esperado: se detiene la captura, desaparece el último fotograma y se solicita permiso cuando corresponde; el vídeo vuelve solo tras una conexión autorizada.
- [ ] **Parada y almacenamiento.** Probar detener, bloquear el teléfono y cerrar Desktop; medir tiempos de parada. Inspeccionar almacenamiento antes y después de una sesión sin grabar y tras iniciar y detener una grabación. Resultado esperado: no se guardan medios sin pulsar Grabar y la grabación solicitada se conserva según lo indicado en pantalla.
- [ ] **Instalación y retirada.** En una PC Windows de prueba, verificar instalación, actualización y desinstalación del MSI, registro y retirada de la cámara virtual y funcionamiento de otros dispositivos USB. Confirmar el procedimiento WinUSB de AOA sin sustituir controladores ajenos.

## Prioridad 2: terminar y validar cámara y audio

- [ ] **Grabación y cambio de cámara.** Comprobar que cambiar entre frontal y trasera durante una grabación mantenga un solo MP4, como se solicitó. Si actualmente se detiene al cambiar de modo o dispositivo, completar la continuidad y probar recuperación ante fallo, sin espacio y cierre inesperado.
- [ ] **Grabación a 60 FPS.** Probar cámara real, inicio, parada, audio, orientación y reproducción del MP4. Repetir durante al menos diez minutos y medir FPS, interrupciones y sincronía; la grabación con codificador de prueba no sustituye esta comprobación.
- [ ] **Audio de Windows.** Grabar usando micrófono integrado y audífonos disponibles, con cable e inalámbricos. Probar selección, silencio, desconexión de fuente y recuperación; medir desfase audio/vídeo, saturación, nivel de ruido y eco. Registrar condiciones y resultados antes de establecer límites aceptables.
- [ ] **Rendimiento y zoom.** Medir captura, envío y recepción en perfiles 720p y 1080p disponibles; probar zoom y cambio de cámara en orientación vertical y horizontal. El zoom de la ruta experimental de 60 FPS está pendiente.
- [ ] **Cámara virtual en aplicaciones.** Probar al menos una aplicación de videollamadas, imagen negra al detener y apertura desde dos aplicaciones. Investigar el error de apertura simultánea antes de afirmar que se admite.
- [ ] **Interfaz y accesibilidad.** Revisar los iconos y controles en el Motorola, texto ampliado, teclado y orientación; ejecutar la prueba instrumentada de los botones de grabación y silencio. Los iconos de Desktop siguen pendientes.

## Prioridad 3: ampliar compatibilidad y funciones

- [ ] **Otros Android.** Probar el asistente y la conexión completa en otros fabricantes y versiones, documentando soporte AOA, permisos, controlador, perfiles, reconexión y limitaciones por dispositivo. El asistente de detección no garantiza compatibilidad universal.
- [ ] **Webcams UVC.** Implementar enumeración, selección y captura de cámaras reconocidas por Windows usando su controlador de clase. El proveedor actual muestra la guía, pero no enumera cámaras.
- [ ] **Controles futuros.** Diseñar captura de fotografías y fondo virtual; validar permisos, selección de imágenes, rendimiento y resultado al fallar la segmentación.
- [ ] **Reconocimiento de rostros.** Mantener en fase de definición: decidir si se busca detección de presencia o identificación de personas y evaluar consentimiento, procesamiento y almacenamiento antes de implementar.
- [ ] **Micrófono virtual de Windows.** Permanece pausado por decisión del usuario. Hasta que se retome, el audio del celular no aparece como entrada de micrófono en aplicaciones de videollamadas.
- [ ] **Documentación y distribución.** Actualizar el README y la guía de instalación para distinguir funciones implementadas, experimentales y verificadas; definir firmado, versión de publicación y compatibilidad antes de distribuir como producto terminado.

## Registro de cada prueba

### Inicio de validación: reconexión y privacidad

- **15 de diciembre de 2026:** se ejecutó `gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest --rerun-tasks --no-daemon --console=plain` con resultado satisfactorio: 71 pruebas, sin fallos ni omisiones. Incluyen rechazo de cámara, QR vencido, identidad incorrecta, revocación, mensajes de sesiones anteriores y reconexión simulada. Se compiló además el APK con `gradlew.bat :app:assembleDebug --no-daemon --console=plain`.
- **Alcance:** esas pruebas no confirman la reconexión física, los tiempos de parada ni la ausencia de archivos tras una sesión real. El Motorola One Fusion fue detectado y se actualizó el APK conservando sus datos; ADB se detuvo para liberar el USB. Las casillas de prioridad 1 siguen abiertas hasta registrar los resultados físicos.
- **Permitir, prueba física:** el usuario informó que pulsó Permitir y que la cámara funciona. La PC mostró la compilación `f8252b53c6e9` y Windows detectó el teléfono en modo accesorio AOA. Esta observación no valida todavía Rechazar ni la reconexión después de retirar el cable.
- **Rechazo y reconexión, prueba física:** el usuario informó que las pruebas solicitadas pasaron. No se registraron tiempos ni detalles sobre la autorización recordada; esas variantes y las demás comprobaciones de privacidad siguen pendientes.
- **Detener transmisión desde Android, prueba física:** el usuario informó que pulsó Detener transmisión y que la cámara se apagó. No se midió el tiempo de parada ni se confirmó por separado el estado del último fotograma en Desktop.
- **Bloqueo y almacenamiento sin grabar, prueba física:** el usuario informó que pasó la prueba indicada: bloquear el teléfono durante la transmisión y comparar la carpeta de FaroLink antes y después de una sesión sin pulsar Grabar. No se registró un tiempo de parada ni se inspeccionaron de forma independiente todos los posibles directorios y cachés.
- **Cierre de Desktop, prueba física:** el usuario informó que la transmisión se detuvo al cerrar la ventana de FaroLink Desktop. No se midió el tiempo ni se confirmó por separado el indicador de cámara del teléfono.
- **Caché privada tras la prueba:** `adb shell run-as com.farolink.app ls -1 cache` permitió contar los archivos del nivel principal con prefijo `farolink-` y extensión `.mp4`, `.raw`, `.aac` o `.h264`: cero. No se leyeron ni borraron archivos. Es una comprobación puntual posterior, no una comparación previa/posterior ni una inspección recursiva de todas las ubicaciones del sistema.
- **Autorización recordada, prueba física:** el usuario informó que la prueba solicitada pasó. No se midieron tiempos ni se documentó una nueva pérdida física de cable durante este caso; la prueba de revocación sigue pendiente.
- **Validación antes del commit:** `gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --console=plain` terminó correctamente; varias tareas estaban actualizadas. Las pruebas instrumentadas no se ejecutaron en esta pasada.
- **Validación adicional previa a los commits de interfaz y cámara:** `gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :desktop:packageMsi --no-daemon --console=plain` terminó correctamente; compiló el MSI y pasó las tres pruebas nativas. Varias tareas estaban actualizadas y las pruebas instrumentadas solo se compilaron, no se ejecutaron.

Para cada caso, anotar fecha, compilación en Android y Desktop, dispositivo, pasos, resultado esperado y observado, comandos usados y limitaciones en documentación Markdown. No incluir imágenes, audio, vídeo, tokens, huellas completas ni datos personales. No marcar una casilla como aprobada solo porque compile o porque haya pasado una prueba anterior de otra versión.

La validación automatizada disponible incluye `gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --console=plain`; las pruebas instrumentadas y físicas requieren un teléfono conectado y no se ejecutaron al elaborar este documento. Consulta [README](../README.md) y [guía de instalación](INSTALACION.md) para la evidencia y requisitos existentes.
