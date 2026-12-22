# Diseño: diagnóstico y reparación de WinUSB para el modo accesorio

Estado al 22 de diciembre de 2026: la fase 1 está implementada en el código y falta probarla con un teléfono. Las fases 2 a 4 son una propuesta.

## Situación actual

FaroLink habla con el teléfono en modo accesorio (AOA) mediante WinUSB. Windows no asocia WinUSB a ese modo por sí solo y el MSI de FaroLink no instala ningún controlador.

Comprobado en el equipo de laboratorio, solo con lecturas:

- La función de accesorio del Motorola usa `superdisplay_aoap.inf` (publicado como `oem68.inf`), firmado mediante Microsoft e idéntico al archivo incluido con SuperDisplay. **FaroLink depende ahí de un controlador de otro programa:** desinstalar SuperDisplay puede dejar sin conexión a FaroLink. No se ha probado.
- Ese paquete declara WinUSB para `VID_18D1&PID_2D00`, `VID_18D1&PID_2D01` y `VID_18D1&PID_2D01&MI_00`, con su propio identificador de interfaz.
- El dispositivo compuesto y la función ADB usan controladores de Samsung. No deben tocarse.
- `aoa.cpp` ya acepta cualquier GUID de `DeviceInterfaceGUIDs` de la función correcta. Añadir el GUID de FaroLink, como se hizo el 18 de diciembre, ya no debería ser necesario cuando existe otro.
- Hasta la 0.2.13, `aoa.cpp` solo aceptaba `VID_18D1&PID_2D01&MI_00`, el modo con depuración USB. El código actual acepta también `PID_2D00`, el modo sin depuración.
- Aceptar `PID_2D00` no basta para prescindir de la depuración. Antes de ese modo, FaroLink debe enviar una petición al teléfono. Con la depuración activada lo hace por un controlador WinUSB; sin ella, Windows registró el Motorola (`VID_22B8&PID_2E82`) con el controlador de transferencia de archivos `WUDFWpdMtp`, que libusb no debería poder abrir. SuperDisplay incluye un filtro propio para dispositivos WPD, posiblemente por este motivo. Falta confirmarlo con el teléfono.

## Objetivo y límites

La reparación debe conseguir que una sola función de accesorio, identificada sin ambigüedad, quede accesible mediante WinUSB, y poder deshacerlo.

Nunca debe:

- modificar la función ADB (`MI_01` o equivalente), el dispositivo compuesto ni otro USB;
- sustituir un controlador que ya funciona o retirar paquetes de terceros;
- eliminar o reemplazar GUID existentes;
- desactivar la comprobación de firmas, instalar certificados raíz ni cerrar programas;
- actuar sin que el usuario vea el cambio, lo acepte y apruebe el permiso de administrador.

## Diagnóstico de solo lectura

No requiere permisos de administrador. El teléfono debe estar en modo accesorio.

| Estado | Señal | Respuesta |
| --- | --- | --- |
| Listo | WinUSB y al menos un GUID válido | Ninguna reparación. Si el acceso falla, revisar ADB. |
| Sin identificador | WinUSB, sin `DeviceInterfaceGUIDs` | Ofrecer añadir el GUID de FaroLink. |
| Sin controlador | Código 28 | Ofrecer asociar WinUSB. |
| Otro controlador | Servicio distinto de WinUSB | Nombrar el paquete y no ofrecer reparación automática. |
| Controlador ajeno compartido | WinUSB de un paquete de terceros | Funciona; avisar de que depende de ese programa. |
| Reinicio pendiente | Windows lo indica en el dispositivo | Pedir desconectar y conectar, o reiniciar. |
| Ambiguo | Más de una función candidata presente | No actuar; pedir que quede un solo teléfono. |

## Opciones para asociar WinUSB

