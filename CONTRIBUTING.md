# Contributing

[Español](CONTRIBUTING.es.md)

Reports, ideas, translations and code are welcome. Explain the problem and how to reproduce it when reporting a bug. Contributions are licensed under [GPL-3.0](LICENSE).

## Build and test

Install Android Studio and an Android SDK suitable for the compile SDK in `app/build.gradle.kts` (minimum Android 14 / API 34). From the repository root:

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
```

The debug APK is under `app/build/outputs/apk/debug/`. JVM tests include Robolectric renders and write previews to `app/build/preview/`, including sky comparisons and screens. Review the relevant previews when changing rendering or UI.

For release signing, copy `key.properties.example` to the ignored `key.properties` and supply your own upload keystore and credentials. Never commit either. Without signing settings, release builds fall back to the debug key with a warning.

## Project layout and data

`app/src/main/kotlin/es/skyhours/app/sky/` contains the sky calculations and renderer; `wallpaper/` contains the Android wallpaper service and actions; `ui/` contains the Compose screens. Assets include the palette, celestial data and offline city database. Tests are under `app/src/test/`.

`tools/` contains the city converter, wallpaper PNG generator and picker thumbnail generator. From the [GeoNames dump directory](https://download.geonames.org/export/dump/), download `cities15000.zip`, `admin1CodesASCII.txt` and `alternateNamesV2.zip`. Put the two extracted text files and `admin1CodesASCII.txt` in the ignored `tools/cities/src/` directory.

Run these commands from the repository root.

```sh
python tools/cities/filter_altnames.py tools/cities/src/alternateNamesV2.txt
python tools/cities/geonames_to_tsv.py tools/cities/src/cities15000.txt
```

The filter writes `tools/cities/src/altnames_filtered.txt`, keeping English, Spanish and the local languages configured in the converter (co-official languages only in their own region) for GeoNames IDs in `cities15000.txt` (column 1) or `admin1CodesASCII.txt` (column 4). The converter updates `cities.tsv`, `regions.tsv` and `tools/cities/changes.txt`, which lists English and Spanish names for cities with at least one million inhabitants. Local names are used only for search and never shown. Retain the GeoNames attribution under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

Spanish region corrections are curated in `tools/cities/region_names_es.tsv` and applied by the converter; an empty value clears the localized name. To apply them to the existing asset without GeoNames dumps, run `python tools/cities/apply_region_overrides.py` (optional arguments select the regions and overrides files).

For static wallpaper PNGs, install Python, Pillow and NumPy, then run `python tools/wallpapers/make_wallpapers.py`; see [its README](tools/wallpapers/README.md) for options and the banding check. Run `python tools/thumbnail/make_thumbnail.py` to regenerate the picker thumbnail. These tools do not generate the README screenshots.
