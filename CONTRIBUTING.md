# Contributing translations

Nuvora supports Android phones and Android TV. Fluent speakers are welcome to improve the interface in their own language. Every correction helps, including one short label.

## How to contribute

- Report incorrect wording through the [translation issue form](https://github.com/devxrohan/Nuvora/issues/new?template=translation.yml). Include the locale, the screen, the current text and your suggested correction.
- To submit a pull request, find the English resource ID in `app/src/main/res/values/` and edit the same ID in your locale under `app/src/main/res/values-b+<language>/`. For example, Hindi is `values-b+hi` and Brazilian Portuguese is `values-b+pt+BR`.
- If a translation is missing, add the ID once to a resource file in that locale. Existing resource IDs and unrelated translations should be preserved.
- Run `python scripts/localization.py check` before submitting. The check runs automatically on localization pull requests and release builds.

## Translation quality

Use the phrasing a fluent speaker expects in a streaming app. Keep buttons concise and review complete sentences in context. Distinguish Resume from Restart, Downloaded from Installed, and playback sources from search. Preserve product names, XML markup and placeholders such as `%1$s`, `%2$d`, and `%%`. Use the appropriate plural forms for your language.

AI suggestions are welcome when a fluent speaker reviews the actual proposed wording. If the meaning is uncertain, leave the English fallback or ask for help. A numerical coverage report measures resource completeness, while linguistic quality depends on review. Screenshots from both phone and television are welcome, especially for long labels and right-to-left layouts.

## Review and release

Translation corrections are submitted and reviewed through GitHub. See the [maintainer workflow](docs/localization-platform.md) for how changes reach the next app release.

## Pull requests

Please include the language, the resources you changed, and why the new wording is more natural or accurate. Keep the pull request focused on translations. Reviewers should check the intended meaning, typography, grammar, and layout before approving.
