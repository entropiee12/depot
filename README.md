# Depot

Depot is a general-purpose package manager for Android, inspired by Sileo's
package management experience and F-Droid's application distribution ecosystem.
It is designed to work on ordinary, unrooted Android devices; elevated
capabilities may be available in supported modification environments, but root is
never required.

This repository is the umbrella and coordination point for the Depot ecosystem.
It holds the authoritative roadmap and ecosystem-level documentation. The code
lives in sibling repositories:

| Repository | Purpose |
|---|---|
| [libdepot](https://github.com/entropiee12/libdepot) | Rust package-management engine |
| [depot-cli](https://github.com/entropiee12/depot-cli) | `depot` command-line frontend |
| [depot-sdk](https://github.com/entropiee12/depot-sdk) | Package and repository tooling |
| [depot-spec](https://github.com/entropiee12/depot-spec) | Public specifications |

(Repository URLs are provisional until the GitHub owner is confirmed.)

Depot is **not** a jailbreak tool and is independent of Anna. Depot must remain
fully usable without Anna.

## Status

Early foundation work. Nothing here is production-ready. See [ROADMAP.md](ROADMAP.md).

## License

Licensed under either of [Apache License 2.0](LICENSE-APACHE) or [MIT license](LICENSE-MIT) at your option.
