<p align="center">
  <img src="app/src/main/res/drawable-xxxhdpi/nuvora_brand_mark.png" width="96" alt="Nuvora app icon">
</p>

<h1 align="center">Nuvora</h1>

<p align="center">
  <strong>A native media center for Android and Android TV.</strong><br>
  Your catalogs, your extensions, your way to browse.
</p>

<p align="center">
  <a href="https://devxrohan.github.io/Nuvora/"><strong>Download Nuvora</strong></a> &nbsp;|&nbsp;
  <a href="https://github.com/devxrohan/Nuvora/releases">Latest releases</a> &nbsp;|&nbsp;
  <a href="https://github.com/devxrohan/Nuvora/issues">Feedback</a>
</p>

<p align="center">
  Android 8.0+ &nbsp;&nbsp;|&nbsp;&nbsp; Android TV &nbsp;&nbsp;|&nbsp;&nbsp; 43 languages &nbsp;&nbsp;|&nbsp;&nbsp; GPL-3.0
</p>

---

<p align="center">
  <a href="#features">Features</a> &middot;
  <a href="#getting-started">Getting started</a> &middot;
  <a href="#build-from-source">Build from source</a> &middot;
  <a href="#supported-languages">Languages</a> &middot;
  <a href="#contributing">Contributing</a> &middot;
  <a href="#special-thanks">Special thanks</a>
</p>

## About

Nuvora brings catalog browsing, extension management and playback together in a single native Android app. It adapts to touch on phones and tablets and offers dedicated remote-friendly navigation on Android TV.

Catalogs and playback sources are provided by the integrations you configure.

## Features

| | |
| --- | --- |
| **Unified Home** | Switch between CloudStream-compatible providers, Nuvio, Stremio, your selected catalog and anime from one source picker. |
| **Catalogs** | Manage additional catalogs in Settings, choose your preferred Home catalog and browse full collections. |
| **Search** | Get title suggestions, manage recent searches and filter results by provider and media type. |
| **Watchlist & Continue Watching** | Save titles, resume playback and track progress for individual episodes. |
| **Playback** | Select sources, quality, audio and subtitles, with built-in playback and remote-friendly TV controls. |
| **Downloads** | Queue and manage downloads on Android mobile and play saved files offline. |
| **Extension management** | Manage compatible repositories, plugins and add-ons from Settings, with manual and startup update checks. |
| **Android TV** | Navigate catalogs, detail pages, source panels and player controls using a D-pad or remote. |
| **App updates** | Check for updates and download a compatible signed APK through the built-in updater. |

## Getting started

Nuvora requires **Android 8.0 or later (API 26)** on phones, tablets and compatible TVs.

