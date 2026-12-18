# Diagnóstico de conexión USB en Windows — 18 de diciembre de 2026

## Resultado observado

En el equipo de laboratorio se instaló FaroLink Desktop 0.2.12, compilación `73b05ddd49c7`, y se conservó la aplicación que ya estaba instalada en el Motorola One Fusion. Después de los ajustes descritos abajo, Desktop mostró vídeo real del teléfono por USB. En una observación puntual informó 3.152 fotogramas, 30,3 FPS instantáneos, 29,1 FPS de promedio, ninguna pausa mayor de dos segundos y una pausa máxima de 931 ms. El audio estaba desactivado. Estos datos no sustituyen una prueba prolongada ni demuestran compatibilidad con otros modelos o aplicaciones de videollamadas.

La cámara virtual se enumeró y su fuente abrió mediante el diagnóstico; Desktop la mostró activa. En esta sesión no se comprobó la imagen en una aplicación externa. La prueba de reconexión posterior al ajuste queda pendiente.

## Problemas y acciones

1. **USB ocupado por ADB.** El Motorola respondía con error de acceso. El puerto local 5037 pertenecía a un servidor ADB iniciado desde SuperDisplay y ejecutado en otra sesión; el asistente detectó ADB, pero no pudo localizar su ejecutable para cerrarlo. Se cerró temporalmente ese servidor con privilegios elevados. Después, el sondeo del Motorola respondió AOA 2. Esta acción puede interrumpir temporalmente SuperDisplay; no se desinstaló ni modificó su configuración.
2. **Identificador de la interfaz AOA.** En modo accesorio Windows usó un controlador compuesto Samsung y una función de accesorio con WinUSB. La función incluía el identificador de hardware `USB\VID_18D1&PID_2D01&MI_00` que FaroLink comprueba, pero su lista `DeviceInterfaceGUIDs` solo contenía un GUID diferente al requerido por FaroLink. Se añadió `{79D82357-D1A6-4CC3-9F32-2D8AD15E5007}` únicamente a los parámetros de esa función, conservando el GUID preexistente. No se cambió la interfaz ADB ni se sustituyeron controladores. Tras desconectar y reconectar, la función figuró sin error y conservó ambos GUID.
3. **Dos ventanas de Desktop.** Una segunda instancia no pudo crear el canal local de la cámara virtual. Tras cerrar la ventana duplicada, la instancia restante activó la cámara. El diagnóstico abrió la fuente, aunque no se probó su imagen en una aplicación externa.
4. **Actualización de Android.** El APK nuevo no pudo actualizar la app existente porque sus firmas son distintas. Se respetó la decisión de conservar la app y sus datos. La firma no determina por sí misma el soporte USB de otros dispositivos.

Durante el primer intento de reiniciar la interfaz USB, la lectura del archivo de diagnóstico coincidió con su escritura y produjo un error de acceso a ese archivo; Windows mostró la interfaz pendiente de reinicio. La reconexión física permitió que reapareciera sin error. No se debe interpretar ese error de archivo como una prueba de éxito del reinicio automático.

## Trabajo propuesto

Las funciones indicadas son responsables sugeridos, no asignaciones confirmadas a personas.

| Prioridad | Trabajo | Responsable sugerido | Criterio de aceptación |
| --- | --- | --- | --- |
| Alta | Detectar ADB ejecutado como servicio u otro usuario y explicar qué programa lo usa; ofrecer pasos para liberarlo sin cerrar procesos automáticamente. | Desarrollo Desktop/USB | Diagnóstico correcto con ADB del usuario y de un servicio; ningún proceso ajeno se detiene sin acción del usuario. |
| Alta | Diseñar un asistente de configuración WinUSB que identifique inequívocamente la función de accesorio, preserve GUID existentes, informe cambios y ofrezca reversión. | Desarrollo USB/instalación | Pruebas en equipo limpio y con controladores de terceros; no afecta ADB ni otros USB; elevación y reinicio se comunican claramente. |
| Alta | Agrupar las interfaces de un mismo teléfono y evitar presentar la función ADB o el dispositivo compuesto como teléfonos separados. | Desarrollo Desktop/USB | El asistente muestra una opción coherente por teléfono y no selecciona un periférico USB no relacionado automáticamente. |
| Media | Detectar una segunda instancia y explicar cómo volver a la existente o liberar la cámara virtual. | Desarrollo Desktop | No aparece un error ambiguo de canal cuando ya hay otra instancia. |
| Media | Probar vinculación, vídeo, parada y reconexión con Motorola y al menos otros fabricantes, diferentes puertos y coexistencia con aplicaciones ADB. | Validación de hardware | Registrar compilaciones, controladores y resultados reales; no extrapolar la compatibilidad a modelos no probados. |
| Media | Definir una estrategia segura de firma y actualización de Android. | Desarrollo Android/distribución | Actualización sin borrar datos cuando se dispone de la clave legítima; claves y contraseñas fuera del repositorio y de los artefactos. |

## Reversión del ajuste de laboratorio

En la instancia de la función de accesorio modificada, eliminar solo el GUID de FaroLink de `DeviceInterfaceGUIDs` y conservar todos los demás valores; después, reenumerar el dispositivo. La instancia y sus valores deben verificarse antes de cualquier cambio, con privilegios de administrador. No desinstalar paquetes de controladores compartidos ni modificar la función ADB. El ajuste está ligado a la instancia observada y podría no aplicarse a otro puerto, controlador o teléfono.
