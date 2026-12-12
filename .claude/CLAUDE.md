# FaroLink contribution rules

- Write commit subjects and bodies in English.
- Do not add `Co-authored-by` trailers, AI attribution, or generated author metadata to commits.
- Stage files deliberately; never use blanket staging. Review `git diff --cached` before every commit.
- Do not commit captured media, test images, generated output, build directories, logs, or temporary assets. Test source files required by a functional change are allowed.
- Do not commit local agent skills or tooling folders (for example `.codex/`); keep them untracked or ignored.
- Do not add activity journals or unnecessary Markdown files. Keep documentation limited to durable user, architecture, security, release, or required change-evidence information.

## Commits, pruebas y documentación

- Usa mensajes con formato Conventional Commits. Por ejemplo: `feat(backend): agrega disponibilidad de citas`, `fix(frontend): corrige cierre de sesión`, `test(api): cubre conflicto de horario` y `docs: actualiza guía de despliegue`.
- Mantén cada commit enfocado. No mezcles cambios de backend, frontend, pruebas, documentación o configuración que no tengan relación directa.
- Todo cambio funcional debe incluir o actualizar pruebas en archivos `*.test.*` o en el formato de pruebas que use el proyecto.
- Antes de hacer commit, ejecuta las pruebas, el linter y la compilación disponibles. Registra los comandos usados en la descripción del PR o en el archivo Markdown correspondiente.
- El proyecto no permite subir imágenes. La evidencia de cambios visuales o funcionales debe documentarse en Markdown e incluir:
  - Funcionalidad modificada.
  - Archivos afectados.
  - Casos de prueba realizados y resultado esperado.
  - Comandos de validación ejecutados.
  - Resultado obtenido.
  - Limitaciones o pendientes conocidos.
- Las skills o instrucciones reutilizables del proyecto deben guardarse en archivos Markdown claros, con propósito, requisitos, pasos de uso, validación y ejemplos. No deben contener credenciales, tokens, datos personales ni información sensible.
