# Deep World: notes for agents

A server-side Fabric mod for Minecraft 26.4 (Mojang names, unobfuscated). It extends the
overworld down to Y -2032 behind a bedrock band at -64..-60. Deep terrain is generated in a
same-seed **shadow** dimension and copied into the overworld lazily as players get near. When
a hole dug from the surface exposes the band to the sky, the band breaks (the **reveal**) and
the deep world opens up.

Read these first:
- `handoff.md`: the original spec, milestones and verified 26.4 facts.
- `TODO.md`: the owner's feedback, round by round, and what's done, unchecked or still to do.
  Add to it as you go (it's the shared record between sessions).
- `COMMANDS.md`: every `/deepworld` debug command.

It's a git repository, on GitHub since 25 Dec (`origin`, public: nothing private or secret in commits): work directly on `main` (the owner is fine with that; a bad change
can be undone by going back to an older commit). Commit in small, working steps so that stays easy. Don't push without asking.
`.github/workflows/build.yml` builds the jar on every push to `main` and every pull request; it's the run's artifact. It uses Java 25 and overrides the Java path in `gradle.properties`.

## Owner's preferences

- **Never touch the owner's server.** It runs from `run/` on port 25565, building into `build/`.
  Test on your own server (`run-test/`, port 25566, building into `build-test/`). Don't stop,
  kill or rebuild into anything the owner's server uses. Before stopping a test server, check
  it's yours (its working directory is `run-test`).
- **Build with** `./gradlew build -Pdeepworld.buildDir=build-test -q`. Building into `build/`
  while the owner's server runs can break it (it loads classes lazily).
- When the owner is reviewing ("don't fix yet"), only add notes to `TODO.md`; fix when they say so.
- Dependencies are welcome where they make the code simpler or better tested (Polymer is one).
- **Clients are vanilla.** Server-side only, no client mod. A server resource pack is used, but
  it's pushed only after the reveal: nothing before the reveal may need it or give the deep
  world away.
- Everything should be obtainable in survival without mob drops (recipes included), and the
  owner plays without knowing more than players do (so recipes unlock in-game, not by being told).
- Worldgen changes need a fresh world. Say so when reporting. To reset: stop the server, **wait
  for the process to exit** (it saves while shutting down and writes files back otherwise), then
  delete `run/world`.
- Keep worldgen in JSON (`src/main/resources/data/`) where vanilla allows; mixins and code only
  where it can't.

## Testing

`tools/test/run-test-server.sh <name> <commands-file> [keep]` starts a test server (a fresh
world unless `keep`), feeds it console commands from the file, stops it, and waits for it to exit.
- Command file lines: console commands; `#sleep N`; `#waitfor <regex> [timeout]` (waits for a
  new log line matching the regex). Wait a few seconds before the first command.
- The log is `/tmp/deepworld-<name>.log`; `/tmp/dw-<name>.done` appears when it's finished.
- Run it in the background with `nohup ... &` for long runs and poll for the done file.
- Worldgen tests can run the game faster: `tick sprint <ticks>` before a `sim dig`, `tick sprint stop` after it.
  Timings from a sprinted run mean nothing, so performance (mspt, profiles; 15-30 min) is a separate run at normal
  speed, done while waiting on the owner or after a big set of changes that already passes the fast tests.
- A test seed goes in `run-test/server.properties` (`level-seed`); put it back afterwards.
- Don't run Gradle for anything else while a test server is starting: its classes can vanish under it (NoClassDefFoundError).
- Write command files with a script (`printf` or Python), not a heredoc pasted into the terminal:
  the terminal has injected escape codes into them before.

