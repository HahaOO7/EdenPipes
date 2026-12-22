# EdenPipes

A high-performance replacement for CraftBook's **Pipes** mechanic, built for Paper `26.3` (Java 25).

Pipes are vanilla blocks — nothing is persisted. Network topology is derived from the world, cached, and invalidated incrementally, instead of CraftBook's walk-the-whole-network BFS on every redstone pulse.

Existing builds keep working unchanged when built the CraftBook way. Sign filters use modern item ids (§1.4 in [ARCHITECTURE.md](docs/ARCHITECTURE.md)).

## How it works

| Part | Block |
|---|---|
| Source | `STICKY_PISTON` facing an inventory-like block; pulses on every on/off transition |
| Tube | `GLASS` / `*_STAINED_GLASS` |
| Intersection | `GLASS_PANE` / `*_STAINED_GLASS_PANE` — continues straight through |
| Piston node | Plain `PISTON`: sink when facing inventory, otherwise pass-through/filter gate |
| Mid-network | `DROPPER` acts as sink + ejector (can be disabled with `pipes.dropper-drops-items: false`); signs are labels only |

Transfer is instantaneous — no travelling item entities, no animations.

### Sign filters

Attach a wall or standing sign to any piston:

```

[Pipe]
include,list,here
exclude,list,here
```

- Line 0: blank (ignored)
- Line 1: `[Pipe]` (case-insensitive)
- Line 2: include list, comma-separated — empty = everything passes
- Line 3: exclude list, comma-separated

Entries are item type names (`stone`, `minecraft:stone`) or `%variable%` expansions from `variables.yml`. Matching is by item type only.

Requires the `edenpipes.sign` permission (alias `craftbook.circuits.pipes` accepted when `compat.craftbook-permissions: true`).

## Compatibility

- **CraftBook coexistence prohibited** — if CraftBook's Pipes mechanic is active, EdenPipes stays passive (logs an error, handles no pulses). Disable Pipes in CraftBook to use EdenPipes.
- **Migration**: `/edenpipes migrate` (admin) reads CraftBook's `config.yml` and copies `stack-per-move` / `require-sign`, converts `global|`-scoped variables, and reports whether CraftBook's Pipes is still active.
- **Events/API**: `PipeSuckEvent`, `PipeFilterEvent`, `PipePutEvent`, `PipeFinishEvent`, `PipeRequestEvent` in `at.haha007.edenpipes.api.event`. External inventories plug in via the `InventoryPort` SPI.

## Commands and permissions

`/edenpipes` (alias `/ep`). Bare `/edenpipes` prints usage. Where a block target is needed, players look at a block within 6 blocks, or pass explicit `x y z` coordinates; console must pass coordinates.

| Command | Permission | Description |
|---|---|---|
| `/edenpipes inspect [x y z]` | `edenpipes.inspect` | Block kind at target, plus network size, sinks, gates, and `tooLarge` flag, or “no network”. |
| `/edenpipes explain [x y z]` | `edenpipes.inspect` | Per-source detail: node/sink/gate/chunk counts, per-node sink and sign-filter info, and last pulse outcome. |
| `/edenpipes render [x y z]` | `edenpipes.render` | Toggle a coloured outline of the network around the target (player only). Run again to clear. |
| `/edenpipes render path [item] [x y z]` | `edenpipes.render.path` | Simulate one item stack's route from the target source — primary path, destination sinks, and blocked nodes (player only). With no `item`, simulates the held stack. Also accepted as `/edenpipes render [x y z] path [item]`. |
| `/edenpipes stats` | `edenpipes.stats` | Server statistics: pulses executed/queued, items moved, networks built/aborted, fallback pulses, indexed networks, queue depth, passive mode. |
| `/edenpipes reload` | `edenpipes.admin` | Reload `config.yml` + `variables.yml`; clears sign/network caches. |
| `/edenpipes migrate` | `edenpipes.admin` | Migrate CraftBook `stack-per-move`/`require-sign` and `global|` variables (see [Compatibility](#compatibility)). |

### Permissions

| Permission | Default | Grants |
|---|---|---|
| `edenpipes.sign` | everyone | Create `[Pipe]` signs. `craftbook.circuits.pipes` is also accepted when `compat.craftbook-permissions: true`. |
| `edenpipes.inspect` | everyone | `/edenpipes inspect`, `/edenpipes explain` |
| `edenpipes.render` | everyone | `/edenpipes render` (network outline) |
| `edenpipes.render.path` | everyone | `/edenpipes render … path …` (item path simulation) |
| `edenpipes.stats` | operators | `/edenpipes stats` |
| `edenpipes.admin` | operators | `/edenpipes reload`, `/edenpipes migrate` — and, as a parent permission, `inspect`, `render`, `render.path`, and `stats` |

## Configuration

```yaml
pipes:
  stack-per-move: true
  require-sign: false
limits:
  max-pulses-per-tick: 64
  max-items-per-tick: 4096
  tick-budget-ms: 5.0
  max-network-blocks: 4096
```

Set `pipes.traverse-unloaded-chunks: true` to restore CraftBook's load-on-demand behaviour (default: BFS stays in loaded chunks).

## Building

```bash
./gradlew build       # shadow jar in build/libs/
./gradlew runServer   # Paper 26.3 dev server (-Xms2G -Xmx2G)
```

## Testing

| Suite | Command | Covers |
|---|---|---|
| Unit tests | `./gradlew test` | Pure logic: `FilterParser`, `TubeClassifier`, `PackedPos`, `NetworkRenderer` |
| Live-server e2e | `./gradlew e2eTest` | Real Paper server: builds pipe systems, pulses them, asserts inventories |

See [docs/TESTING.md](docs/TESTING.md) for e2e scenario details and harness gotchas.

## Documentation

- [Architecture](docs/ARCHITECTURE.md) — compatibility contract, transfer semantics, topology index, pulse engine, deliberate deviations from CraftBook
- [Testing](docs/TESTING.md) — test suites, e2e harness, writing scenarios

## Requirements

- Paper `26.3` API
- Java 25
