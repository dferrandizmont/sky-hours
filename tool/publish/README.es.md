# Exportación pública

*[English version](README.md)*

`python tool/publish/export_public.py HEAD /ruta/a/carpeta-vacia` crea un repositorio nuevo con un solo commit en `main`, sin remoto ni push. El destino debe estar fuera del árbol privado y vacío; no se aceptan enlaces simbólicos en su ruta. También se puede indicar otro commit o ref. No actualiza un clon existente.

La lista `allowlist.txt` de la copia del exportador que se ejecuta contiene rutas exactas revisadas con `git ls-files`; los archivos nuevos se añaden explícitamente tras revisarlos. Incluye código, pruebas, herramientas, wrapper de Gradle, licencias, documentación pública, CI y ambas políticas de privacidad. Excluye la entrega interna, `release.json`, las claves, la especificación, el formulario interno de Play y todo `docs/store/`. Las imágenes previstas del README figuran individualmente. Mientras no existan, `--allow-missing-images` permite omitir únicamente los PNG ausentes bajo `docs/readme/`; cualquier otro archivo ausente falla.

Se leen los blobs del commit, no el árbol de trabajo. Se rechazan enlaces simbólicos, submódulos, rutas prohibidas, rutas personales, marcadores de claves y referencias al proveedor de correo bloqueado. Se comprueban los bytes de los archivos y del commit público, y el autor y committer son siempre Daniel Mont Ferrandiz <dev@mainshai.com>. Si la validación falla no se reemplaza un destino ocupado. El análisis automático no sustituye la revisión de contenido, licencias e imágenes.

Los cambios sin confirmar no aparecen en una exportación: confírmalos primero y repite la prueba sobre ese commit.