Screenshots from the test client: `vanilla_client.py launch --shots` loads a Java agent (not a mod;
`tools/client/shotagent`, build it with its `build.sh`) that hides the HUD and, for each file `<name>.req` written
to `run-client/shot-requests/`, saves `run-client/screenshots/<name>.png` with the game's own F2 code, then writes
`<name>.done`. `<name>.act` files play instead: one action a line (mine, use, sneak, pick a slot, move items in a menu,
count the blocks the client sees...; listed in `ShotAgent.act`), through the game's own key bindings. With `--shots` the client opens in the background and can't move, capture or
hear the real mouse (the agent blanks those SDL calls); clicks in menus are `mouse <slot> 1|3`. Run one driver script at a time. (macOS screen capture doesn't work: the app has no Screen Recording permission.)

Profiling with a real client: `tools/test/profile-with-client.sh <name> [seed]` runs a fresh test
server and a plain vanilla 26.4 client (`tools/client/vanilla_client.py`; `setup` downloads it once
into `run-client/`), which follows a simdig to the floor as a spectator, then visits the showcase
and the Last Village. Results (server log with `netstats` lines, spark profiles, client JFR) go in
`profiles/<name>/`; summarise with `tools/profile/analyze_run.py` and read spark profiles locally
with `java -cp run-test/mods/spark-*.jar tools/profile/SparkReport.java <file> [thread] [top] [window|list]`.
The client opens a window and draws a lot of power through the owner's dock: **ask before each run.**

Comparing server-side mods: `tools/test/modtest.sh <mods dir> baseline <prefix>[+<prefix>]...` runs a server-only
simulated dig and copy check per setup (copying the named jars into `run-test/mods` for that pass only);
`tools/profile/compare_modtests.py <setup>...` tabulates them. The owner's server runs Lithium, Krypton and C2ME.

Useful console commands for tests (all in `COMMANDS.md`):
- `execute positioned X 70 Z run deepworld sim dig <ticks> <stopY>`: a simulated player digs a
  hole down from there (registers the hole, triggers the reveal and the anchored structures).
- `execute in deepworld:shadow run deepworld check blockcount <block> <from> <to>`: counts blocks
  (forceload the area first; `forceload` straight after startup can fail, sleep first).
- `deepworld goto <target>` and `deepworld hole info`: find and build structures by a hole.

Checking saved worlds: `tools/test/village_check.py` (every door, bed and workstation reachable; `town` for the Last Village),
`village_map.py` (the Last Village from above), `lava_by_biome.py` and `compare_shadow_overworld.py` read region
files with `anvil-parser2` (in `/tmp/sparkvenv` on the owner's machine; install it if missing).
`last_village_neighbours.sh` runs its own test server: whether random cave villages by the Last Village get buried.
`slice.py` draws a map or cut of any saved area as a PNG (quickest way to see a new cave without a client);
`entity_copy_check.py` lists display entities that are in the shadow but not the overworld.
In a wait loop don't `pgrep -f runDir=run-test`: it matches the loop itself, and the runner then kills your shell. Wait for the `.done` file.
Start the next run only once the last one's `.done` exists: the old runner's clean-up ends any test server it finds.
26.4 chunks store palette entries as `{id, properties}` or bare strings; the readers handle both.
The owner's world on disk is only current after `/save-all` (or a shutdown).

Don't run `spark health` or stop a `spark profiler` with an upload: they publish a report on spark's website. Use `spark tickmonitor`, `spark tps`, or save to a file.
Minecraft hides exceptions thrown by commands; run with `JAVA_TOOL_OPTIONS="-Xlog:exceptions=info:file=<path>"` to see them.

A headless server can't test anything that needs a real client: input-driven movement (glider,
columns, hook), what the client draws, resource pack loading. Say what's unchecked and ask the
owner to look.

Reading the game's code: the merged jar is
`.gradle/loom-cache/minecraftMaven/net/minecraft/minecraft-merged-*/26.4/*.jar` (use `javap`;
the client jar with assets is `~/.gradle/caches/fabric-loom/26.4/minecraft-client.jar`). Polymer
jars are under `~/.gradle/caches/modules-2/files-2.1/eu.pb4/`.

## 26.4 API notes (things that surprised us)

- Command arguments: `net.minecraft.commands.arguments.IntegerArgument.integer/getInteger` and
  `StringArgument`. Brigadier's own `IntegerArgumentType` fails with "Invalid argument type".
  Custom suggestion providers crash ("Invalid suggestion type"): use literal subcommands.
- `Blocks.IRON_CHAIN`; coloured blocks are `Blocks.WOOL.pick(DyeColor.X)` (also `BED`, `CARPET`,
  `STAINED_GLASS_PANE`, `WALL_BANNER`, `WOOL_SLAB`; same on `Items`).
- `Entity.needsSync` is the old `hurtMarked`. A player's velocity as the client last sent it is
  `ServerPlayer.getKnownMovement()`; to move a player, send `ClientboundSetEntityMotionPacket`.
- `Block.bounceOn` is the old `updateEntityMovementAfterFallOn`. Sound sets are
  `BlockSoundSets.X` keys.
- `PlacementModifier` for offsets is `minecraft:offset`. Pack format 104.
- F3's "looking at" block is the client's own state, nothing from the server.

## Layout

- `worldgen/`: the shadow, the fill (`FillManager`), caverns, holes, structures, debug commands.
  See `worldgen/AGENTS.md`.
- `world/`: the reveal, saved state (`DeepWorldState`), the resource pack (`DeepPack`), spawning. `SlowStop` logs the server thread when stopping takes over 30 s; `ServerStopMixin` keeps a stop from hanging.
- `content/`: custom blocks and items through Polymer (the updraft set). See `content/AGENTS.md`.
- `audio/`: Luna's music and sound: `audio.toml`, its own resource pack, scenes that follow the player (design: `docs/audio-design.md`, how to use it: `docs/audio-setup.md`). `DeepAudio` is the way in, `Listener` decides what one player hears, `BiomeSounds` puts beds into the biomes and keeps the game's own music out of the way, `Sliders` serves the mixing page (off until asked for); folder reading and conversion run on a background thread, sound packets go out from another.
- `mixin/`: listed in `src/main/resources/deepworld.mixins.json`; `mixin/compat/` (other mods, optional) in `deepworld.compat.mixins.json`.
- `src/main/resources/deepworld_pack/`: resource pack files. Textures are generated by
  `tools/make_pack_textures.py` (no image libraries; edit the script, not the PNGs).
