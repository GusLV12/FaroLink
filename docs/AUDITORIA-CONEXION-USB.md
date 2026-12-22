# Auditoría de las pruebas de conexión USB

## Objetivo y cambios

Reducir los fallos observados al conectar teléfonos Android a FaroLink en Windows, sin sustituir controladores ni modificar automáticamente el registro. La implementación agrupa funciones USB cuando su padre físico inmediato comparte el identificador, rechaza la selección ambigua de teléfonos con el mismo VID/PID y busca los GUID existentes de la función AOA WinUSB. Antes de abrir una ruta verifica la identidad exacta de la función y rechaza varias instancias; si una ruta falla prueba otra de la misma instancia.

El botón de cierre de ADB verifica primero que el servicio local responda al protocolo de ADB y después solicita su cierre. La operación requiere una acción explícita y comprueba que el puerto quede libre. Una respuesta de protocolo compatible no demuestra quién es el propietario del proceso. El indicador del puerto ocupado se presenta como una posibilidad de conflicto, no como una causa comprobada.

## Evidencia y alcance

- **Verificación antes del commit:** `gradlew.bat :protocol:test :desktop:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :desktop:packageMsi --no-daemon --console=plain` terminó correctamente; incluyó cinco pruebas nativas. Algunas tareas estaban actualizadas. Las pruebas instrumentadas de Android no se ejecutaron en esta pasada.
- Las pruebas JVM ejercitan el cierre de un servidor ADB simulado, el rechazo de un servicio que no responde como ADB, un puerto que sigue ocupado, errores del monitor, dispositivos con el mismo VID/PID y resultados de sondeos que llegan después de cambiar la selección.
- Las pruebas nativas ejercitan el reconocimiento de la función WinUSB correcta, el rechazo de la interfaz ADB, la validación de cadenas, los GUID repetidos o de terceros, la ambigüedad de instancias, la selección simulada de una ruta alternativa y la comparación de topología USB.
- La enumeración del Motorola conectado se comprobó en el equipo de laboratorio: la nueva lista presentó una sola entrada del dispositivo compuesto donde antes aparecían tres. Esta comprobación fue de solo lectura y no abrió el accesorio.
- En una prueba posterior con Desktop `384e35bd8924` y la app anterior del Motorola, el botón de la nueva compilación cerró el servidor ADB de SuperDisplay y el puerto quedó libre. Se reconectó el teléfono vinculado y Desktop mostró vídeo real por USB. En una observación puntual recibió 735 fotogramas, 29,9 FPS instantáneos y 30,0 FPS de promedio, sin pausas superiores a dos segundos; la mayor pausa informada fue de 78 ms. No se midió estabilidad prolongada ni se comprobó la salida en otra aplicación.
- La auditoría independiente detectó y motivó correcciones para resultados obsoletos del sondeo, atribución excesiva de fallos a ADB y falta de alternativa cuando una ruta falla. Se añadió cobertura para cambios de selección A→B y A→B→A.

Las pruebas de selección de rutas usan funciones simuladas; no ejecutan `SetupDiGetClassDevs`, `CreateFileW` ni `WinUsb_Initialize` en condiciones de fallo. La prueba de topología verifica la regla aislada, no todos los árboles de dispositivos de Windows. La enumeración real del Motorola no demuestra que se pueda abrir un GUID de un tercero sin el GUID de FaroLink.

## Pruebas físicas del 18 de diciembre de 2026

### Prueba prolongada del 18 de diciembre de 2026

