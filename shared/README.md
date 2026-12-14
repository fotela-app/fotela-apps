# shared

Data both apps read; no code. Planned:

- **Design tokens**: colours, sizes and type, the same values as the server's web page
  (`web/src/theme.css` there today), generated into Kotlin and Swift. Where the source of the
  values lives is decided when the first screen is drawn, before either app hard-codes a colour.
- **Strings**: every sentence a person reads, in one catalogue, generated into Android string
  resources and an iOS string catalogue.
- **Contract fixtures**: recorded server answers that both apps' tests read, checked against a
  real `fotela serve` in CI.
- **Relationship words**: `relations.json` holds the word for each relationship key the server
  answers, for a woman, a man and no gender known; the core reads it.