1. Download the compatible APK from the [official download page](https://devxrohan.github.io/Nuvora/) or [GitHub Releases](https://github.com/devxrohan/Nuvora/releases).
2. Choose your language and layout during onboarding.
3. Open **Settings** to manage integrations, catalogs and playback preferences.
4. Use the source picker on Home to browse the catalog or provider you select.

On Fire TV, use a model running Fire OS 7 or later that supports Android APK installation. [Amazon Fire OS version guide](https://developer.amazon.com/docs/fire-tv/fire-os-overview)

You can check for updates from **Settings**.

## Build from source

Use JDK 17 or newer and install Android SDK Platform 37, the Android NDK, and CMake. The project includes the Gradle Wrapper.

**Windows**

```powershell
.\gradlew.bat :app:assembleDebug
```

**macOS and Linux**

```sh
./gradlew :app:assembleDebug
```

Gradle writes the architecture-specific debug APKs to `app/build/outputs/apk/debug/`. Keep any local API configuration in the ignored `local.properties` file.

## Supported languages

Nuvora offers **43 interface language options**.

| Translation coverage | Languages |
| --- | ---: |
| Complete (English baseline) | 1 |
| Localized interfaces | 42 |

Coverage is calculated from the **437 translatable English string and plural resources** in the current source tree. A resource counts when the locale provides nonempty wording that differs from English. Shared wording, inherited translations and text defined in code are outside this measure.

| Language | Locale | Localized resources | Coverage |
| --- | --- | ---: | --- |
| English | `en` | 437/437 | `██████████` **100.0%** |
| Arabic | `ar` | 172/437 | `████░░░░░░` **39.4%** |
| Arabic (Levantine) | `ar-apc` | 172/437 | `████░░░░░░` **39.4%** |
| Assamese | `as` | 168/437 | `████░░░░░░` **38.4%** |
| Azerbaijani | `az` | 153/437 | `████░░░░░░` **35.0%** |
| Belarusian | `be` | 168/437 | `████░░░░░░` **38.4%** |
| Bengali | `bn` | 158/437 | `████░░░░░░` **36.2%** |
| Bulgarian | `bg` | 169/437 | `████░░░░░░` **38.7%** |
| Chinese (Simplified) | `zh` | 169/437 | `████░░░░░░` **38.7%** |
| Chinese (Traditional) | `zh-Hant` | 170/437 | `████░░░░░░` **38.9%** |
| Croatian | `hr` | 163/437 | `████░░░░░░` **37.3%** |
| Czech | `cs` | 163/437 | `████░░░░░░` **37.3%** |
| Dutch | `nl` | 144/437 | `███░░░░░░░` **33.0%** |
| French | `fr` | 208/437 | `█████░░░░░` **47.6%** |
| German | `de` | 156/437 | `████░░░░░░` **35.7%** |
| Greek | `el` | 163/437 | `████░░░░░░` **37.3%** |
| Gujarati | `gu` | 141/437 | `███░░░░░░░` **32.3%** |
| Hebrew | `he` | 158/437 | `████░░░░░░` **36.2%** |
| Hindi | `hi` | 324/437 | `███████░░░` **74.1%** |
| Hungarian | `hu` | 163/437 | `████░░░░░░` **37.3%** |
| Indonesian | `id` | 157/437 | `████░░░░░░` **35.9%** |
| Italian | `it` | 156/437 | `████░░░░░░` **35.7%** |
| Japanese | `ja` | 168/437 | `████░░░░░░` **38.4%** |
| Kannada | `kn` | 159/437 | `████░░░░░░` **36.4%** |
| Korean | `ko` | 170/437 | `████░░░░░░` **38.9%** |
| Latvian | `lv` | 160/437 | `████░░░░░░` **36.6%** |
| Macedonian | `mk` | 170/437 | `████░░░░░░` **38.9%** |
| Malayalam | `ml` | 158/437 | `████░░░░░░` **36.2%** |
| Marathi | `mr` | 140/437 | `███░░░░░░░` **32.0%** |
| Polish | `pl` | 163/437 | `████░░░░░░` **37.3%** |
| Portuguese | `pt` | 157/437 | `████░░░░░░` **35.9%** |
| Portuguese (Brazil) | `pt-BR` | 157/437 | `████░░░░░░` **35.9%** |
| Punjabi | `pa` | 140/437 | `███░░░░░░░` **32.0%** |
| Romanian | `ro` | 156/437 | `████░░░░░░` **35.7%** |
| Russian | `ru` | 171/437 | `████░░░░░░` **39.1%** |
| Spanish | `es` | 215/437 | `█████░░░░░` **49.2%** |
| Swedish | `sv` | 160/437 | `████░░░░░░` **36.6%** |
| Tamil | `ta` | 169/437 | `████░░░░░░` **38.7%** |
| Telugu | `te` | 140/437 | `███░░░░░░░` **32.0%** |
| Turkish | `tr` | 167/437 | `████░░░░░░` **38.2%** |
| Ukrainian | `uk` | 170/437 | `████░░░░░░` **38.9%** |
| Urdu | `ur` | 165/437 | `████░░░░░░` **37.8%** |
| Vietnamese | `vi` | 163/437 | `████░░░░░░` **37.3%** |

## Contributing

- Open an issue to discuss a new feature or a substantial behavior change.
- Work on a branch and open a focused pull request against `main`. Describe the change, its motivation, and how you tested it.
- Build the app with the Gradle Wrapper before submitting changes that affect the app. Keep local configuration and credentials outside commits.
- For interface changes, include before-and-after screenshots. Check touch navigation on mobile and D-pad focus on TV when the change affects both layouts.
- For translations, edit the relevant locale under `app/src/main/res` and preserve formatting placeholders and plural quantities.

## Feedback

When reporting a bug, include the Nuvora version, device model, Android version, active layout, and steps to reproduce it. [Open an issue](https://github.com/devxrohan/Nuvora/issues/new)

## Special thanks

**Nuvora would not exist without CloudStream, Nuvio, and Stremio.** Their maintainers and contributors made extensible media apps easier to build. Thank you for the work that made this project possible.

- **CloudStream** for the extension APIs and the foundation for provider compatibility. [CloudStream project](https://github.com/recloudstream/cloudstream)
- **Nuvio** for the plugin ecosystem and the work behind its Android integrations. [Nuvio project](https://github.com/NuvioMedia/NuvioTV)
- **Stremio** for the add-on protocol and the public documentation that makes integrations possible. [Stremio Addon SDK](https://github.com/Stremio/stremio-addon-sdk)

## License

Nuvora is licensed under the GNU General Public License v3. See [LICENSE](LICENSE).

> [!CAUTION]
> Nuvora does not host, provide, or distribute media content, extensions, plugins, add-ons, or third-party repositories. These integrations are developed and hosted independently. Users are responsible for the sources they choose to configure and for complying with applicable laws and service terms.
