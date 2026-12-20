# shared

Data both apps read; no code.

- **Relationship words**: `relations.json` holds the word for each relationship key the server
  answers, for a woman, a man and no gender known; the core reads it.

The colours and the sentences are in each app (`ios/FotelaBackup/Design/Theme.swift` and the Swift
sources; `android/app/src/main/kotlin/app/fotela/android/ui/Theme.kt` and `res/values/strings.xml`).
The colours have the values of the server's web page (`web/src/theme.css` there): a change goes to
all three.
