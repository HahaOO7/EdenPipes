# Testing EdenPipes

Two levels:

| Suite | Command | What it covers |
|---|---|---|
| Unit tests | `./gradlew test` | Pure logic: `FilterParser`, `TubeClassifier`, `PackedPos`, `NetworkRenderer` |
| Live-server e2e | `./gradlew e2eTest` | Real Paper server: builds pipe systems, pulses them, asserts inventories |

## Live-server e2e (`src/e2e`)

`./gradlew e2eTest` boots an isolated Paper server (fresh void-flat world in
`run-e2e/`, offline mode, port 25566) with two plugins loaded via run-paper's
`-add-plugin`: the EdenPipes shadow jar and the harness plugin (`EdenPipesE2E`,
built from the `e2e` sourceSet by the `e2eJar` task).

The harness (`E2EPlugin` → `Scenarios` → `Fixture`) runs scenarios sequentially
on the server main thread:

1. **Build** a pipe system block-by-block (`Fixture.set/setFacing/pipeSign/fill`).
2. **Pulse** it through the real vanilla path: a redstone block appears behind a
   wire beside the source piston (`BlockRedstoneEvent` on the wire → listener →
   engine), then disappears — one on/off cycle = two pulses (§1.3.1).
3. **Verify** resulting inventories after a settle delay (`Check` collects all
   failures with full inventory dumps per endpoint block).
4. Write `run-e2e/e2e-report.json`, shut the server down (watchdog-capped);
   the Gradle task then fails the build iff any scenario failed.

Current scenarios: `straightTube`, `includeFilterSkipsDirt`, `excludeFilter`,
`fullDestinationReturnsToSource`, `twoPulsesMoveTwoStacks`,
`mismatchedStainedGlassBlocks`, `paneIntersectionPasses`, `paneChainNoCornerTurn`, `gatePistonFilter`,
`furnaceResultIsSource`, `branchSecondSinkWhenFirstFull`, plus a container
matrix (§3.3) covering every port type as source and sink:
`genericSource/Sink_<trapped_chest|barrel|hopper|shulker_box|dispenser|copper_chest>`,
(copper-chest oxidation/waxed variants and coloured shulkers share the same
block-state class and invalidation suffix rules, covered representatively),
`furnaceSourceResultOnly_<blast_furnace|smoker>` + `furnaceResultIsSource`,
`furnaceSinkInputOnly_<furnace|blast_furnace|smoker>` (recipe-valid ingredient
per subtype → input slot only, result never written),
`furnaceSinkFuelToFuelSlot_<...>` (coal → fuel slot only),
`furnaceSinkRejectsWrongCategory_<...>` (dirt / raw beef in blast / raw iron
in smoker rejected) + `furnaceSinkMergeThenLeftoverReturns`, `crafterSourceAnySlot`,
`crafterSinkRespectsDisabledSlots`, `jukeboxSourcePlayingRecord` (a record in a jukebox is always playing —
inserting one starts playback, so there is no silent-record state to test),
`jukeboxSinkEmptyAcceptsRecord`,
`jukeboxSinkOccupiedRejectsRecord`, `jukeboxSinkNonRecordRejects`,
`jukeboxSinkAcceptsPlayableComponentOnStone` /
`jukeboxSinkRejectsDiscWithoutPlayableComponent` (JUKEBOX_PLAYABLE component
is the record check, not the material),
`dropperNeverSource`, `dropperMidNetworkEjects`,
`brewingSinkBlazePowderToFuelSlot` (overflow → ingredient slot),
`brewingSinkBottlesMergeInSlot0`, `brewingSinkIngredientToSlot3`, `brewingSinkAcceptsPotionContentsOnStone`
(POTION_CONTENTS component is the bottle-input check),
`brewingSinkRejectsNonBrewingItem`, `brewingSourceTakesBottlesOnly`.

### Writing a scenario

```java
out.add(scenario("myScenario", f -> {
    Block[] p = straight(f, Material.GLASS);          // src chest, source piston, tube, sink piston, dst chest
    f.fill(p[0], 0, Fixture.stack(Material.STONE, 64));
    f.pulseAt(2);                                      // schedule the on/off cycle at tick 2
}, (f, c) -> {
    Block dst = f.at(3, 0, 0);
    c.eq(64, f.count(dst, Material.STONE), "dst stone " + f.describe(dst));
}));
```

`straight(...)` is a local helper in `Scenarios`; other layouts are built from
`f.set/f.setFacing` directly (see `paneIntersectionPasses`, `gatePistonFilter`).

### Gotchas encoded in the harness

- **Trigger**: `BlockData` power toggles (lever/wire `setPowered/setPower`) and
  redstone-block-beside-piston fire *no* `BlockRedstoneEvent` (verified live).
  The wire-mediated redstone block is the reliable real path.
- **Cache freshness**: blocks placed by the harness fire no `BlockPlaceEvent`,
  so plugin index/sign caches are never invalidated. Each scenario therefore
  builds at a fresh origin (48-block spacing, `Fixture.SPACING`) — do not reuse
  coordinates across scenarios.
- **Piston extension**: endpoint chests are immovable, so neither source nor
  sink pistons extend when powered. Gate pistons face glass but are never powered.
- The `>>>>` spam during `e2eTest` is run-paper echoing the closed Gradle stdin;
  harmless. Server log: `run-e2e/logs/latest.log`.
