# EdenPipes — Architecture Plan

High-performance replacement for CraftBook's **Pipes** mechanic.
Paper `26.3` API (`build.gradle.kts`), Java 25, package `at.haha007.edenpipes`.

Core stance: **pipes are vanilla blocks, so nothing is persisted.** Network
topology is derived from the world, cached, and invalidated incrementally —
instead of CraftBook's walk-the-whole-network BFS on every redstone pulse.

---

## 1. Compatibility contract

Existing builds keep working unchanged when built the CraftBook way and when
sign filters use modern item ids (§1.4). No block/item conversion, no migration.

### 1.1 Layout recognised

| Part | Rule |
|---|---|
| Source | `STICKY_PISTON` facing an inventory-like block; pulse on **every on/off transition** of its power (rising *and* falling — see §1.3.1) |
| Tube | `GLASS`; `*_STAINED_GLASS` — colour rule §1.1.1 |
| Intersection | `GLASS_PANE` / `*_STAINED_GLASS_PANE`: continue to block beyond the pane, same direction — colour rule §1.1.1 |
| Piston node | plain `PISTON` only (not sticky). Dual role (§1.3.5): sink when facing an inventory-like destination, otherwise pass-through/filter gate. Two adjacent pistons therefore transfer items like glass |
| Mid-network | `DROPPER` acts as sink + ejection (§3.4); signs are labels only (§1.2) — never pass-through blocks, so a piston's own filter sign cannot become a pipe bend around it |

#### 1.1.1 Colour rules (exact CraftBook `expandNeighbour` semantics)

`colorOf(x)` = the `DyeColor` for stained glass/panes, **`WHITE` for anything
else** (CraftBook `getStainedColor` default). Replicated as-is, quirks included:

- **Glass step** (current → stained-glass neighbour): blocked iff current is
  stained glass **and** neighbour is stained glass **and** the materials
  differ. Hence plain→any stained and stained→plain are always allowed;
  stained→same-stained allowed; stained→different-stained blocked.
- **Pane step** (neighbour is a pane; the block beyond it must be a valid
  pipe block): plain `GLASS_PANE` has no colour check. For a stained pane
  (colour `P`), the step is blocked iff
  `(current is stained glass/pane ∧ P ≠ colorOf(beyond))` **or**
  `(beyond is stained glass/pane ∧ P ≠ colorOf(beyond))`.
  Consequences: plain→(stained pane)→plain always passes; into stained
  `beyond`, the pane must match beyond's colour; from stained `current`
  into plain `beyond`, the pane must be **white** (`colorOf(plain) = WHITE`).

Sticky piston = source only. Plain piston = sink-or-transit node (§1.3.5).
Many sources per network allowed; each pulse independent (source sign
filters the suck, each piston sign re-filters at its node).

### 1.2 Sign format

Attached to a piston: wall sign on any side except the piston's facing side
(backing block = piston), or standing sign directly above/below.

```
line 0: (blank / ignored)
line 1: [Pipe]                 (case-insensitive on read)
line 2: include list, comma-separated   — empty = everything passes
line 3: exclude list, comma-separated
```

Permission to create: `edenpipes.sign` (alias `craftbook.circuits.pipes`
accepted when `compat.craftbook-permissions: true`). `require-sign: true`
mirrors CraftBook: no `[Pipe]` sign ⇒ piston never pulses.

Sign lines are read via `PlainTextSerializer` (component → plain string),
trimmed and case-folded, so formatting/color codes on the sign never break
recognition. No protection/region checks are performed (§1.7.7).

### 1.3 Transfer semantics (per pulse)

1. Trigger = every on/off transition delivered to the piston. CraftBook's
   `MechanicListenerAdapter` drops pure level changes (15→13) but passes
   both edges, and `Pipes.onBlockRedstoneChange` never checks `isOn()` —
   so power-off pushes again (a 2-tick clock = one push per tick).
   sustained unchanged power does not re-fire (no new event exists).
   EdenPipes trigger condition (CraftBook's event set only — no
   `BlockPhysicsEvent` dependency): every neighbouring redstone state update
   pulls **whether or not it powers the piston** (observer firing beside the
   piston, wire level change not directed at it). Delivery:
   `BlockRedstoneEvent` on the piston itself or on a neighbouring redstone
   component (observer on/off, wire level steps fire it on the component;
   verified live), `BlockPlaceEvent` of a redstone component beside the
   piston (covers constant sources like redstone blocks, which never fire
   `BlockRedstoneEvent`) or of a sticky piston placed already-powered, and
   `BlockBreakEvent` of a redstone component beside the piston. Pulses are
   coalesced to at most one per piston per tick.
