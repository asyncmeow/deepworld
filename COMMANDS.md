# Deep World debug commands

All are subcommands of `/deepworld` and need operator level 2 (game master). Commands that use "here" use the position they run at, so `execute positioned X Y Z run deepworld ...` works from the console. `<pos>` is a block position (`~ ~ ~` works).

Output is coloured: headings gold, labels grey, numbers aqua, pass green, FAIL red, "not placed" yellow. Block positions show as green `[x, y, z]`; click one to put `/tp @s x y z` in the chat box (as `/locate` does).

Most commands act on the overworld. `check blockcount` and `check fluidedges` also run in the shadow dimension, via `execute in deepworld:shadow run ...`.

Commands are grouped: `give`, `goto`, `hole`, `place`, `dig`, `sim`, `reveal`, `fill`, `stats`, `check`, `pack`, `audio`, `debug`. Tab completion lists each group's subcommands.

## Items

`/deepworld give <item> [count] [players]` gives you (or the players) any Deep World item; what doesn't fit drops at their feet. Items: `updraft_ore`, `updraft_shard`, `updraft_glider`, `grappling_hook`, `updraft_cushion`, `updraft_column`, `updraft_drill`, `updraft_charge`, `breadth_book` (the drill's enchantment), `nether_coal_ore`, `layer_pickaxe`, `other_hole_log` (the book from the Other Hole's chest). `/deepworld give updraft_kit [players]` gives the set to try: a glider, a hook, a drill, 8 charges, 64 shards, 16 cushions, 16 columns and 4 ore. (These replace the old `pickaxe` and `updraftkit`.)

The layer pickaxe: breaking a block with it clears that Y-layer of the chunk (no drops), walling fluids with glass. It doesn't break bedrock.

The same items are in a **Deep World creative tab** (Polymer). Vanilla clients can't show custom tabs, so open it with `/polymer creative`; a client with Polymer installed shows it as a normal tab. Only operators see it.

## Night vision

`/deepworld nightvision [targets]` gives you (or the targets: names, `@a`, `@p` and other vanilla selectors) night vision with no end and no particles, or takes it away from whoever already has it. Each target toggles on their own; the reply says how many went on and off.

## Going places

Gets something ready near the nearest hole and teleports you to it.

| Command | What it does |
|---|---|
| `goto <target>` | Gets something ready near the nearest hole and teleports you to it. If there's no hole within 16 chunks, the chunk you're in becomes one; if the world isn't revealed, it's revealed. Places the structure if needed, waits for its area to generate (and for the Last Village to finish building), then teleports you with 10 s of resistance and slow falling and some night vision while the overworld copy fills in. Progress messages go to you and the log. Targets: `last_village`, `hole_village`, `golem_store` (the copper golems' store at the lift's top station; the first lift's barrel by the door has the netherite template), `lift_shaft` (in the draft at its top station), `deep_mineshaft` (the first room of the nearest random one), `updraft_cave` (its middle), `root_cave`, `snow_cave`, `candle_warren`, `overgrowth_cave`, `sulfur_cave`, `sulfur_cave_deep` (their middles; about half the holes have a second, deep sulfur cave), `mirror_caves`, `shard_fields`, `lattice`, `low_gravity`, `scale_fields`, `stopped_time` (where the passage from the hole reaches them), `skeleton_cavern` (just inside, from the scale fields), `red_palette`, `blue_palette`, `green_palette`, `purple_palette`, `mono_palette` (the middle of that colour's district in the showcase), `other_hole_a`, `other_hole_b` (their beacons), `showcase` (where its tunnel comes out), `showcase_tunnel` (where it leaves the hole), `mineshaft` (the first-hole mineshaft room; only uses loaded chunks), `hole_bottom`, `sculk_city` and `cave_village` (the nearest). From the console it moves the simulated player instead (start one with `sim dig`). |
| `goto biome <biome>` | The same for the nearest spot (within 2,000 blocks) in a deep biome: `scorched_band`, `deep_caves`, `quiet_strata`, `fossil_beds`, `rust_caves`, `nether_seep`, `glass_strata`, `lush_caves`, `dripstone_caves`, `sulfur_caves`, `deep_dark`, `root_seam`, `candle_warrens`, `snowfall_caves`, `mirror_caves`, `shard_fields`, `lattice`, `low_gravity_caverns`, `stopped_time`, `scale_fields`, `skeleton_cavern`, `overgrowth`. |

## Holes (`hole`)

Marking holes, what a hole passes, and its showcase.

| Command | What it does |
|---|---|
| `hole info` | The nearest hole (within 4 chunks): a header with its chunk and block range, then one row per thing it passes, top to bottom, Y on the left. Includes `[you are here]` (your Y) and `[hole bottom]` (the lowest point dug straight down from the top), merged into one row when you're at the bottom. Rows not placed yet are yellow. **Click a row** to show its details: where it was placed, its middle, where its tunnel meets the hole, sizes, and for the showcase generation and copy progress (counts, %, and an estimate of the time left from the rate since you last asked). Positions only fill in `/tp`; `[dig to]` (on positions inside the hole) digs the hole down to that Y, and `[place]` (on unplaced rows) places that thing for this hole now. The clicks need no confirmation, and only work for players allowed these commands. |
| `hole detail <key>` | What clicking a row shows, by its key (for the console and tests): e.g. `hole_village`, `root_cave`, `mirror_passage`, `low_gravity_passage`, `band:red`, `showcase`. |
| `hole biomes` | The biomes down the middle of the nearest hole, one row per run, Y range on the left. |
| `hole mark` | Marks the chunk you're in as a hole (for worldgen and anchored structures) and queues the area around it for background generation. In shadow chunks already generated, only its own caverns (scale fields, skeleton cavern, low gravity, stopped time, shard field, lattice) are built in. |
| `hole test` | Runs the automated hole tests on 3 new test holes, 4,096 blocks apart: every layer at least 30% non-air, the hole reaches the showcase (huge reachable open space, at least 20,000 blocks well inside it), the floor is closed. Also logs how much of the tunnel centreline is open. Takes a minute or more per hole. Results go to chat and the log. |
| `hole showcase` | Shows the nearest hole's showcase: centre, distance, sampled shape stats (open columns, average height, highest open Y), and how far whole-showcase generation has got. |
| `hole showcasepregen` | Starts generating the nearest hole's whole showcase in the background (about 9,000 shadow chunks for the 1,500-block showcase), nearest the tunnel exit first, pausing while the server's average tick is over 40 ms. Also starts on its own once the world is revealed and a player is within 10 chunks of a hole. Run again to see progress; it resumes after a restart. |

## Placing structures (`place`)

Places a structure by force, beside the chunk you're in or a position.

| Command | What it does |
|---|---|
| `place firstmineshaft` | Places the first-hole mineshaft (full vanilla size, with the storage room) beside the chunk you're in, 20-40 blocks below you. Tries 12 layouts and 3 room overlaps. The room's position goes to the log. |
| `place otherhole` | Places the Other Hole (three passes plus the beacon room) beside the chunk you're in. Fails if any of the space is already copied into the overworld. |
| `place holevillage` | Places the cave village beside the chunk you're in, at about -500, with a winding cave passage to the hole wall. Fails if the space is already copied. Wait for the area to be generated first (see `fill pregen`), or the server will stall while it generates. |
| `place anchored <id>` | Places one of a hole's anchored caves now, beside the hole nearest you (or your chunk): `lift_shaft`, `updraft_cave`, `root_cave`, `snow_cave`, `candle_warren`, `overgrowth_cave`, `sulfur_cave`, `sulfur_cave_deep`, `mirror_passage`, `shard_passage`, `lattice_passage`, `low_gravity_passage`, `scale_fields_passage`, `stopped_time_passage`. Fails if it's placed already or its area isn't generated yet (run it again). For tests where a sped-up `sim dig` outruns generation, so the usual trigger never places them. |
| `place lastvillage <pos>` | Builds the Last Village beside the hole nearest `<pos>`'s chunk (a big chamber and winding galleries with houses dug into the walls, near the floor, built a chunk at a time over about 10 s). If its area isn't generated yet it's queued for generation; run it again once `fill pregenstatus` shows 0. |
| `place engine <pos>` | Starts the Engine at `<pos>`. Says if one is already active. |

## Digging (`dig`)

Clearing the chunk you're in, to test the reveal. (The layer pickaxe is under `give`.)

| Command | What it does |
|---|---|
| `dig clearto <y>` | Clears the chunk you're in from the top of the world down to Y `<y>` (inclusive), keeping bedrock and walling in neighbouring fluids with glass. Counts as digging, so the fill leaves it open. Doesn't pause the reveal. |
| `dig exposebedrock` | Clears the whole chunk above the bedrock band in the chunk you're in, down to the bedrock itself, walling fluids with glass. Doesn't pause the reveal: run `reveal pause` first if you don't want it to fire (the bedrock is now open to the sky, so it will). |
| `dig clearchunk` | Same, but leaves one layer of blocks above the bedrock in each column. Also walls fluids. |

## Simulated player (`sim`)

A fake player that digs chunk [0, 0] down, for tests and profiling.

| Command | What it does |
|---|---|
| `sim dig [ticks] [stop]` | Starts a simulated player digging chunk [0, 0], from your Y down, one layer every `ticks` ticks (default 4), stopping at Y `stop` (default: the floor). Logs tick time, memory and fill counts every 10 s. Used for profiling and for quick structure checks (`simdig 1 -1200` reaches the Other Holes in about a minute). |
| `sim move <pos>` | Moves the simulated player there (it keeps loading chunks around itself, like a player). |
| `sim stop` | Stops the simulated dig. |

## Reveal (`reveal`)

| Command | What it does |
|---|---|
| `reveal pause` | Stops the reveal trigger being checked, until `reveal resume` or a restart. |
| `reveal resume` | Un-pauses and checks the trigger right away (179 of 256 columns with bedrock open to the sky, within 1 chunk of a player). Says whether it fired. |
| `reveal now` | Starts the reveal now, from your position, whatever the trigger says. |
| `reveal undo` | Puts the bedrock band back and marks the world as not revealed. Anything you dug stays dug. |
| `reveal progress <pos>` | Reveal and fill progress for the chunk at `<pos>`: columns cleared, blocked, untouched, the lowest natural block left, tracked changes and solid blocks dug (a chunk becomes a hole at 1,536 dug), how many columns have bedrock open to the sky, whether the world is revealed. |

## Fill: copying the shadow into the overworld (`fill`)

| Command | What it does |
|---|---|
| `fill area <pos>` | Copies the section at `<pos>` and the 8 around it (3 x 3 chunks, same Y) from the shadow now. |
| `fill section <pos>` | Copies just the one section containing `<pos>`. |
| `fill compare <pos>` | Compares the overworld section at `<pos>` with the shadow's and reports the number of mismatched blocks (0 means the copy is exact). |
| `fill pregen` | Queues the shadow chunks within 8 chunks of your chunk for background generation. |
| `fill pregenstatus` | How many shadow chunks are queued or generating, plus a few diagnostics. |
| `fill recopy [radius]` | Copies the deep terrain (below the band) within `radius` chunks of you (default 1, at most 8) again from the shadow. Blocks you or others changed are kept. For anything in the shadow that didn't make it into the overworld copy. |
| `fill resetchunk` | Regenerates the chunk you're in as a pristine vanilla chunk, then teleports you to the surface. Needs a player. |

## Statistics (`stats`)

Console statistics for profiling.

| Command | What it does |
|---|---|
| `stats fill` | Toggles fill statistics in the console, every 5 seconds (sections copied, time, shadow loads, chunk resends, sections copied out of sight and waiting). |
| `stats net [reset]` | What the server has sent to clients since the last reset: totals and the top packet types by bytes (before compression), plus bytes on the wire. |
| `stats net watch <seconds>` | Logs a line every N seconds (0 = off): bytes sent per second, tick time average and max, loaded chunks, heap, the first player's position. |

## Checks (`check`)

Worldgen and structure checks. `check blockcount` and `check fluidedges` also work in the shadow via `execute in deepworld:shadow run ...`.

| Command | What it does |
|---|---|
| `check scale` | The scale the scale fields want at the command's position (works from the console with `execute positioned`). |
| `check effects` | For each player (the simulated one included): position, biome, scale from the scale fields (and what the field wants there), low gravity on or off; and how many overgrowth hearts are breathing (and how many are big), with how many veins they have out. |
| `check villages` | Lists the Last Village, the hole villages, the nearest sculk cities (within 2,000 blocks), and the nearest random cave villages (within 1,000). Stands in for `/locate`, which can't find these. |
| `check structures` | Counts structure starts within 24 chunks: per structure, the count, the lowest and highest Y, how many are below -64, and examples. |
| `check biomemap` | Biome share in 3 depth zones (Faint, Strange, Alien), sampled over 1,024 x 1,024 blocks around you, plus the biomes down the column you're in. |
| `check caverns` | Side caverns within 300 blocks: position, radii, and dry, water or lava. |
| `check lakes` | Checks flooded caverns nearby for lake blocks that have air or another fluid beside or below them. |
| `check floatingfluids` | Counts fluids with air directly below, in copied sections within 3 chunks. |
| `check fluidedges <from> <to>` | In the box, counts fluid sources, the ones with an open side (air beside or below), and those among them with no scheduled fluid tick ("stuck", they won't flow). |
| `check density <pos>` | The shadow's final terrain density at `<pos>` (negative is open), the block there, the showcase and tunnel values, and the hole-guard weight. For working out why something is solid or open. |
| `check blockcount <block> <from> <to>` | Counts a block in the box, in loaded chunks only. Use `forceload` first for far areas. Takes a block state like `sculk_shrieker` or `lava`. |
| `check mirror` | For each mirror zone within 200 blocks: how many blocks in its core match their reflection (solid or open), how much is open, and how many ore blocks match their reflection's block. Only loaded chunks count. |
| `check zones` | For the hole whose chunk you are in, in the server log: each of its caverns, where it is, and in how many of its chunks it's really open. |
| `check brand` | Shows the server brand (should be `vanilla`). |

## Resource pack (`pack`)

| Command | What it does |
|---|---|
| `pack` | The pack's URL, SHA-1 and size, and each online player's pack state (loaded, pushed, declined, failed_download, timed out...). |
| `pack push` | Sends the pack to you now, without the staged blackout. |
| `pack staged` | Sends it to you with the staged blackout (blind, frozen and invulnerable until your client answers, 30 s at most), as players get it the first time they go below the band after the reveal. |

## Audio (`audio`)

Music and sound from `config/deepworld/audio/` (made, with an example, the first time `check` or `reload` runs). How to use it: `docs/audio-setup.md`. Scenes, cues and beds play by themselves. With none in use, nothing changes for players.

| Command | What it does |
|---|---|
| `audio check` | Reads the folder and lists every mistake (red) and note (yellow), with line numbers. Changes nothing. The log has the full list. |
| `audio reload` | The same, then uses it. With a mistake, the last good settings stay in use. Changed volumes and fades apply while the music plays; if a sound changed, players who have the audio pack get the new one. |
| `audio now` | Your depth, biome and zone, the place, the scenes that fit (best first), the biome's bed, when random cues are due, each layer's volume right now, the fade, and when the next pass starts. |
| `audio depth <y>`, `audio depth off` | Scenes play to you as if you were at that depth, wherever you are. |
| `audio play <name>` | Plays a scene, bed or file to you, wherever you are, instead of what fits (a cue: over it), sending you the audio pack first if needed. Layers that follow depth play at their loudest, or for the `audio depth` you've set. |
| `audio play off` | Back to the scene that fits (also ends `audio depth`, `audio stop`, `audio solo`, `audio mute` and `audio volume`). |
| `audio stop` | No scenes or cues for you, until `audio play off`. Beds go on (Ambient slider). |
| `audio solo <layer>`, `audio mute <layer>` | Only this layer, or without it, for you. The layer is its file's name, with or without folder and ending. The same again undoes it. |
| `audio volume <dB> <layer>` | Tries a volume (0 or less), for you, and shows the line for `audio.toml`. |
| `audio sliders` | A link to a page with sliders for all of it, which can also save to `audio.toml`. On the server's computer only, unless `audio_sliders_address` in `config/deepworld.properties` says otherwise; port: the game's plus 3, or `audio_sliders_port`. Off until someone runs this. |

## Debug toggles (`debug`)

| Command | What it does |
|---|---|
| `debug randomticks` | Toggles whether random ticks below the band run only within 6 sections (96 blocks) of a player's height (the default) or everywhere, as in vanilla. For comparing performance; resets on restart. |
| `debug charge <pos> <shards>` | Spikes an updraft charge into the top of the block at `<pos>`, holding 0-3 shards, and sets it off. |
| `debug drill <pos> [breadth]` | You (or from the console, the simulated player) break the block at `<pos>` with a new updraft drill in survival mode, with or without Breadth. Says what charge it used. |

## Updraft charge strength (`charge`)

For tuning charges in-game. Changes apply to the next charge set off and are saved in `config/deepworld.properties` (`charge_energy`, `charge_softest`, `charge_reach`; empty = the default).

| Command | What it does |
|---|---|
| `charge` | Shows the three values, and how many blocks a shard breaks with them. |
| `charge energy <10-20000>` | How much rock each shard breaks (default 1200). Twice as much is about a quarter more radius; 8 times as much is twice the radius. |
| `charge softest <0.1-50>` | The least hardness any block counts as (default 2; deepslate is 3, stone 1.5, netherrack 0.4). Lower makes charges bigger in soft rock only. |
| `charge reach <1-24>` | No block further than this from the charge breaks, however much energy is left (default 8). |
| `charge reload` | Reads the values from the config file again, after editing it by hand. |
| `charge reset` | Back to the defaults (empties the values in the config). |

## Test server

`/tmp/dw-run.sh <name> <commands-file> [keep]` runs one on port 25566 with a fresh world (unless `keep`). In the commands file, `#sleep N` pauses and `#waitfor <regex> [timeout]` waits until a log line matches (much faster than fixed sleeps). It's a local script, not part of the repo.

## Related config

- `config/deepworld.properties`: `charge_energy`, `charge_softest` and `charge_reach` (see above), and `resource_pack_url` (where clients download the pack on a real server; the hosted zip must match the SHA-1 in the log), or leave it empty and the mod serves the pack itself over HTTP on `resource_pack_host:resource_pack_port` (port 0 = game port + 2, so 25567 for a server on 25565). The pack's source is `src/main/resources/deepworld_pack/`; textures come from `tools/make_pack_textures.py`.

- `runServer` uses ZGC (avoids the garbage-collection pauses G1 had); start it with `-Pdeepworld.g1=true` for G1.
- `-Pdeepworld.runDir=run-test` and `-Pdeepworld.buildDir=build-test` run the test server without touching `run/` or `build/`.