| Opción | Ventaja | Inconveniente |
| --- | --- | --- |
| A. `winusb.inf` de Windows, aplicado a una instancia con `DiInstallDevice` | No necesita un paquete propio | Su lista no incluye el accesorio; hay que elegirlo expresamente, como en Administrador de dispositivos. Falta comprobarlo en un prototipo. Queda ligado a la instancia y puede repetirse en otro puerto. |
| B. Paquete propio firmado, para `2D00` y `2D01&MI_00` | Funciona en cualquier puerto y no depende de SuperDisplay | Requiere firma aceptada por Windows, con coste y mantenimiento. Puede competir con otros paquetes para el mismo identificador. |
| C. Herramienta externa | Sin desarrollo | Fácil elegir el dispositivo equivocado; reversión fuera del control de FaroLink. |

**Recomendación:** A para el laboratorio y B antes de distribuir FaroLink. C queda descartada.

`DiInstallDevice` exige administrador y Microsoft la reserva para instalar un controlador concreto en un dispositivo concreto, que es este caso ([referencia](https://learn.microsoft.com/en-us/windows/win32/api/newdev/nf-newdev-diinstalldevice)).

## Flujo

1. Desktop diagnostica y muestra el teléfono, el estado y el cambio exacto propuesto.
2. El usuario acepta y Windows pide permiso de administrador para un ejecutable auxiliar. Desktop nunca se ejecuta elevado.
3. El auxiliar recibe solo la acción y el identificador de instancia. Vuelve a comprobar por su cuenta que está presente, que es la función de accesorio, que es única y que sigue en el estado diagnosticado. No acepta rutas, GUID ni controladores del llamador.
4. Guarda el estado anterior. Si no puede guardarlo, no cambia nada.
5. Aplica un solo cambio. Si falla a mitad, intenta restaurar y lo informa.
6. Vuelve a leer el estado. Solo informa de éxito si es «Listo»; pide reconectar o reiniciar cuando Windows lo indique.

## Copia y reversión

El registro se guarda en `%ProgramData%\FaroLink\winusb`, con escritura solo para administradores. Contiene fecha, instancia, estado anterior, paquete y servicio, lista completa de GUID y cambio aplicado. El identificador de instancia puede incluir el número de serie del teléfono: no se muestra completo ni se copia en el informe.

Deshacer usa las mismas comprobaciones:

- **GUID añadido:** retirar solo el de FaroLink. Si la lista cambió después, conservar el resto. Si el valor no existía y queda vacío, eliminarlo.
- **WinUSB asociado:** devolver la instancia a su controlador anterior o al estado sin controlador. No retirar `winusb.inf` ni paquetes ajenos.
- **Instancia ausente o distinta:** no actuar y explicarlo.

Desinstalar FaroLink no debe deshacer la asociación en silencio: puede estar en uso por otro programa.

## Fases

1. **Diagnóstico y modo sin depuración.** Mostrar los estados anteriores en el asistente y admitir `PID_2D00`. Sin cambios en Windows. Implementada; si el teléfono está solo en transferencia de archivos, el asistente pide activar la depuración USB.
2. **Identificador.** Auxiliar elevado que añade y retira el GUID, con copia.
3. **Asociación.** Prototipo de la opción A en una máquina de prueba; integrarlo solo si la reversión funciona.
4. **Distribución.** Paquete propio firmado.

La fase 1 debe probarse con un teléfono antes de escribir el auxiliar.

## Pruebas

- **Automáticas:** clasificación de cada estado con datos simulados; añadir y retirar GUID conservando orden y valores ajenos; rechazo de ADB, compuesto, coincidencias parciales y varias funciones; estado cambiado entre el diagnóstico y la reparación; copia imposible de guardar.
- **Físicas, en un equipo de prueba con punto de restauración:** sin controlador, con SuperDisplay, tras desinstalar SuperDisplay, otro puerto, depuración activada y desactivada, permiso rechazado, reversión y funcionamiento de ADB y otros USB.

No se debe usar el equipo principal para las fases 2 y 3 hasta que la reversión se haya probado en otro.

## Decisiones pendientes

- Si se mantiene la depuración USB como requisito. Evitarla exigiría un controlador adicional para la petición inicial, con firma y más riesgo.
- Quién obtiene la firma del paquete propio y con qué presupuesto.
- Qué equipo o máquina virtual con acceso USB se usará para las pruebas.
