# CLAUDE.md

fotela-apps holds the iOS and Android apps of fotela and the Rust core they share. The server is
a separate repository, `github.com/fotela-app/fotela` (often checked out beside this one as
`../fotela`); read its `docs/reference/app-contract.md` before touching anything that talks to
the server, and its `docs/plans/2026-12-02-android-app-stack-survey.md` for why the stack is
what it is.

## Commands

```sh
export PATH="$HOME/.cargo/bin:$PATH"
cargo test
cargo clippy --all-targets --all-features -- -D warnings
cargo fmt --all
cargo deny check
```

## Rules

- **The server's contract is the only interface.** Use only routes, fields and status codes the
  app contract names. Decide by status codes and named fields, never by the text of an error.
  If the app needs something the contract does not have, the change starts in the server
  repository.
- **`fotela-protocol` is pinned to one commit or tag** in `Cargo.toml`. Move the pin on purpose,
  in its own commit, and say why.
- **The apps share no UI code.** Shared logic goes in `core/`, shared data in `shared/`; nothing
  platform-specific goes in either.
- **Licences**: `deny.toml` is an allow-list. A new licence is the user's decision, not a line to
  add quietly. UniFFI's crates are the one MPL-2.0 exception.
- **Zero outbound connections by default**: the apps talk only to the server the person set up.
  No analytics, no crash reporting service, no remote configuration.
- **A backup failure is never silent** (plan D23, S6): the app shows when the last photo reached
  the server, how many are queued, and what failed.
- **Test names are sentences stating the property.** A test that depends on a device, an
  emulator or a server reports what it actually exercised; a skip must not read as a pass.
- Commit when a coherent piece of work passes its checks. On `main`, branch first. Do not push
  unless asked.
