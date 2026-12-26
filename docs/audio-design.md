# Audio for Deep World: design

**Status: draft, 25 Dec 2026. Nothing here is built or agreed.** Luna has answered the questions, and the design below
follows her answers. The listening test has been run: see [Listening test results](#listening-test-results).

What the game can and can't do was read from the 26.4 client's own code (and OpenAL Soft's, for stereo). None of it
has been heard in a running game yet. Build step 1 is that test.

## Luna's answers

| Question | Answer (25 Dec) |
|---|---|
| What do you picture hearing? | A long descent that slowly changes, as well as separate pieces for separate places |
| Should it react while it plays? | Yes |
| A steady beat? | Most likely not |
| Music or sound design? | Both |
| Which moments? | The ones we listed cover it: the Last Village, the Other Hole, the lattice, the mirror caves, the shard fields, stopped time; an Engine firing, an updraft charge, a big heart beating |
| Made in? | Ableton Live Suite, with a Novation Launchkey 49. (The owner also mentioned Note Block Studio) |
| Trying things out? | Her own server, on her laptop or home server. A text file is fine; sliders preferred, not required |
| Playing in the event? | Yes. She named nothing to keep as a surprise |

**What that settles**

- **The resource pack, not voice chat.** Without a beat, loop and timing errors of tens of milliseconds should be hard
  to hear, and exact timing was the main reason to stream. The pack also works for players without mods and allows stereo.
- **A stereo base with mono layers on top.** See [The descent](#the-descent).
- **Cues and beds are both in,** not optional.
- **Sliders move up** from "maybe later" to a planned step. She runs her own server, so the page can listen on that
  machine only, which removes most of the access control work. It edits the same `audio.toml`.
- **She needs a setup she can run:** the mod jar, its dependencies and short instructions.

**Mono is fine** for the parts that fade (Luna, through the owner, 25 Dec). The base stays stereo, since it can.

### The descent

- **Base:** a stereo `bed`. The client keeps a loop playing when the next biome names the same sound, so one bed
  shared by all the ordinary deep biomes would run on without a break. It doesn't follow depth.
- **What changes:** mono layers over it, each with its own depth curve, spread over the whole way down. Only
  layers that can be heard should be playing, because of the 8-file limit.
- **Places that are biomes** (the lattice, mirror caves, shard fields, stopped time): their own bed, which crossfades
  with the descent's in 2 s, plus their own layers.
- **Places that are structures** (the Last Village, the Other Hole): no bed of their own. Mono layers can fade in
  there; a stereo piece can't, and would be cut off when someone leaves.
- **Coming back from a place:** the descent's bed starts again from the top. Its layers could stay running, silent,
  so they carry on where they were; that uses up some of the 8.

## What exists today

- The mod has no audio files of its own. It plays vanilla sounds at events (reveal, Engine, updraft charge, hearts).
- Deep biomes use vanilla music (scorched band, deep caves, rust caves, nether seep and others) or none
  (`"music_volume": 0.0` in `tools/deep_biomes.py`). A few use vanilla nether ambience.
- The resource pack is built at server start and pushed the first time a player goes below the band after the reveal.

## Three ways to do it

| | A. Plain Minecraft files | B. Audio folder + settings file | C. Mixer in a web page |
|---|---|---|---|
| Luna edits | `sounds.json` and biome JSON | audio files and one readable file | sliders in a browser |
| Music per biome | yes | yes | yes |
| Depth, places, events | no | yes | yes |
| Fades and layers | only a 2 s crossfade of biome loops | yes, chosen in the file | yes, heard while dragging |
| Try a changed setting | restart and rejoin | one command, at once | at once |
| Work to build | little | medium | B, plus a page and its access control |

**Recommended: B.** The server decides what each player hears and the settings file describes it. It covers the most
for the work, and C comes on top later (Luna would like sliders), since a page would only edit B's settings. A's one real strength is
gapless stereo loops, so B can use those too (`bed`, below).

## What Luna would work with

```
config/deepworld/audio/
  audio.toml            the settings
  music/
    descent_low.ogg
    descent_high.ogg
    lattice.ogg
  cues/
    drip_1.ogg
    drip_2.ogg
    engine_fires.ogg
```

There are three things to set up:

- **Scene:** what plays *while* something is true (a depth, a biome, a place). It has one or more **layers** that start
  together and can each follow depth.
- **Cue:** a one-off, *when* something happens, or at random times.
- **Bed:** a seamless stereo background loop for a biome.

### Worked example

```toml
# Two layers for the first stretch. The high one fades in on the way down.
[scene.descent]
when     = { depth = [-64, -500] }
fade_in  = 6            # seconds
fade_out = 10
loop_at  = "2:00"       # the next pass starts here; the rest of the file rings out over it

  [[scene.descent.layer]]
  file   = "music/descent_low.ogg"
  volume = "-3 dB"

  [[scene.descent.layer]]
  file   = "music/descent_high.ogg"
  volume = { at_-150 = "silent", at_-450 = "-6 dB" }   # smooth in between

# A biome beats a depth range, so this takes over inside the lattice.
[scene.lattice]
when  = { biome = "lattice" }
pause = [60, 180]       # seconds of quiet between plays, picked at random

  [[scene.lattice.layer]]
  file = "music/lattice.ogg"

# One of these drips every 20 to 90 seconds, somewhere near the player.
[cue.drips]
when   = { biome = ["deep_caves", "dripstone_caves"] }
every  = [20, 90]
files  = ["cues/drip_1.ogg", "cues/drip_2.ogg"]
pitch  = [0.9, 1.1]
from   = { distance = [6, 14] }

# Heard from the Engine itself, up to 80 blocks away. Turns the music down for a moment.
[cue.engine]
on    = "engine_fires"
files = ["cues/engine_fires.ogg"]
from  = "event"
range = 80
duck  = { scenes = "-12 dB", for = 8 }
```

If several scenes fit, the most specific wins: place, then biome, then depth. `priority = 10` overrides that.

### Triggers

- **While:** depth range, any deep biome, zone (`faint`, `strange`, `alien`), inside a place (the Last Village, the
  Other Hole and so on), or a mix of these.
- **When:** an Engine fires, an updraft charge goes off, a big heart beats, someone enters a place for the first time,
  someone passes a depth for the first time. Each one is a small hook in the mod. Luna's first list is the
  three events and six places under [Luna's answers](#lunas-answers).

### Commands

All under `/deepworld audio`, for operators.

| Command | Does |
|---|---|
| `check` | Reads the folder and lists every mistake, without changing what's playing |
| `reload` | Runs `check`, then applies it. Changed settings apply at once. Changed audio files send a new pack |
| `play <scene or cue>` | Plays it to you wherever you are. `play off` goes back to normal |
| `depth <y>` | Pretends you're at that depth, to hear layers move. `depth off` ends it |
| `solo <layer>`, `mute <layer>` | For you only, until `play off` |
| `volume <layer> <dB>` | Tries a volume for you only, and prints the line to paste into the file |
| `now` | What you're hearing, why that scene won, and each layer's volume |
| `stop` | Silence for you |

### Mistakes

A bad file never stops the server or the music: the last good settings stay in use. Messages give the place and the
fix, for example:

- `audio.toml line 14: no file "music/descent_hgih.ogg". Did you mean "music/descent_high.ogg"?`
- `music/lattice.ogg is stereo, but its layer changes volume, which only works in mono. Export it in mono or keep the volume fixed.`
- `music/lattice.wav: Minecraft only plays Ogg Vorbis (.ogg).`
- `descent: layers are 2:04 and 2:07 long. They'd drift apart if looped by length; set loop_at.`

## Limits

| Vanilla clients can't | Closest we can get |
|---|---|
| Change the volume of a playing sound on request | Tie the sound to an invisible entity high above the player and move it: farther is quieter. Mono only |
| Fade or place **stereo** files | They play at a fixed volume and can only be cut off. Bake fades into the file, or use a `bed`, which crossfades in 2 s |
| Pan mono music, or give layers width | Mono layers sit in the centre. Two mono sources, left and right, might work; the image would lag when turning |
| Loop a sound the server started | The server starts the next pass at `loop_at`. Expect errors of tens of milliseconds: fine for textures, audible on a beat |
| Start in the middle of a file, or rejoin at the same spot | Someone who joins or reloads starts from the top |
| Line layers up exactly | They're sent together, so they should start within milliseconds and then stay together. To be measured |
| Filters, reverb, tempo changes | Export a second version (muffled, say) and fade to it. Pitch can be set from 0.5 to 2, but it changes speed too |
| Play many long files at once | 8 streamed files at most, vanilla music included. Plan on 3 layers a scene, so two scenes can overlap |
| Play formats other than Ogg Vorbis, mono or stereo | Export as `.ogg` (Vorbis, not Opus) |

And from how this mod works:

- **Nothing custom before the reveal, or during it.** Players don't have the pack yet. The first moment for Luna's
  music is after the blackout, below the band. The reveal itself can only use vanilla sounds.
- **The pack is optional.** Players without it keep the vanilla music they'd hear today.
- **New audio files mean a pack reload:** a few seconds of loading screen, and every sound stops. Settings don't.
- **A `bed` belongs to the biome,** which clients only learn when they join. Changing which biome has which takes a rejoin.
- **Players keep control.** Layers follow their Music slider, beds the Ambient slider, cues the Ambient or Blocks
  slider. So someone who moves one of them changes the balance between base and layers.

## Better timing: own thread, or voice chat

Asked by the owner on 25 Dec. Read from the code of the client and of Simple Voice Chat 2.6.28, not tried.

**Sending sound packets from our own thread** (vanilla clients). Worth doing whichever way we go. The client handles
packets every frame, not every tick, so this removes the server's share of the error (up to 50 ms a tick, more when
the server lags). Still there: network jitter, the client's frame, and the time it takes to open a file. It helps loop
seams and Note Block Studio songs. It doesn't add seeking, stereo fades or filters, because the client still plays whole
files by itself. Fades still move in client ticks.

**Streaming through Simple Voice Chat.** Its server API takes raw audio from us 20 ms at a time, on its own thread, and the client
buffers it. We'd mix on the server, so layers and loops are exact to the sample, and live fades, starting mid-piece,
filters and reverb all become possible. No resource pack either, so it could play during the reveal.

- **Only players with the Simple Voice Chat mod hear it.** Vanilla clients get nothing, which breaks "clients are vanilla" unless there's a fallback.
- Mono only, 48 kHz, Opus. The encoder should be set to its audio mode, not the voice default.
- Lost packets are heard as short glitches. Bandwidth is constant for each player.
- One mix to encode for each player who hears something different. Server cost not measured.
- It follows voice chat's volume (we can register a "Deep World" slider), not Music. Turning voice chat off turns it off.

**If both:** one `audio.toml` and one conductor, with two outputs: voice chat for players who have it connected, the
resource pack for everyone else. That's more to build, and Luna would have to check both.

**Suggested, now that Luna has answered:** the resource pack and our own thread, with the output kept replaceable.
Streaming is the fallback if the fader fails the listening test, and only if every player will have the voice mod.

## How it would work inside

- **Fader:** `ClientboundSoundEntityPacket` ties a sound to an entity, and the client re-reads the entity's position
  every tick. A packet-only entity (Polymer virtual entity) is sent to that one player, and `attenuation_distance` is set very large
  (about 10000), so the player's own movement doesn't change the volume. At full volume it's still about 100 blocks up, which keeps
  the sound centred. The server moves it each tick during a fade.
- **Stereo:** OpenAL Soft skips distance and direction for anything that isn't mono, and Minecraft doesn't override it.
- **Music category:** when a biome's `music_volume` is 0, the client can leave the whole Music category turned down
  afterwards, our sounds included. So scored biomes get volume 1 and an explicitly empty `background_music`, instead of
  today's `music_volume: 0`. Vanilla music already playing is stopped by packet. Without the pack, the server plays
  the biome's old vanilla music by packet. Coming down from a pale garden (volume 0 in vanilla) needs a test.
- **Packs:** a separate audio pack while Luna is working, so a new export doesn't resend the visuals. It's pushed only
  once the visual pack has loaded: if two download together and one fails, the client discards both. For the event,
  the audio can go into the main pack, so players load once. The blackout gives up waiting after 30 s, so a large
  pack needs a longer limit or the audio sent afterwards. The client refuses packs over 250 MiB. Vorbis at 128 kbit/s
  is about 1 MB a minute.
- **Secrecy:** scene and file names go only into the pack. Beds are the exception, since biome data is sent at join:
  their ids must be neutral (`deepworld:bed_1`).
- **Restarting:** a pack reload, death or a dimension change ends the sounds, so the conductor starts the scene again.
- **Recordings:** ServerReplay should record these packets like any others for player recordings. Area recordings have
  no listener to follow, so they'd have no music unless we pick a spot. Unchecked.
- **Settings format:** TOML, because indentation can't break it and it allows comments. It needs a small library
  (night-config).
- **Shipping:** finished audio is copied into the repo and the mod jar as the default. The config folder overrides it.

## Build plan

Each step works on its own and can be shown to Luna.

1. **Listening test** (throwaway code, needs a real client): one mono file faded by a moving entity, two layers
   started together over a stereo bed shared by two biomes, one loop seam, the stereo left/right idea, and the Music
   slider. Decides whether the fader is good enough. Best with two
   clips of hers (a stereo base and one part to fade in). Ask the owner before launching the client.
2. **Folder, `check` and pack:** read `audio.toml`, report mistakes, build and send the audio pack, `play` and `stop`.
   Luna can hear her files in the game. Includes the WAV to Ogg converter and setup instructions for her own server. **Done 26 Dec**
   ([audio-setup.md](audio-setup.md)); `reload` came with it.
3. **Scenes:** depth and biome, fades, loops, pauses, `reload`, `now`, `depth`. No-pack fallback. **Done 26 Dec** ([how it came out](#scenes-as-built));
   volumes that follow depth came with it.
4. **Layers:** `solo`, `mute`, `volume`. **Done 26 Dec.**
5. **Cues:** random and event cues, positions, ducking. **Done 26 Dec** ([how they came out](#cues-beds-places-and-sliders-as-built)), with `first_visit`.
6. **Beds and places. Done 26 Dec.**
7. **Sliders:** a page served by her own test server, on that machine only unless told otherwise, that edits `audio.toml`. **Done 26 Dec.**
8. **Event pass:** merge into the main pack, download size and time with several players, a recording, a page of
   instructions for Luna.

An idea for later: the Launchkey's knobs could move the page's sliders, through the browser's MIDI support. Browsers
only allow that on a secure page or `localhost`, so on her laptop rather than the home server. Not looked into further.

## Scenes, as built

- **Choosing** (`SceneChooser`): looked at 4 times a second. A new scene has to fit for a second before it takes over. At most two play at once, one of them fading out.
- **The game's own music** (`BiomeSounds`): clients start it by themselves from the biome. While a scene is in use, the deep biomes are sent with a silent
  track instead (it takes one of the 8 streams) and music volume 1. Biomes are only sent when someone joins, so players who were there before are sent
  a stop for their biome's song once a second.
- **Where no scene fits, or without the pack:** the server plays the biome's own song, with the game's own delays. Biomes meant to be quiet start none, but a
  song that's already playing goes on into them. In the unchanged game it would fade.
- **The audio pack** goes to players who have the visual pack, once the deep world is open and there's a scene. On the first visit it follows the
  visual pack in the same blackout, which waits up to another 60 s for it. Someone whose game refuses it isn't asked again until it changes or they rejoin.
- **A stereo layer** is cut off when its scene ends, and is back from the next pass if the scene comes back.

## Cues, beds, places and sliders, as built

- **Mixing** (`Mix`): each player's own solos, mutes and tried volumes, only in memory. The audio thread reads them with every change of volume.
- **Cues** (`Listener.cue`): each file of a cue has its own sound event in the pack, with the cue's `range` as its distance. Up to 15 s they're
  kept in memory, so they don't take one of the 8 streams. They follow the Ambient slider. Ducking has the same 2 s limit from full to silent as everything else.
- **Events** come in through `DeepAudio.event`, called where the Engine fires, a charge goes off and a big overgrowth heart beats.
  First visits are remembered in the world's save.
- **Beds** (`BiomeSounds`) are the biome's own ambient loop, sent under a neutral name; the biome's other cave noises stay.
- **A bed that couldn't start stays broken in the client:** it's tried when the biome is entered, and if the pack isn't there yet, or a pack loads
  over it, the client counts it as playing for good. Only a new player object clears that. So after a pack has loaded, players who have been where there's
  a bed get a respawn packet for the place they're in (`BiomeSounds.restartBed`), which shows the loading screen for a moment.
  F3+T on the client breaks it in the same way, and the server can't see that: rejoining helps.
- **Places** (`Places`): the box of the Last Village's cave, and the Other Holes' own shapes.
- **The page** (`Sliders`, `sliders.html`): the JDK's own web server, started by the first `audio sliders`. The key in the link stands for the player, is sent as
  a header, and stops other web pages from using it. Saving changes single values in the text (`TomlEdit`), checks the result, and only then writes it.
  It can only change numbers and volumes, never file names or conditions.
- **Unused conversions** in `.cache/` are deleted after a successful `reload`.

## Still open

- Does the fader sound smooth with Luna's own clips? With placeholder sounds, the owner found slow fades fine.
- For the owner: roughly how many players, and how much download is acceptable on top of today's pack?
- Should everyone in the same place hear the same thing at the same time, or each their own?
- Should the reveal get a vanilla-sound score of its own?
- Only if the fader fails the test: will every player have Simple Voice Chat?

## Listening test results

**Run 26 Dec 2026, on the test branch `claude/tender-feynman-d9azzm` only** (`src/main/java/dev/deepworld/audiotest/`, `tools/audiotest/`: throwaway, not for `main`).

**Verdict: the fader is good enough to build on**, for fades of about 2 s or longer, if packets are sent from our own thread.
The numbers are measured from recordings. The owner has listened to three of them (26 Dec):

- **The descent piece** (a bed with two fading layers, placeholder pads): fine.
- **Short fades:** the 1 s fade wasn't smooth, so 2 s is the shortest a layer may fade. The 2 s fade itself hasn't been confirmed by ear.
- **Loop seams:** the volume jumped. That was the test sound, not the game: each pass started at full volume while the last one
  still rang out, 3 dB louder for about half a second. The game added nothing of its own. See the loop advice below.

**How:** an unmodified 26.4 client with no screen or sound card (Xvfb, software Vulkan, a steady 60 fps), recorded through
OpenAL Soft's wave writer, with placeholder sounds. Server and client on one machine, so no real network. The client's sound ticks
were on time (98% came 36 to 57 ms apart; 50 is perfect), so software rendering didn't spoil the timing.

| Question | Result |
|---|---|
| Fade smoothness | The level moves in 20 small steps a second, each softened by OpenAL Soft. A 6 s fade stays within 1% of a perfect straight one (0.3% on average), or 3% when even in dB. No clicks: noise above 1.5 kHz is 78 dB below the tone |
| Short fades | Steps of about 6% of full level for 1 s, 11% for 0.5 s, 21% for 0.25 s. The owner heard the 1 s fade as not smooth, so 2 s is the shortest; bake shorter fades into the file |
| Two layers started together | 48 starts: 32 exact to the sample, 16 off by one 10.67 ms mixing block, never more. The offset stays for the whole pass. Block size depends on the player's sound device |
| Loop seam, sent on the server tick | 18 seams: 23 ms off on average, 56 ms at worst |
| Loop seam, sent from our own thread | 18 seams: 4 ms off on average, 8 ms at worst. The same with a lagging server |
| Laggy server (one tick in 10 held up 150 ms) | A 6 s fade sent on the tick stalls for up to 180 ms, then jumps by up to 2 dB. From our own thread it's as smooth as without lag |
| Stereo bed over a biome border | Carries on with no gap or dip, walking from one biome into another with the same bed. Its own loop point has no measurable error (under 0.01 ms). To a different bed it crossfades in 2 s |
| Left/right mono pair | Works, with full width (about 50 dB between sides straight left and right, 23 dB at 45 degrees). When the player turned round, the sides were swapped until the entities followed. Can start 10.67 ms apart, like layers |
| Music slider | Layers follow it exactly and at once. At 0 a layer keeps running silently and is still there when the slider goes back up. The bed ignores it and follows Ambient in the same way |
| `music_volume` 0 | Confirmed: after vanilla music has faded out in such a biome (15 s), our Music sounds stay silent, new ones too, **even back in a biome with volume 1**. Leaving before the fade ends recovers. With no vanilla music playing, nothing happens |

**What this changes in the design**

- **Own sending thread: needed, not optional,** for fades as well as loops.
- **A cure for the `music_volume` trap:** give scored biomes a silent track as `background_music`, instead of an empty one. The
  client then turns the Music category back up by itself, in about 10 s. It uses one of the 8 streamed files. A resource pack
  load also resets it. This also covers someone arriving from a pale garden. Layers could use another category instead, but then they'd follow another slider.
- **The entity has to follow the player all the time,** not only during fades: with the entity left behind, being 80 blocks away sideways changed
  the level by about 1 dB, and would pull the sound to one side.
- **The client won't smooth fades for us:** it snaps any entity move of more than 64 blocks, and one tick of a 6 s fade is about 83.
- **Loops should overlap,** as planned with `loop_at`. An 8 ms error should be fine for textures, not for a beat.
- **Loop advice for Luna's instructions:** the start of a file and its ring-out (what comes after `loop_at`) play together, so they have to
  fit. Either the sound dies away into a soft start, or the file fades in over the same stretch as it fades out (an equal-power
  crossfade). `check` could warn when a loop would get louder at the seam.
- **`check` should refuse or warn about** `fade_in` and `fade_out` under 2 s on layers.

**Not checked**

- How it sounds with Luna's real clips; the other recordings by ear.
- A real network (jitter adds to seam errors and makes fade steps uneven), low frame rates, and real sound devices with bigger blocks.
- The client on Windows or macOS, headphones mode (Directional Audio), and other mods' sound changes.
- Real vanilla music and a real pale garden (a tone and a test biome stood in for them); more than two layers; the limit of 8 streams.
- Deep World itself around it: the test ran in an empty flat dimension.

**To repeat it,** on that branch: `tools/audiotest/run.sh main quiet laggy` on Linux (needs are listed in the script; its longer runs were
put together from the commands used here, and only `smoke` has been run in that form). For real clips, put WAVs in
`tools/audiotest/clips/` (names in `make_sounds.py`).