2. Source sign filter applied to candidate stacks.
3. Take from facing block (§3.3 ports). `stack-per-move: true` (default, as
   CraftBook): exactly one full slot stack. `false`: drain all matching stacks.
4. Furnaces/blast/smoker: only the **result** slot is a source. Jukebox: only
   a playing record. Crafter: any slots.
5. Traversal is BFS **per travelling stack** over network nodes (CraftBook
   shape). Distances are *valid-path* lengths: the shortest path from the
   source to a sink on which every gate passed (below) — any valid path may
   be taken, BFS orders sinks by that distance. Piston nodes are never
   terminal:
   - **Sink piston** (facing inventory-like block): when the BFS reaches
     it, try to deliver this stack's sign-filtered amount into the facing
     destination (fills to capacity). What cannot be placed there for
     capacity reasons keeps travelling and is offered to the next sinks
     in BFS order. The sign-filtered-out amount, however, does not travel
     beyond that sink node: the branch through it is pruned for this stack
     (as for a gate, below), though it may still reach a sink via any
     other valid path. Hence an inline filtered sink piston blocks
     non-matching items from passing sideways/onward through it.
   - **Gate piston** (facing anything else: glass, another piston, air):
     pass-through node the stack may only *enter* if it passes the sign
     filter. A rejected stack simply does not take that branch — the gate
     prunes that one path for that stack; other branches/paths to sinks
     remain open. Hence `glass → piston[filter] → glass` acts as an
     in-pipe filter, and `piston → piston → chest` transfers like glass
     when unfiltered.
6. Remainder returns to the source inventory; whatever still cannot fit is
   dropped as items at the source piston.
7. Tube colour rules (§1.1) gate every step. Neighbourhood is exactly the
   6 cardinal faces. Transfer is **instantaneous**: no travelling item
   entities, no animations, ever.

### 1.4 Filters — "modern item ids" (the stated compatibility boundary)

A filter entry is exactly one of:

1. an **item type name**, e.g. `stone`, `stone_bricks`, `minecraft:stone`;
2. a `%variable%` (§1.4.1), which expands to item type names.

Nothing else may appear on the sign: no amounts, enchantments, names, lore,
damage or any other suffix — an entry carrying any of those is invalid.
Matching is by item type only (meta/NBT never consulted), via the bitsets
in §4.2.

Resolution of an item type name:

- The namespace is **never considered — it is always `minecraft`**. If the
  entry contains a `namespace:` prefix it is discarded, and the remainder
  is looked up as `minecraft:name` in `Registry.ITEM`. Entries are stored
  as `ItemType` throughout — never converted to `Material`: `ItemType` is
  the immutable item constant, while `Material` is a legacy-laden enum
  that also covers itemless blocks/states. (`Material` remains in use for
  *block* classification only, §4.1.)
- Anything unresolved there — unknown name, numeric/legacy id — is invalid:
  logged once per sign, entry ignored. Never substituted (no `STONE`
  fallback), never resolved any other way.

#### 1.4.1 Variables (`%name%`)

Filter list entries may be variables, mirroring CraftBook's variable
mechanic. Defined in a dedicated **`variables.yml`** in the plugin data
folder, as a flat `name: value` map — e.g. `s: stone` maps `%s%` to `stone`,
and `stonefamily: "stone_bricks,stone_brick_stairs,stone_brick_slab"` maps
`%stonefamily%` to those three item types. The file is created with defaults
on first run and reloaded with `/edenpipes reload` (signs already parsed
keep their cached expansion until edited or reloaded).

A sign entry `%stonefamily%` expands to that comma-separated id list; each
expanded entry is then parsed as its own item type name (same rules). Rules:
names `[A-Za-z0-9_.-]+`, case-insensitive; expansion recursive to depth 3
(variables may reference variables; cycles stop with a warning); unknown
variable yields no entries + one warning. Expansion happens once at sign-parse
time — the cached `PipeFilter` (§4.2) holds only concrete tokens.

### 1.5 Config mapping (CraftBook → EdenPipes, same names/semantics)

| CraftBook `mechanics.Pipes.*` | EdenPipes |
|---|---|
| `stack-per-move` (true) | `pipes.stack-per-move` |
| `require-sign` (false) | `pipes.require-sign` |

