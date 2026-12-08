# OpenCC dictionaries

The [bundled dictionaries](../app/src/main/assets/opencc/) are from
[BYVoid/OpenCC](https://github.com/BYVoid/OpenCC), revision
`3ac34aa439a9908dd49fa92b5174b46314787ac2`. The [Apache-2.0 license](../app/src/main/assets/third_party/opencc/LICENSE)
is included with the app.

| File | Role |
| --- | --- |
| `TSCharacters.txt` | Maps traditional characters to simplified characters |
| `TSPhrases.txt` | Uses phrase context for ambiguous characters, such as 乾隆 and 瞭解 |
| `TWVariantsRevPhrases.txt` | Preserves Taiwan variant phrases such as 著名 and 著作 |
| `TWVariants.txt` | Supplies variant pairs that AirLyrics reverses to map 著 to 着 |

AirLyrics uses a longest-match lookup over the bundled dictionaries to reproduce OpenCC's
`tw2s` conversion for short lyric lines. This keeps the APK small.

The conversion helps detect when a translation only changes the Chinese script. AirLyrics also
uses it to display lyrics in the user's selected script.
