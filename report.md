# Migración Ko-fi a Buy Me a Coffee — FASE 1

## Ficheros cambiados

- `README.md`: sustituido el badge Ko-fi por el badge Buy Me a Coffee de la plantilla, en la misma posición y conservando el orden de badges. Enlace actualizado a `https://buymeacoffee.com/danielmf.dev`.
- `README.es.md`: mismo cambio, con el texto localizado del badge español (`Inv%C3%ADtame_a_un_caf%C3%A9`) indicado en `i18n.json`.

No se encontraron instrucciones `AGENTS.md` ni `CLAUDE.md` dentro del repo. La plantilla indicada contiene el badge BMC y se usó como fuente de formato.

## Coincidencias restantes

La búsqueda inicial halló únicamente los dos badges Ko-fi de los README anteriores. La búsqueda final sobre los archivos del worktree no encontró coincidencias de `ko[-_ ]?fi`, `ko--fi` ni `danielmfdev`.

- FASE 2 (código): ninguna.
- LEGAL/HISTÓRICO: ninguna.
- TERCERO: ninguna.
- TEST NEGATIVO: ninguna.

## Gemelo

El brief identifica `README.md` y `README.es.md` como los README del gemelo público. Se actualizaron ambos en este worktree. No se comparó el contenido de otro checkout.

## Comprobaciones

- `check_readme.py <ruta del repo>`: **OK**.
- Búsqueda final de patrones Ko-fi/nombre antiguo en los archivos: **sin coincidencias**.
- Enlaces en ambos badges: ambos apuntan exactamente a `https://buymeacoffee.com/danielmf.dev`; sin enlaces antiguos en los README.
- `git grep`, `git diff --check` y `git diff --stat`: no se pudieron completar. El archivo `.git` de este worktree apunta a `F:/Users/dferrandizmont/Documents/Projects/mobile/sky-hours-public/.git/worktrees/wt-bmc-sky-hours-public`, ruta que no existe/resuelve en este entorno; Git devuelve `fatal: not a git repository`.
- No se ejecutaron tests, analyze ni builds; solo cambiaron READMEs.

## Dudas

Ninguna sobre el formato ni la URL de BMC. La referencia rota de Git impide obtener el diff y estadísticas mediante Git.
