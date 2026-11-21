## Internationalization

* When editing i18n property files, edit only the English default file (`i18n/src/main/resources/<name>.properties`) unless explicitly instructed otherwise.
* Do not manually edit translated property files (`<name>_<lang>.properties`).
* Translation is handled by an external automated process.
* Preserve keys and formatting conventions used by the project unless the task requires changing them.
* Do not change the number or the meaning of the placeholders (`{0}`, `{1}`, ...) of an existing key; add a new key instead. Translations of the old text stay in use until the external process translates the new one, and would be formatted with the wrong arguments. `TranslationPlaceholderParityTest` enforces only that each translated value has the same set of placeholder indexes as its English value, so a change of meaning, such as swapping what `{0}` and `{1}` stand for, is not detected.
* In an English value that contains placeholders, write every apostrophe as `''` and do not use quoted literals such as `'{'`. `Res.get(key, arguments)` formats with `MessageFormat`, where a single `'` starts a quoted literal that hides the placeholders after it or is dropped. `Res.get(key)` returns a value without placeholders as written, so there a single `'` is correct as long as no code reads the key with arguments; that case is not detected. Enforced by `TranslationPlaceholderParityTest` for values with placeholders.
* Write a placeholder as `{0}`, not as a typed format element such as `{0,number}`, and format the argument in code. `Res.decode` formats a value with String arguments from a peer, and a typed element throws for a String; `ResTest` and `TranslationPlaceholderParityTest` reject it.
