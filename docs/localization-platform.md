# Maintaining translations

Nuvora uses Android XML resources for its interface languages. Contributors can work directly in GitHub, or submit a translation correction through the issue form.

## Contributor flow

1. Open Settings > About > Help translate Nuvora, or use the [translation correction form](https://github.com/devxrohan/Nuvora/issues/new?template=translation.yml).
2. Select or enter the language, screen, current wording and suggested correction. Screenshots help reviewers understand context.
3. A maintainer or contributor locates the resource ID in the English resources and changes the corresponding localized XML file.
4. Open a focused pull request. The localization workflow checks formatting and prints missing strings and language coverage.
5. A fluent reviewer checks the wording, then the maintainer merges the correction. The next Nuvora release includes the revised resources.

## Maintain and review resources

English resources live in `app/src/main/res/values/`. Language files live in `app/src/main/res/values-b+<language>/`.

Run the following command from the repository root:

```sh
python scripts/localization.py check
```

The command reports missing resources and rejects malformed XML, duplicates, invalid format placeholders, empty strings and broken translation markers. A missing localized string is an English fallback and does not block a release. Contributors should translate only the strings they can review accurately. Keep existing translations when adding new features.

For offline review, `python scripts/localization.py export` creates a consolidated XML file per language in the ignored build directory. To import a reviewed file, use `python scripts/localization.py import-reviewed hi path/to/strings.xml`. The import checks resources before writing and leaves omitted entries intact. Review the resulting diff and submit a normal pull request.

Translation contributors receive attribution through their GitHub commits and release notes. There is no separate hosting service, account, API key, or translation dependency in the app.
