# worldgen: notes for agents

## The shadow and the fill

- Deep terrain (below the band) is generated in `deepworld:shadow`; `FillManager` (what and when) and `SectionCopier` (one section) copy it into
  the overworld a section at a time as players get near, and marks each section copied in
  `DeepWorldState`. Blocks players changed are recorded and never overwritten by a copy.
  Water and lava flowing by themselves below the band aren't recorded (`FluidFlow`).
- **Any edit to the shadow after generation** (a structure placed later) must call
  `FillManager.refill(...)` over the edited box straight afterwards, every time, even if nothing
  there looks copied yet. It re-queues copied sections and makes copies read before the edit
  (still on their way) read again. Skipping it leaves the overworld without the structure.
- Edit the shadow inside `FillManager.runUntracked(...)`, and in the overworld use
  `setBlockUntracked`, or the edits count as player changes.
- Never build chunk packets yourself (`new ClientboundLevelChunkWithLightPacket`): Polymer must
  build them for each player. Resend through `player.connection.chunkSender.markChunkPendingToSend`
  or Polymer's `PolymerUtils.reloadLevel`.
- Copies resend a chunk only when a player could see the change (`seenFromPlayers`); unseen
  copies wait in `STALE_SECTIONS` until a player's spread box reaches them. Each resend is a
  whole full-height chunk (~370 KB) the client re-meshes, so keep new resend paths rare.
- Keep main-thread work inside per-tick budgets checked per unit of work (per section, not per
  chunk task): a whole column copied in one tick froze the server for 6 s.
- Never generate or load many chunks synchronously on the server thread (watchdog crashes):
  anchored structures wait for their footprint to be pregenerated; big ones build a chunk at a
  time (`ShadowBuild`).

## Anchored structures (`AnchorSystem`)

Placed beside holes when a player gets near their depth. **Depths vary per hole** (`HoleLayout`, from the world seed
and the hole): the root seam, snowfall and candle pockets (`RootCave`, `SnowCave`, `CandleWarren`) shuffle among
about -230/-340/-435; the mirror zone, low gravity and scale fields among -630/-1000/-1160; the shard field, stopped
time and lattice among -1340/-1480/-1620; each ±10-15. Fixed: `LiftShaft` (caves must leave `LiftShaft.kept` alone; the world's netherite template is in the first one's golem store), `UpdraftCave` (-162), `HoleVillageAnchor` (-500),
`OvergrowthCave` (overgrowth pocket, -840..-800), `SulfurCave` (about -728 at every hole, and a second among the deep zones at about half: `HoleLayout.places`), `OtherHole`, `LastVillage` (near the floor, built by `ShadowBuild`).
The passages are `MirrorPassage`, `ShardPassage`, `LatticePassage` and `CavernPassage` (one per `CavernZones` kind).
The five colour bands are hole pockets of the palette biomes, at depths `HoleLayout` picks between -1120 and -1920
clear of the zones. Anything that places one of these must ask `HoleLayout.depth` (the zones' `depth(hole)`,
`Anchored.depthFor(hole)`, `DeepBiomeSource.pocketCentreY`), never a constant. Pocket caves take different sides of
the hole (`PocketCave.sides`). Each
declares its footprint (chunks that must be generated first), its trigger depth, and whether
it's once per hole or per server. Placement positions are saved under the structure's id
(`state.anchorPlacements(id)`), which `hole info` and `goto` read. Add new ones to
`AnchorSystem.STRUCTURES`, `DebugGoto` and `HoleInfo`.

## Caverns and villages

- `CavernField` places caverns; its distance function has noise of up to ±0.25, so its
  floor/ceiling formulas aren't the real floor. Build on the real blocks, or carve your own
  shape and build against that (the Last Village uses `TownShape` for both).