New keys §5. Migration is done by command, not docs: `/edenpipes migrate`
(admin permission) reads CraftBook's `config.yml` when present and copies
`stack-per-move`/`require-sign`, converts the `global|`-scoped entries of
CraftBook's `variables.yml` (its `variables:` map) into `variables.yml`,
and reports whether CraftBook's Pipes mechanic is still
active (it cannot toggle another plugin's config). Diagonal/insulator keys
from old configs are reported as unsupported and dropped.

### 1.6 Events/API

Own events in `at.haha007.edenpipes.api.event`, same phases as CraftBook:
`PipeSuckEvent`, `PipeFilterEvent`, `PipePutEvent`, `PipeFinishEvent`
(cancellable where CraftBook's are), plus `PipeRequestEvent` seam for other
plugins to inject items into a source piston. Firing CraftBook's own event
classes is **not** attempted (classes absent without CraftBook). CraftBook
may be installed and enabled — but only with its **Pipes mechanic disabled**.
At startup EdenPipes checks whether CraftBook's Pipes mechanic is active
(plugin present + mechanic enabled, via its config/API surface); while it
is, EdenPipes stays passive (logs an error, handles no pulses) — two pipe
engines must never act on the same piston. Coexistence is prohibited; there is no override.

External inventory types (other plugins' machines) plug in via the
`InventoryPort` SPI (§3.3), replacing CraftBook's event-only extensibility.

### 1.7 Deliberate deviations (observable, listed not hidden)

1. **Droppers eject merged stacks** — one item entity per stack, not one per
   item (CraftBook calls `Dropper.drop()` per item; a full dropper = 345
   entities/pulse).
2. **No chunk loading during traversal** — BFS stays in loaded chunks;
   networks crossing unloaded chunks deliver within the loaded part
   (config `pipes.traverse-unloaded-chunks: false` restores CraftBook by
   loading on demand). Networks truncated at an unloaded chunk are recorded
   at build time and evicted when that chunk loads, so the next pulse
   rebuilds across it.
3. **Budgeted pulses** — within budget, pulses execute synchronously in the
   redstone event (CraftBook parity). Only overflow queues to next tick(s),
   coalesced per source piston (§3.2); a queued pulse reads inventories when
   it *executes*, not when the transition happened.
4. Unresolvable filter tokens ignored+warned, vs CraftBook's stone fallback.
5. **No sourced-propagation quirk** — CraftBook synthesizes a fresh event to
   the piston when a *second* power component toggles while the piston is
   already powered (extra push). EdenPipes keys off the piston's own
   `BlockRedstoneEvent`, where that toggle is invisible (power unchanged).
   Close enough in every single-source build; noted for parity audits.
6. **Gates are per-stack path conditions** (§1.3.5): a stack rejected by a
   gate piston loses only that branch; it may still reach a sink via any
   other valid path (ordered by valid-path BFS distance). Upstream
   CraftBook's single travelling list keeps rejected items flowing past
   the piston itself.
7. **No protection checks.** EdenPipes never checks region/ownership at
   build or pulse time — placement restrictions are protection plugins'
   job (they already block building where a player may not build).

---

## 2. Why CraftBook pipes are slow (measured from source, `Pipes.java` master)

| Hotspot | Cost per pulse |
|---|---|
| Full BFS re-walk from source, no topology cache | O(network) every pulse, even for a 1-block change |
| `Block.getRelative` + `getType()` per neighbour | block-object churn; can trigger chunk loads |
| `Location.toVector()` + `HashSet` visited per walk | alloc-heavy |
| Sign re-read + `ItemSyntax.getItem` + `HashSet` rebuild per piston per walk |
| `ItemStack.clone()`, `getState()` snapshots, `Inventory.addItem` (HashMap per call) |
| 4 Bukkit events per piston per pulse (`callEvent` full handler scan) |
| No limits: every toggle (both edges) re-walks the whole network synchronously on main thread |
| Dropper ejection spawns one entity per item (§1.7.1) |

---

## 3. Runtime architecture

```mermaid
flowchart LR
   RS[Redstone on/off transition] --> ENG[Pulse engine budget/tick]
  ENG -->|budget exhausted| PQ[Overflow queue, coalesced per source]
  PQ --> ENG
  ENG --> IDX[Block index packed pos → network]
  IDX -->|miss/stale| BLD[Network builder flood-fill]
  BLD --> IDX
  ENG --> SRC[Source port take]
  ENG --> FLT[Filter match bitset]
  ENG --> SNK[Sink ports put in BFS order]
  SNK --> RET[Leftovers → source → drop]
  EV[BlockPlace/Break/Sign/Piston/Chunk events] --> IDX
```

### 3.1 Topology index (the main win)

- Per-world `Long2ObjectMap` (outer key: world UUID — packed positions alone
  would collide across worlds) keyed by packed block position
  `(x & 0x3FFFFFF) | (y & 0xFFF) ≪ 26 | (z & 0x3FFFFFF) ≪ 38` (sign-extend on decode).
- Value: `Network` (immutable): node list (kind, packed position, facing,
  parsed sign filter, port type), adjacency edges between nodes (for §3.2
  graph execution), sinks in BFS discovery order, `hasGates` flag (any gate
  piston), source positions, chunk-set footprint, `epoch`.
- Building = one flood-fill over tube/pane/piston blocks applying §1.1–1.3
  rules. Amortised: paid once per topology change, not per pulse. The
  builder is **not exempt from the tick budget**: it checks elapsed time
  periodically (every 256 nodes) against `limits.tick-budget-ms`; on
  overrun it aborts without caching a partial network and the pulse is
  re-queued for the next tick. A network whose build aborts twice is
  marked `tooLarge` and served by the §3.5 fallback walk instead — a
  build that can never fit the budget must not starve-queue forever.
- Invalidation: per-world, per-chunk epoch counter `Long2IntMap` (chunk keys
  collide across worlds just like positions). Any relevant block change
  bumps that chunk's epoch and lazily evicts networks touching it:
  place/break of tube/pane/piston/sign materials, piston
  extend/retract moving blocks, sign edits — **and place/break of any
  inventory-holding block or jukebox**, since swapping what a piston faces
  flips its role (gate ↔ sink, §1.3.5/§3.3) without any pipe block moving.
  Dispenser-placed blocks (e.g. a shulker box in a loader) fire no `BlockPlaceEvent`, so `BlockDispenseEvent` of a relevant item invalidates the dispenser and its facing block too. No eager rebuild storms. Builds that probe a `MOVING_PISTON` (a block in transit settles silently on the next tick, with no event) are never cached and the pulse is skipped - so pushing a tube block with a piston cannot poison the cache with the block's transient absence.
- Chunk unload: networks touching the chunk are evicted; rebuilt lazily on
  next pulse. Chunk load: networks whose build stopped at that chunk (recorded
  in `Network.truncatedChunkKeys` when `traverse-unloaded-chunks` is off) are
  evicted; still **no scan/rebuild** (avoids load-time lag spikes).
- Networks capped (`limits.max-network-blocks`, default 4096): builder aborts,
  network marked `tooLarge`, pulses degrade to §3.5 fallback walk with caps.

### 3.2 Pulse engine

- Trigger (§1.3.1): every neighbouring redstone state update at a sticky
  piston — `BlockRedstoneEvent` (self or adjacent component),
  `BlockPlaceEvent`/`BlockBreakEvent` of an adjacent redstone component —
  powered or not; coalesced 1/piston/tick (see §1.3.1).
- While tick budget remains, the pulse executes **synchronously in the
  event handler** (CraftBook parity: inventories are read at event time).
  Only overflow goes to the pending queue (`LinkedHashSet` of source
  positions) and runs next tick(s); duplicates arriving while a source is
  already queued coalesce into one — this merging is the only trigger
  deviation, and it happens only under overload (§1.7.3).
- Budgets (all configurable, §5): `limits.max-pulses-per-tick` (64),
  `limits.max-items-per-tick` (4096) and `limits.tick-budget-ms` (5.0).
  The engine stops starting new work once any cap is hit; overflow never
  executes inline and carries to the next tick.
- Execution: index hit → execute over the cached topology. Miss/stale →
  build (§3.1), then execute. No block probing in either mode (§1.3.5):
  - **Fast path** (`hasGates == false`): deliver to cached sinks in BFS
    order; leftovers chain sink→sink→source. No traversal at all.
  - **Graph path** (`hasGates == true`): per-stack BFS over the cached
    adjacency (§1.3.5): gate entry only on filter pass (branch pruned for
    that stack otherwise), sinks offered in valid-path distance order.
    Still no block probing — adjacency was resolved at build time.
- Items are **moved, not cloned**: stacks are removed from source inventory
  first, then inserted; leftovers are the same `ItemStack` objects returned
  by insertion. Scratch lists are per-engine reused buffers.

### 3.3 Inventory ports (`InventoryPort` SPI)

One interface, implementations selected by facing block type:

```java
interface InventoryPort {
    boolean matches(Block block);                       // type + config gates
    Held take(Block facing, PipeFilter filter, boolean oneStack);
    List put(Block facing, List stacks);
}
```

Explicit container handling — every inventory block type is exactly one of:

| Block(s) | Port | Source (take) | Sink (put) |
|---|---|---|---|
| Chest, trapped chest, barrel, hopper, shulker box, dispenser | Generic | all slots | all slots, merge loop (§3.3 rules) |
| Furnace, blast furnace, smoker | Furnace | **result slot only** | **input slot only** (similar-stack merge, then empty); fuel and result untouched |
| Crafter | Crafter | all slots | only slots not locked by the crafter's slot flags |
| Jukebox | Jukebox | playing record (ejects it) | one record, only into an empty jukebox |
| Dropper | Dropper | n/a — never a source | insert, then eject merged stacks (§3.4) |
| anything else (no inventory) | none | not an endpoint | not an endpoint |

Dispenser/dropper note: endpoint only when directly facing a piston —
neither is a tube/transit block (only `DROPPER` is, as sink+eject, §1.1).

Pull/push safety rules (all ports):

- Work on the **live** inventory of the block state; never mutate a
  snapshot copy without `update()` (furnace/crafter/jukebox included).
  A port re-reads slot contents immediately before mutating them.
- Take: decrement exactly the taken amount per slot; clear the slot at
  zero. Never remove-then-fail: candidate selection happens first.
- Put (manual merge loop — no `Inventory.addItem` HashMap): merge into
  existing stacks only when `ItemStack.isSimilar` (same type **and**
  meta/components) and below the type's max stack size; then empty slots.
  Leftovers are returned as the untouched remainder stacks.
- If the facing block changes type between take and put within a pulse
  (broken mid-pulse), leftovers follow §1.3.6 (return/drop), never voided.

External plugins register a port for their blocks; unregistered types fall
back to Generic only when they expose a plain Bukkit `Inventory`.

### 3.4 Dropper and leftover handling

DropperPort.put inserts with the manual merge loop, then ejects: for each
non-empty slot afterwards, clear the slot and spawn **one** item entity with
the full stack — entities per pulse drop from O(items) to O(stacks).
Leftover flow (all pulses): sinks in order → back into source → dropped at
source piston position. Items are never voided by a failed return: if the
source block vanished mid-pulse, leftovers drop at the piston.

### 3.5 Fallback walk (oversized networks)

Networks over `max-network-blocks` are not indexed. Pulses against them run a
bounded BFS (packed-long stack array, no `Location`/`Vector` allocs) capped
at the same limit, delivering to sinks in CraftBook order. Correctness parity;
perf parity only for pathological builds.

## 4. Filters and block classification

### 4.1 Tube classification

Precomputed `EnumMap`-backed ordinal table: `Material → TubeKind`
(`GLASS, STAINED_GLASS(color), PANE, PISTON, STICKY_PISTON, DROPPER, SIGN,
OTHER`), colour from a second table indexed by ordinal. No per-probe switch
strings, no `ItemUtil`-style 16-case ladders at runtime. `SIGN` is classified
only so sign place/break/edit stays invalidation-relevant (piston filters);
`isPipeBlock` excludes it — no item path ever steps onto a sign block.

### 4.2 PipeFilter (parsed once per sign)

Parsed from sign lines at sign-write time and cached by piston position;
invalidated on `SignChangeEvent`/block change. Structure:

- `includeTypes` / `excludeTypes`: `BitSet` over `ItemType` registry
  indices (index map built once at startup from `Registry.ITEM`).
  Membership is O(1) array access.
- Empty include bitset = pass-all. Matching is type-only (§1.4): test
  `stack.getItemType()`'s index — no `ItemStack` similarity comparison.
- Parse failures: token skipped, one warning with sign position (rate-limited
  per position). No stone fallback (§1.4).

Sign lookup on a piston (wall/standing rules §1.2) runs only when a network
is built or a sign changes — never per pulse, never per sink per pulse.

## 5. Config (`config.yml`)

```yaml
pipes:
  stack-per-move: true
  require-sign: false
  traverse-unloaded-chunks: false   # false: never load chunks during traversal; true: load on demand (CraftBook behaviour)
limits:                   # performance caps, all configurable
  max-pulses-per-tick: 64
  max-items-per-tick: 4096
  tick-budget-ms: 5.0
  max-network-blocks: 4096
compat:
  craftbook-permissions: true
# Filter variables live in variables.yml (§1.4.1), not here.
```

New keys beyond CraftBook's are the perf controls; all have safe defaults.

## 6. Package layout

```
at.haha007.edenpipes
  EdenPipesPlugin        bootstrap: config, ports, listeners, engine; CraftBook-coexist check
  config/                EdenConfig (records), key mapping §1.5
  index/                 BlockIndex, ChunkEpochs, PackedPos, invalidation listeners
  topology/              Network, NetworkBuilder, TubeKind classifier
  filter/                PipeFilter, FilterParser (registry-only ids, %variables%, §1.4), SignCache
  transfer/              PulseEngine, PulseQueue, InventoryPort + port impls
  listener/              RedstoneListener, SignListener, ChunkListener
  api/event/             PipeSuck/Filter/Put/Finish/Request events
  command/               /edenpipes inspect | stats | explain | render [path] | reload | migrate
```

`explain` prints the resolved network, filters and last pulse outcome for a piston — the migration debug tool. `render path [item]` dry-runs one hypothetical stack from a source (held item when omitted): it replays the engine's BFS/gate order against current inventory snapshots without mutating anything, prints deliveries and rejections, and animates the route (yellow) to the predicted destination (magenta; red = blocked).

## 7. Threading, persistence, lifecycle

- **Main thread only (Paper).** All inventory access is Bukkit main-thread
  state; no async workers, no Folia support.
- **No persistence.** Index and filter cache are memory-only, rebuilt lazily
  after restart/chunk-load. Nothing to migrate, nothing to corrupt; a crash
  loses at most a queued pulse (items only move when executed, never in flight).
- `onDisable`: drop queue/index. No flush needed by construction.

## 8. Build order

| Phase | Deliverable | Exit criterion |
|---|---|---|
| P0 | TubeKind table, PackedPos, FilterParser + unit tests (§1.4 scope) | parser tests green incl. namespace-ignoring, type-only entries, invalid-entry handling, `%variable%` expansion (nesting, unknown, cycle); `ItemType` registry index built and used for all filter matching (no `Material` conversion anywhere in filtering) |
| P1 | Single-pulse bounded BFS (no index), ports, sign rules | fixture suite §9 passes vs CraftBook-expected results |
| P2 | BlockIndex + epoch invalidation, budgeted/coalesced pulse queue | perf fixture §9: no per-pulse neighbour probing (assert via counters) |
| P3 | API events, `/edenpipes explain/stats`, coexist check | plugins using PipeSuck-style hooks work; double-run impossible |
| P4 | Soak + sparse fallbacks, docs | spark profile shows engine under agreed tick budget at target scale |

## 9. Verification fixtures (golden vs CraftBook semantics)

Correctness (same fixture world, compare resulting inventories):
straight tube; branch with two sinks (first-fit order); parallel stained
tubes (colour isolation); pane intersection incl. stained pane mismatch and
the §1.1.1 white-pane-into-plain/into-stained cases (both directions);
include-only, exclude-only,
include+exclude; foreign-namespace entry resolves as `minecraft:`;
suffix-bearing entry (e.g. `stone;enchant:...`) is invalid and ignored;
`stack-per-move` true/false; furnace-result source; jukebox in/out;
crafter source/sink; mid-network dropper; two adjacent plain pistons ⇒
transfer like glass; `glass → piston[include-filter] → glass` ⇒ excluded
item returns to source (no other path), included passes; gate-rejected
item with an alternate valid path ⇒ delivered via that path, ordered by
valid-path distance; `%variable%` sign entry ⇒ expands from variables.yml;
full destination ⇒ return-to-source;
source removed mid-pulse ⇒ drop at piston; `require-sign` on/off;
power-off ⇒ pushes again; level-only 15→13 ⇒ no push; repeated toggles ⇒
one push per transition; sign on sink vs source.

Perf: 1 network / 4k blocks / 100 chests, 20 pulses/tick ⇒ mspt delta and
allocations via spark; 500 independent small networks clocked ⇒ queue drains
within the configured `limits.tick-budget-ms` cap.

## 10. Risks / open decisions

| Decision | Recommendation | If overridden |
|---|---|---|
| Item parsing beyond §1.4 | Hard boundary: `Registry.ITEM`, namespace always `minecraft`, item type only — no legacy/custom-namespace/meta syntax | Parser isolated behind `FilterParser` if ever revisited |