- **Equipo y compilación:** Motorola One Fusion con la aplicación Android previamente instalada; Desktop de prueba `0.2.12`, compilación `384e35bd8924`. La aplicación Android no se actualizó por la incompatibilidad de firma documentada.
- **Método:** se inició una observación de diez minutos con la transmisión ya activa a las 23:12:31 UTC. Se observaron los contadores de Desktop de manera intermitente, sin guardar imágenes ni vídeo.
- **Observaciones:** al inicio había 3.529 fotogramas, 30,0 FPS de promedio y cero pausas superiores a dos segundos; en la última observación activa había 9.798 fotogramas, 30,0 FPS de promedio y una pausa máxima de 96 ms. Antes de la comprobación de las 23:17:47 UTC la sesión terminó con `Lectura USB falló: error 31`. La interrupción ocurrió en algún momento entre la última observación activa y esa comprobación; no se registró la hora exacta ni el contador final.
- **Resultado:** la prueba de diez minutos no pasó porque la transmisión se interrumpió antes de completar el intervalo. El usuario indicó que no movió ni desconectó el cable ni realizó una acción en el teléfono. Después del fallo Windows mostraba el Motorola en modo normal y el puerto local 5037 ocupado; esos datos no establecen la causa de la interrupción. Se requiere investigar y repetir la prueba.
- **Análisis del código 31:** es el error Win32 `ERROR_GEN_FAILURE` (`0x1F`), que Windows usa para indicar que un dispositivo conectado no funciona. La documentación de [Microsoft sobre errores Win32](https://learn.microsoft.com/en-us/windows/win32/debug/system-error-codes--0-499-) no identifica la causa concreta. Aquí se recibió al consultar el resultado de una lectura WinUSB; el mismo número también apareció al retirar el cable deliberadamente. El código por sí solo no distingue entre desconexión física y otros problemas de dispositivo, controlador o comunicación. No debe confundirse con el código 31 del Administrador de dispositivos, que pertenece a otra clasificación. La reaparición de ADB y el cambio a modo normal se observaron después del fallo, sin establecer su causa. La siguiente prueba debe correlacionar horas, estado de USB y eventos de Windows sin registrar medios ni identificadores sensibles.
- **Revisión posterior sin teléfono, 21 de diciembre de 2026:** una consulta de solo lectura al registro `System` de Windows no devolvió eventos entre las 17:00 y las 17:30 hora local del 18 de diciembre, intervalo que incluye el fallo documentado. El registro operativo de DriverFrameworks-UserMode estaba deshabilitado al revisarlo. Esta ausencia no permite determinar por qué falló la lectura. El código limita a diez segundos los reintentos para ciertos errores de acceso USB ocupado y luego informa que Windows no permite acceder al teléfono; esto es compatible con un intento de reconexión bloqueado, pero no prueba que ADB causara ese intento ni la interrupción inicial. El restablecimiento manual seguido de Reconectar sí recuperó el vídeo en la prueba documentada.
- **Intento de recuperación y cable:** se intentó reconectar desde ambos dispositivos, sin recuperar vídeo. El usuario indicó que desconectó y reconectó el cable; en un intento posterior Desktop mostró `Vínculo desconocido o QR inválido, vencido o reutilizado` y no mostró un dispositivo recordado. No se había restablecido una transmisión antes de esa retirada, por lo que no se comprobó la parada al retirar el cable durante una sesión ni se puede marcar la prueba de reconexión como aprobada.

### Segunda prueba prolongada del 18 de diciembre de 2026

- **Compilación y método:** Desktop de prueba `0.2.12`, compilación `5cc4be5650d2`, con la aplicación Android previamente instalada en el Motorola One Fusion. Se observó la transmisión en Desktop de forma intermitente desde las 23:29:43 UTC hasta después de las 23:39:43 UTC, sin guardar imágenes ni vídeo.
- **Resultado:** la transmisión permaneció activa durante más de diez minutos de observación. Al inicio se registraron 227 fotogramas y al final 18.686; Desktop mostró 30,0 FPS de promedio, cero pausas superiores a dos segundos y una pausa máxima de 489 ms. El audio estaba desactivado.
- **Alcance:** los contadores son los mostrados por la aplicación y no sustituyen una medición independiente de calidad o latencia. Esta pasada no explica ni descarta la causa de la interrupción de la primera prueba. La retirada y reconexión física del cable se registra por separado.

### Retirada y reconexión del cable

- Tras el intervalo prolongado, el usuario retiró físicamente el cable durante la transmisión. Desktop dejó de mostrar el vídeo, indicó cámara apagada y mostró `Lectura USB falló: error 31`; el usuario confirmó que también se apagó el indicador de cámara del Motorola. No se midió el tiempo exacto de parada ni se comprobó de forma independiente la salida de la cámara virtual en otra aplicación.
- Al volver a conectar el cable, el primer intento de reconexión no recuperó el vídeo. Se observó de nuevo el puerto ADB ocupado; el servicio SuperDisplay estaba en ejecución. Esa coincidencia no demuestra por sí sola la causa de cada fallo.
- El usuario utilizó **Restablecer conexión** y después **Reconectar**, sin escanear otro QR. Desktop mostró que la detección se actualizó y ADB se cerró, y se observó de nuevo vídeo del Motorola con la compilación `5cc4be5650d2`. Esta recuperación requirió acciones manuales; no prueba reconexión automática ni una duración de recuperación medida.

## Pendiente de validación física

- Ampliar la prueba de la compilación nueva: medir tiempos de parada y recuperación, repetir la reconexión física del cable y probar otros teléfonos y equipos Windows.
- Probar una función AOA WinUSB que tenga únicamente un GUID de un tercero, y el caso en que una ruta falle y otra funcione. Mantener un procedimiento reversible y evitar modificar controladores de terceros para simular la prueba.
- Probar coexistencia con ADB de SuperDisplay y otros servicios, con permisos y sin ellos, así como la reapertura del servicio después de cerrarlo.
- Probar dos teléfonos físicos iguales y la desconexión y sustitución durante un sondeo. La selección usa VID/PID: los dispositivos idénticos se rechazan como ambiguos en vez de permitir escoger uno de forma inequívoca.
- El acceso AOA nativo acepta `VID_18D1&PID_2D01&MI_00` y, desde el 22 de diciembre de 2026, `VID_18D1&PID_2D00`; esta segunda variante no se ha probado con un teléfono. La firma del APK anterior no está disponible para actualizar esa instalación conservando los datos.
- La cámara virtual en una segunda instancia y el firmado de distribución requieren trabajo adicional; no se presentan como resueltos por estos cambios.
