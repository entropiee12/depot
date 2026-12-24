# Architecture (ecosystem level)

```
                ┌─────────────┐        ┌──────────────┐
                │  depot-cli  │        │  Depot SDK   │
                └──────┬──────┘        └──────┬───────┘
                       │                      │
                       └──────────┬───────────┘
                                  ▼
                            ┌───────────┐
                            │ libdepot  │  engine: format, repo, resolve, crypto
                            └─────┬─────┘
                                  │ implements
                                  ▼
                            ┌───────────┐
                            │ depot-spec│  authoritative specifications
                            └───────────┘
```

- `depot-spec` defines formats and trust. Everything else conforms to it.
- `libdepot` is the only implementation of the spec's core operations.
- `depot-cli` and `depot-sdk` are thin frontends over `libdepot`; they must not
  reimplement parsing, validation, archive handling or crypto.
- Android integration (Milestone 6+) consumes `libdepot` over JNI.

## Boundaries
- Repository adapters and installation adapters are distinct concepts.
- Depot must not depend on Anna; Anna depends on Depot.
- No repository depends on Noura.