- `DugVillage` has what the villages share (houses dug into cave walls). `TownBuilder` builds the Last Village; `GalleryVillage` the cave villages (random ones through `CaveVillagePiece`,
  the hole's through `HoleVillageAnchor`), in a `CaveGallery`, which is the cave's whole shape (chambers at s = -24, 0
  and 24 along it: tree farm, plaza, wheat field). `CaveVillagePiece` itself only builds sculk cities. `CavernField`
  decides which caverns are galleries (`Cavern.gallery()`); it carves nothing for those, the village does.
- Worldgen can't write inside a cave village (`VillageGuard`, `WorldGenRegionMixin`): features from later steps and
  from neighbouring chunks used to fill houses. Anything the village adds outside its boxes needs `houseBoxes` to match.
  A dungeon kept out this way logs "Failed to fetch mob spawner entity"; that's harmless.
- `TreeFarm` is shared by all the villages. `world/MinerVillagers` sets the cave villagers' levels and trades.
- `tools/test/village_check.py` draws a saved village and walks it from the bell to every door, bed and workstation.
- Crops pop off when a neighbour updates before light is calculated: place them last, with
  `Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE`.
- Doors face the plaza: a building's `facing` is the direction from its centre to its door.

- A section made with `LevelChunkSection.copy()` must get `recalcBlockCounts()` straight away, before any
  `setBlockState` on it: Lithium (on the owner's server) sets up its per-section random-tick data there, and
  `copy()` doesn't, so a block change on the copy crashes the server (it did, 18 Dec, preserving player changes).
  Sections from a constructor or vanilla's chunk loading are already set up. Test copies with player changes:
  `dig clearto` deep, then walk `sim move` down through it with Lithium in `run-test/mods`.

## Deep biomes

- Defined in `tools/deep_biomes.py` (`BIOMES`), written to JSON by `tools/generate_worldgen.py <vanilla data>`
  (extract `data/` from `~/.gradle/caches/fabric-loom/26.4/minecraft-client.jar`). Edit the scripts, never the
  JSON; after a change, check the diff touches only what you meant.
- Inline features in `CUSTOM_PLACED`: a block state in a provider or `to_place` must be `{"id": ...}`; a
  bare string is read as a reference to a named block_state_provider and fails to load.
- A biome guaranteed at every hole: give it `"hole_pocket"` (`DeepBiomeSource.HolePocket`). The hole guard
  keeps the rock round a hole nearly solid, so pair it with an anchored cave at the pocket's centre
  (`DeepBiomeSource.pocketCentreY`; a biome's second pocket has its own `"layout"` key), as `RootCave`, `SnowCave` and `CandleWarren` do (all `PocketCave`s: give one
  its caverns, shell and decorations), or nobody sees more than the shaft walls.
- Things on cave floors or ceilings: use `deepworld:surface_scatter` (`_scatter` in the script), not count +
  environment_scan. Random attempts nearly all start in rock this deep, so they place almost nothing.
- 26.4 density functions: `min`/`add` take `left`/`right`. `DensityVolume`'s constructor is
  (sizeX, sizeY, sizeZ, minX, minY, minZ, stepX, stepY, stepZ). Sampler caches are keyed by volume, so a
  sampler may sample other volumes than it was given (`MirrorDensityFunction` does).
- Anything that must match across a mirror plane (ores in `MirrorOresFeature`) can't be placed by a normal
  feature: the reflection is often too far away for a feature to write. Make it a function of position and
  read it at the reflected position on the mirrored side, so each chunk works it out on its own.
- Biomes the biome source places by shape, not by weight: mirror zones (`MirrorZones`, `mirror_biome`), shard
  fields (`ShardZones`, `shard_field_biome` and one `shard_biomes` entry per `ShardZones.Kind`, in order) and the
  lattice (`LatticeZones`, `lattice_biome`), and any `CavernZones` kind (`cavern_biomes`, by name). For a new
  cavern biome placed by shape, add a `CavernZones` (sizes, depths, the hole's side as quarter turns from its shard
  field side), a feature that hollows and decorates it, a `CavernPassage`, and give the biome `"cavern": <name>` in
  `deep_biomes.py`; scattered zones of different kinds keep clear of each other. Shard fields and the lattice are hollowed and built by one feature each
  (`ShardFieldFeature`, `LatticeFeature`, raw generation step), not by a density function: their seeds are set beside
  the mirror's in `MirrorDensityFunction.compileSampler`. Later features of the biomes round them (geodes, lava
  lakes) build into the open space; `ZoneCleanupFeature`, last in every deep biome, clears that out (each chunk
  clears its 3x3 neighbourhood, the area its own features can write to). The lattice also fills open space in a shell
  round its void, so neighbouring caverns don't eat through the wall and leave fragments floating.
- A `CavernZones` kind can sit beside another's zones instead of being placed on its own (`CavernZones(host, ...)`, `beside`):
  the skeleton caverns do, opening into their scale field. Where two meet, `SkeletonCavernFeature.owns` says whose floor a
  column is, and both features lay the bones (either may run last). `ZoneCleanupFeature.DRY` keeps both free of springs
  (out to `SPRINGS` at the sides, further right above).
- Those caverns are features, so ground generated before a hole was known doesn't have them (a second hole near another).
  `LateZones` runs them there afterwards, twice (at once and a minute later), and re-copies the overworld. It leaves a
  cavern out if it would cut an older hole's shaft or caverns, a placed structure or a cave village. `ShardZones.holeSide` first turns
  a later hole's layout to where that happens least. The mirror cave and the showcase are in the density, so they aren't built late.
- `BuriedVillagers`: a villager suffocating in the Last Village's block is moved to the nearest open floor.
- Deep mines: `DeepMine.plan` makes a list of parts, `DeepMine.build` builds a chunk's share from position alone, so the
  same code serves `DeepMineshaftStructure` (worldgen, parts saved in the piece) and `LiftShaft` (built later through
  `ShadowBuild`). `DeepMine.clear` is what mines keep out of: add new special places there. `DeepMine.lit` picks the stretches
  that are lit (`LIT`), about a third; it doesn't touch the plan's random numbers, so layouts stay the same.
- `LiftShaft.kept` is the lift's space, mines included (planned again from the seed, not saved). Anything built by a hole after
  the lift must leave it alone, as `PocketCave.build` does. `LiftWorkshops` is the golem store and smelter off its top station:
  golems look in ten chests before they give up, so keep the store under that.
- No plain ice in worldgen: it melts by any light and leaves water sources. Use packed or blue ice.
- `LiftShaft` stands at a hole's corner because everything else by a hole is on its middle lines. Keep new hole caves
  above Y -560 within about 40 blocks of those lines.
- Huge open spaces need the overworld copy to reach further than usual (you see much more than 6 chunks): the
  showcase, the lattice and shard fields use `FillManager`'s wider spread (`inShowcase`).
- Deep biomes set `sky_color` to their fog colour; without it the overworld's blue sky shows wherever a view runs
  out of blocks. (Night vision still turns a near-black fog light blue: it scales the fog to full brightness.) The zone lookups run on every
  biome query at their depths, so keep them cheap (hashes, no noise) and do them once per query.

## Hole caves and the hole guard

- `PocketCave.system` grows a cave system (winding tunnels that branch and end in rooms) from a point, kept inside the
  cave's footprint and away from the hole; the root cave, snowfall cave and candle warren use it. Many small pieces:
  `PocketCave.build` fills a distance grid piece by piece rather than testing every piece at every block.
- Around holes the deep terrain is replaced by rock cut by `deepworld:guard_caves` (`hole_guard`): two sets of tunnels
  and small rooms from a single short noise octave (vanilla's cheese noise makes rooms tens of blocks across, too big
  by a hole). Tuned so a hole meets a cave about as often as vanilla's cave layers (`GUARD_*` in `generate_worldgen.py`;
  measure with `cavedensity` scans of the 3x3 chunks round a few `hole mark`ed test holes).
- The stopped-time cavern's water is item displays of Polymer items (`DeepContent.FROZEN_WATER`, `FROZEN_WATERFALL`):
  their own models with the pack, light blue glass without. Its mobs are tagged `StoppedTimeFeature.FROZEN`
  (`FrozenMobMixin`). Spectators never get the pack pushed: use `deepworld pack push` in client tests.
- `CavernField.burnsNear`: no lava lakes or pockets in or beside the biomes full of things that burn. Add new ones to `BURNS`.
- Ordinary caverns and fluid pockets keep clear of `CavernZones` caves, or their lakes get cut open.
