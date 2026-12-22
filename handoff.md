# Deep World — implementation spec

Handoff for a Claude Code session. Read this whole file before writing code. Work milestone by milestone (see "Milestones"); each has checks. When something here conflicts with what you find in the actual game source, trust the source and note the discrepancy. Items marked **(verify)** come from memory of earlier versions, not the 26.4 source.

## What we're building

A server-side **Fabric** mod for a "HoleSMP"-style survival server. In HoleSMP, players mark out a few chunks *after* worldgen and dig them out completely. This mod secretly extends the overworld far below vanilla's floor:

- The overworld runs from **Y 319 down to a bedrock floor at Y -2032** (`min_y: -2032`, `height: 2352`).
- **Above Y 0 the world is identical to vanilla** for the same seed. **From Y 0 down to -64 it is vanilla-plausible**: subtly changed caves, nothing a player could point to.
- A **real vanilla-pattern bedrock band at -64 to -60** seals the vanilla world off from the deep world until a dug-out hole exposes that bedrock to sunlight. Then it cracks away and the deep world opens to everyone.
- Below -64, content gets **stranger and more frequent with depth**: custom cave biomes, odd block strata, side caverns, custom structures.
- Deep content is generated in a same-seed **shadow dimension** and **copied in lazily** as players approach.

### Hard constraints

