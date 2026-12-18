# Contribuir

[English](CONTRIBUTING.md)

Se agradecen los informes, las ideas, las traducciones y el código. Al informar de un error, explica el problema y cómo reproducirlo. Las contribuciones se distribuyen bajo [GPL-3.0](LICENSE).

## Compilar y probar

Instala Android Studio y un SDK de Android compatible con el compile SDK de `app/build.gradle.kts` (mínimo Android 14 / API 34). Desde la raíz:

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
```

El APK de depuración queda en `app/build/outputs/apk/debug/`. Los tests JVM incluyen renderizados con Robolectric y escriben vistas previas en `app/build/preview/`, con comparaciones de cielos y pantallas. Revísalas cuando cambies el dibujo o la interfaz.

Para firmar una versión, copia `key.properties.example` al archivo ignorado `key.properties` y usa tu propio almacén de claves y credenciales. Nunca los subas al repositorio. Sin configuración de firma, las compilaciones de release usan la clave de depuración y muestran un aviso.

## Estructura y datos

`app/src/main/kotlin/es/skyhours/app/sky/` contiene los cálculos y el dibujo del cielo; `wallpaper/`, el servicio y las acciones del fondo; `ui/`, las pantallas Compose. Los assets incluyen la paleta, los datos celestes y la base de ciudades sin conexión. Los tests están en `app/src/test/`.

`tools/` contiene el conversor de ciudades y los generadores de PNG y de la miniatura del selector. Descarga `cities15000.zip`, `admin1CodesASCII.txt` y `alternateNamesV2.zip` del [directorio de descargas de GeoNames](https://download.geonames.org/export/dump/). Coloca los dos archivos de texto extraídos y `admin1CodesASCII.txt` en `tools/cities/src/`, que Git ignora.

Ejecuta estos comandos desde la raíz del repositorio.

```sh
python tools/cities/filter_altnames.py tools/cities/src/alternateNamesV2.txt
python tools/cities/geonames_to_tsv.py tools/cities/src/cities15000.txt
```

El filtro escribe `tools/cities/src/altnames_filtered.txt` con las filas en inglés, en español y en los idiomas locales que define el conversor (las lenguas cooficiales, solo en su comunidad), cuyo identificador de GeoNames figura en `cities15000.txt` (columna 1) o `admin1CodesASCII.txt` (columna 4). El conversor actualiza `cities.tsv`, `regions.tsv` y `tools/cities/changes.txt`, que recoge los nombres en inglés y español de ciudades de al menos un millón de habitantes. El nombre local solo sirve para buscar; nunca se muestra. Conserva la atribución de GeoNames bajo [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

Las correcciones de regiones en español se mantienen en `tools/cities/region_names_es.tsv` y las aplica el conversor; un valor vacío elimina el nombre localizado. Para aplicarlas al asset existente sin las descargas de GeoNames, ejecuta `python tools/cities/apply_region_overrides.py` (los argumentos opcionales seleccionan los archivos de regiones y correcciones).

Para generar los PNG de fondos, instala Python, Pillow y NumPy y ejecuta `python tools/wallpapers/make_wallpapers.py`; consulta [su README](tools/wallpapers/README.md) para las opciones y la comprobación de bandas. Ejecuta `python tools/thumbnail/make_thumbnail.py` para regenerar la miniatura del selector. Estas herramientas no generan las capturas del README.
