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

`tools/` contiene el conversor de ciudades y los generadores de PNG y de la miniatura del selector. Descarga y descomprime `cities15000.zip` de GeoNames y ejecuta `python tools/cities/geonames_to_tsv.py ruta/a/cities15000.txt` desde la raíz. Los datos proceden de [GeoNames](https://www.geonames.org/), bajo [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/); conserva su atribución.

Para generar los PNG de fondos, instala Python, Pillow y NumPy y ejecuta `python tools/wallpapers/make_wallpapers.py`; consulta [su README](tools/wallpapers/README.md) para las opciones y la comprobación de bandas. Ejecuta `python tools/thumbnail/make_thumbnail.py` para regenerar la miniatura del selector. Estas herramientas no generan las capturas del README.