- **Clients are unmodded vanilla.** Only vanilla blocks, items, entities, particles and sounds. Anything synced to the client (biomes, dimension type) must use only fields vanilla understands. Custom visuals come later, via display entities plus a server resource pack.
- **Server-side only.** No client mod, ever.
- **Target version:** Minecraft Java 26.4, released 2026-12-08 (verify). The game ships unobfuscated, so use its own names.
- Keep worldgen in **JSON** (bundled in the mod's `data/` folder, which loads as a built-in datapack) wherever vanilla allows. Use mixins and code only where JSON can't do it.
- **Features are limited to a 3×3 chunk area** (26.4 validates this). Anything bigger (caverns, strata, villages, Engines, the Other Hole) must be a density function or a structure, not a feature.

## Verified facts from the 26.4 source

These were checked by reading decompiled 26.4 source.

1. **Lava below -54 is hardcoded.** `NoiseBasedChunkGenerator.createFluidPicker`:
   ```java
   FluidStatus lavaStatus = new FluidStatus(-54, Blocks.LAVA.defaultBlockState());
   ...
   return y < Math.min(-54, seaLevel) ? lavaStatus : seaStatus;
   ```
   `Aquifer.NoiseBasedAquifer.computeSubstance` checks this before any aquifer logic, so every open noise cell below -54 becomes lava. Disabling aquifers doesn't help. → **Mixin.**
2. **Aquifer lava chance:** `Aquifer.computeFluidType` turns aquifers with a fluid surface ≤ -10 into lava when `|lavaNoise| > 0.3` (cells 64×40×64). → **Mixin** (owner decided).
3. **Terrain is pinned to -64** (`NoiseRouterData`; all data-driven, fix in JSON):
   - `slideOverworld` → `slide(caves, -64, 384, …)`: the bottom slide fades -64 → -40 and clamps solid below.
   - Noodle caves are limited to Y -60…320.
   - Depth gradient `yClampedGradient(-64, 320, 1.5, -1.5)` is flat below -64.
   - `preliminary_surface_level` searches down only to -64.
   - `DENSITY_Y_ANCHOR_BOTTOM = -64`.
4. **Ore anchors** (`OrePlacements`):
   - `aboveBottom` (would move to -2032): diamond small/large/buried `aboveBottom(-80..80)`, lower redstone `aboveBottom(-32..32)`.
   - `bottom()` → absolute (would be stretched over ~2,000 extra blocks): iron small (bottom→72), redstone (bottom→15), lapis buried (bottom→64), tuff (bottom→0), infested (bottom→63), gravel (bottom→top).
   - Everything else checked is absolute.
   - **This list covers ores only.** Geodes, monster rooms, lower fossils, springs and cave-biome decoration very likely use bottom-relative heights too (verify). Milestone 2 includes a full audit.
5. **Carvers** (`Carvers`): `cave` and `cave_extra_underground` start at `aboveBottom(8)`; canyon is absolute 10..67.
6. **Bedrock floor surface rule** is anchored `aboveBottom(0..5)` (not re-verified in 26.4). It moves to -2032 automatically, which is right for the real floor. The -64 band needs its own rule with absolute anchors.

## Vanilla behaviours that break with a deeper world (verify each in source)

- **Mob spawning:** natural spawning picks a random Y between the world bottom and the surface. With the bottom at -2032, surface and farm spawn rates would drop many times over. → **Mixin:** clamp the vanilla spawn range to ≥ -64. Before the reveal that's the only range. After it, run separate extra attempts below -64 only in chunks with filled sections near players.
- **Nether portals / chorus fruit:** placement is capped at `min_y + logical_height`. With `logical_height` 384 and `min_y` -2032, that cap would be -1649. → Set `logical_height` to 2352 **and** mixin-clamp portal search/creation to ≥ -64 (≥ -60 before the reveal).
- **F3:** 26.4 redesigned the F3 overlay. Check that nothing on it reveals the world's min Y or height before the reveal. Don't turn on `reducedDebugInfo`: HoleSMP players rely on coordinates and would notice right away.

## Architecture

### 1. Dimensions and worldgen

**Overworld** (what players are in):
- `dimension_type/overworld.json`: `min_y: -2032`, `height: 2352`, `logical_height: 2352`.
- Above -64: vanilla worldgen, with the pinned-to--64 fixes (fact 3) applied so the shape above Y 0 stays identical, ore and feature anchors made absolute (fact 4 audit), and the subtle cave tweaks of section 3.
- **Bedrock band at -64 to -60**: vanilla's bedrock pattern (positional random, absolute anchors; y = -64 always fully solid). Caves above end at it; vanilla lava above -64 rests on it.
- **Below -64: placeholder deepslate.** Constant solid density below the band. **No features, carvers or structures are placed below -64 in the overworld.** Everything down there comes from the shadow dimension.
- Real bedrock floor at -2032.

**Shadow dimension** (players never enter):
- Same seed and same biome source, but its own dimension type covering only the deep range, e.g. `min_y: -2032`, `height: 1984` (top at -48), so generating a shadow chunk doesn't pay for the surface. Make sure its top slide doesn't affect anything below -64.
- Has the full deep worldgen: density, features, carvers, structures, fluids.
- **Milestone order:** milestone 2 builds the deep worldgen directly in the overworld so it can be tuned by flying around. Milestone 7 moves it into the shadow dimension and turns the overworld's deep range into placeholder.

**Biomes:** a **custom biome source** in the mod, shared by both dimensions. Above -64 it delegates unchanged to vanilla multi-noise. Below -64 it picks deep biomes with its own rules (strangeness ramp plus noise). This avoids multi-noise's ±2 parameter limit, where vanilla's depth is already 1.5 at -64. Biomes only need vanilla-understood fields, since they're synced.

### 2. Strangeness ramp
One curve drives everything: `s(y) = 0` above -64, rising to `1` at -2032, eased (squared). Zones for tuning: **Faint** -64→-500, **Strange** -500→-1200, **Alien** -1200→-2032 (owner approved).

It feeds into:
- **Biomes** (via the custom biome source): shallow deep biomes appear as rare pockets, deeper ones take over.
- **Terrain:** new density layers multiplied by the ramp (stranger strata, caverns opening off the hole walls; no inverted terrain or floating chunks, since the hole gets dug out).
- **Features** (small only): a custom placement modifier that scales count or rarity by `s(y)`.
- **Structures:** depth-band structure sets with tighter spacing deeper, plus a custom structure type that can place several starts down one column.

### 3. Subtle cave tweaks in the deepslate layer (y 0 → -60)
Faded in with `yClampedGradient` from 0 down to -64, so the stone layer stays identical to vanilla:
- Caves **don't close off**: full size (or wider) all the way to the bedrock band.
- A slight **downward lean** in spaghetti and noodle caves.
- Optional: faint periodic ledges, fewer aquifers (drier), occasional sealed air voids, a wobbly stone/deepslate boundary.

### 4. Foreshadowing above -64
Very rare, and passable as **rare variants of vanilla structures**: a sealed deepslate-brick mineshaft room with dead redstone, archaeology (suspicious sand/gravel) loot with torn written-book "log" pages, one survey-marker sign with a depth that doesn't add up. No new items or mechanics above -64, nothing pointing downward.

### 5. The seal, the reveal and the band conversion
**Before the reveal:**
- The bedrock band is real, so the server and clients agree on everything (mobs, water, collision).
- The only packet change: for every client, send **air for all sections below -64** (so freecam sees vanilla-like void, not a slab of placeholder deepslate).

**Change tracking:** persistently track, per position, whether the block there has **changed since generation**. Use it for the reveal trigger and the Engine guardrails.

**Reveal trigger** (per chunk; the first chunk to pass triggers a global reveal):
- **A, hole reached bedrock:** at least ~70% of the chunk's columns have **every generated block above the band changed since generation**. It doesn't matter what's there now: placed stairs, a beacon pyramid, fallen gravel, cobblestone from lava and water all count as cleared. Fluids are ignored.
- **B, sunlight:** at least ~16 band columns in that chunk have sky light 15 directly above the band's top.
- **Daylight** required (sun up; optionally not raining). If A and B are met at night, it fires at sunrise.
- **Before the trigger:** sunlit bedrock (or bedrock with sky light ≥ 12) emits faint smoke/ash particles.
- **On trigger:** rising particles, deepslate-crack and amethyst sounds, cracks spreading from the sunlit patch, then the band in that area is replaced by deepslate in an outward wave, revealing the filled content below. Flip a persistent **global revealed flag**.
- Admin command to force the reveal manually.

**After the reveal:**
- Stop sending air below -64.
- **Convert the band everywhere, lazily:** on chunk load (and in already-loaded chunks near players), replace the band with deepslate and mark the chunk converted. Chunks generated after the reveal convert on first load. Otherwise players digging elsewhere would hit unbreakable bedrock.

Why not a Y check: players strip-mine at Y -58/-59 for diamonds, and bedrock can't be broken, so the server has to decide the moment.

### 6. Fill pipeline (shadow → overworld)
- **What triggers fill:**
  - **Before the reveal:** only the region under chunks making progress toward trigger A (e.g. ≥ 50%), so the reveal has content ready. Copy blocks, but **hold entities** until the reveal, or freecam would show mobs floating in the void. Players mining at -59 elsewhere trigger nothing.
  - **After the reveal:** any player approaching unfilled deep sections.
- **What gets copied:** blocks; biomes; block entities; entities; **POI data** (villager workstations, beds, bells); **structure starts and references** (needed for "inside a structure piece" checks and structure-aware spawning); **scheduled block and fluid ticks**. Then recalculate light and heightmaps.
- Track filled sections so nothing is copied twice.
- Precompute connected air pockets and structure bounding boxes in the shadow dimension, so **whole caverns and structures are filled at once** (with a cap).
- Generate off-thread, copy in slices per tick, prioritized by distance along the player's line of sight. Handle falling players by filling along the fall path.
- Prior art for confidence: WorldEdit `//regen` (temporary same-seed world → copy), vanilla's 1.18 below-zero retrogen (`RetroGen`).

### 7. Fluids
- Above -64: vanilla, including lava in caves between -54 and -60 (it rests on the bedrock band).
- Below -64 (shadow worldgen): mixins replace the -54 lava cutoff with a depth-dependent picker (mostly air in caves, with water pockets and dry zones, lava rare) and apply the same rule to `computeFluidType`'s lava-aquifer chance.

### 8. Anchored structures (placed on demand)
Some content must be near where players actually dig, and holes are marked after worldgen. So these are placed on demand, **into the shadow dimension, before the chunks they occupy are filled** (overwriting already-generated shadow chunks is fine if nothing has been copied from them yet):
- **Trigger:** whichever comes first, a hole (by trigger-A progress) passing the structure's depth, or fill being requested at that depth near any player (players can reach depth through caves).
- **Placement:** a few chunks to the side of the hole or player, in unfilled and unrevealed space; connected to the hole wall by a tunnel or opening, so it's found as a side area.
- Save locations persistently.
- Used by **the Other Hole** and **the Last Village** (section 10).

### 9. Resource pack (late milestone)
- Pushed once the player is in the deep world, during a staged moment (darkness/blindness, a fall, a "blackout"). Freeze the player and make them invulnerable until the client reports "successfully loaded," with a timeout. Not required; write a custom in-world prompt message. Keep the pack after players go back up.
- Nothing needs the pack until well after the transition. Custom visuals are **display entities using the `item_model` component**, shown only to players whose pack loaded, with vanilla-looking fallbacks for everyone else. Don't hijack vanilla block states.

### 10. Content (after the systems work)
- **The Other Hole** (Strange, anchored): a chunk-wide shaft at 30–45°, placed so it crosses the players' hole wall once, with a side branch opening into the hole again deeper. A half-wrong beacon pyramid whose beam is a display entity pointing *up the shaft*, glitching in colour (stained-glass block swaps) and brightness (`brightness` override, interpolated `transformation`), worse up close, with off-pitch beacon sounds. Odd effects in a radius; **negative effects only inside the structure's pieces** (check against the piece containing the player, not the overall bounding box). Abandoned tools and a written log. Lore: dug by an Engine that broke down.
- **The Engine** (all zones): a server-scripted state machine (real dust, comparators and pistons for looks; it doesn't need to work as redstone). Completeness grows with depth: shallow ones are skeletons, mid ones partly run, fully working from about -1600. Optional: parts found deep can complete shallower Engines. Triggered by fixing its beacon or setting its inputs (levers, lectern book, item frames, hopper). A wind-up animation covers async path scoring: try ~64 headings (small pitch, one bend allowed) within 300–1,000 blocks, score by custom structure pieces hit (structure starts computed only to the structure-start stage, like `/locate`) plus custom-biome and cavern volume (sample the biome source and density functions), plus a strong bonus for the Last Village's saved location. Then **blast a tunnel** as a travelling wave of capsule-shaped carves (roughly 20–40 blocks/s, radius ~3), with explosion particles and sounds. **No real explosions.** Carved ores drop as items; every other carved block vanishes. Stop or skip at positions changed since generation that aren't air (player builds). Warning rumble for players in the path. Batch updates per section. The wave triggers fill ahead of itself.
- **Cave villages** (all zones, stranger with depth): jigsaw villages with a fixed start height inside caverns (pair with a cavern density layer or terrain adaptation). Houses built into walls, bridges and scaffolding, mushroom and glow-berry farms, wheat lit by **redstone lamps powered by hidden redstone blocks** (cutting the power darkens the fields). Deeper villages: paler materials, smaller villagers (`scale` attribute). Custom cartographer trades selling maps to deep structures. Villager skins are limited to vanilla types until the resource pack.
- **Finale: the Last Village** (near -2032, anchored, one per server): the deepest cave village, built around a ceiling lamp grid shaped like the sun. Its villagers have the only trades that explain who built the Engines. Anchor depth about -1700. Reached through a lamp-lit tunnel from the hole wall near the bottom. Engines near the bottom of other holes aim their blasts at it.
- Biome and structure backlog: Quiet Strata, Fossil Beds, Survey Markers, the Buried House (Faint); Underground Overworld lit by lamps, Rust Caves, Nether Seep, Hanging Village, Vault Halls (Strange); The Grid, Glass Strata, The Copy, Monolith Fields (Alien).

### Cross-cutting
- Never expose `/seed`.
- Item-entity load from mass digging: plan to merge drops aggressively or send them to storage.
- Performance mods: ScalableLux (lighting) and C2ME (parallel chunk gen) are recommended, but 26.4 is new and they may not be updated yet. Don't depend on them; check compatibility with the mixins if added.

## Milestones

Do them in order. Each ends with a runnable server and the checks listed.

1. **Project setup.** Fabric server-side mod skeleton for 26.4, a dev server run config, a bundled datapack folder. *Check:* server boots; a vanilla client connects.
2. **Dimension + deep worldgen (in the overworld, for tuning).** Dimension type, noise settings, density-function fixes, bedrock band at -64, real floor at -2032. **Audit every placed feature, carver and structure for `aboveBottom`/`bottom()` anchors** and make the vanilla ones absolute. *Check:* terrain above Y 0 is identical to a vanilla world with the same seed; diamonds, geodes, monster rooms and fossils still appear at vanilla depths; below the band, caves exist.
3. **Vanilla-behaviour fixes.** Spawning clamp and portal/chorus clamp. *Check:* surface and mob-farm spawn rates match a vanilla world; nether portals link normally; F3 shows nothing unusual above -64.
4. **Fluid mixins.** *Check:* above -64 fluids match vanilla, including lava resting on the bedrock band; below -64 caves follow the depth rule, not lava.
5. **Deepslate cave tweaks.** *Check:* above Y 0 still identical to vanilla; caves in deepslate run full size into the bedrock band.
6. **Custom biome source + one test deep biome** with very obvious fog colour. *Check:* above -64 biomes identical to vanilla; the test biome appears where intended.
7. **Shadow dimension + fill + change tracking.** Move the deep worldgen into the shadow dimension; overworld below -64 becomes placeholder with nothing placed there. *Check:* fill copies everything in the fill list; filled sections match the shadow dimension; no section copied twice; no main-thread spikes when filling a big cavern; villagers in a copied village keep their jobs and beds.
8. **Freecam void + reveal + band conversion.** *Check:* freecam shows a vanilla floor and void; mining at -59 elsewhere triggers no fill; a 1×1 shaft to bedrock doesn't trigger; a dug-out chunk with stairs, a beacon and fallen gravel on the floor does, in daylight only; after the trigger, the band converts everywhere players go and new chunks convert on load.
9. **Depth-scaled placement modifier + structure sets**, then the custom multi-start structure type.
10. **Anchored structures + content:** the Other Hole, the Engine, cave villages, foreshadowing variants, the Last Village. *Check:* a hole passing an anchor depth gets the structure beside it, in unfilled space; a player reaching that depth through caves triggers it too; a second hole's bottom Engine aims at the Last Village.
11. **Resource pack hand-off** and display-entity visuals.
12. **Optional: per-client reveal layer.** Clients see placeholder deepslate in filled sections until reachable via the section visibility graph (the per-section face-connectivity data the client uses for occlusion culling). **Always reveal the player's own section, its 26 neighbours and any section they interact with**, since players constantly dig into new sections. Only build this if network or client load from filled deep areas turns out to be a problem.

## Open questions for the owner
- Exact reveal-trigger thresholds (70% / 16 columns / 50% pre-fill) after playtesting.

## Changes after Luna's review (2026-12-13)
- Real bedrock band at -64 instead of packet-only fake bedrock; the packet layer is now only "air below -64 before the reveal," plus band conversion after.
- Fixed contradictions: lava above -64 is vanilla and rests on the band; "identical above Y 0, plausible 0 to -64"; deep worldgen moves to the shadow dimension in milestone 7; the Other Hole crosses the hole once plus a branch; fill before the reveal limited to hole chunks, with entities held back.
- Added: spawning and portal mixins, a custom biome source, the full feature-anchor audit, the expanded fill list, "changed since generation" tracking, a shorter shadow dimension, anchored structures triggered by hole or player depth, the 3×3 feature limit, and 26.4 notes.
- The per-client reveal layer is now optional (milestone 12).