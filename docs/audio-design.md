# Audio for Deep World: design

**Status: draft, 25 Dec 2026. Nothing here is built or agreed.** Luna hasn't been asked yet, so the parts about
what she controls are a proposal to react to. [Questions for Luna](#questions-for-luna) come first; the answers may
change the rest.

What the game can and can't do was read from the 26.4 client's own code (and OpenAL Soft's, for stereo). None of it
has been heard in a running game yet. Build step 1 is that test.

## Questions for Luna

1. **What do you picture hearing?** One long descent that slowly changes, separate pieces for separate places, mostly
   silence with rare moments, or something else?
2. **Should the music react while it plays** (parts fading in and out as someone goes deeper), or is one piece ending
   and another starting enough? This matters most: reacting music has to be mono (see [Limits](#limits)).
3. **Does it have a beat?** Drones and textures hide loop seams and small timing errors. A steady pulse doesn't.
4. **Only music, or sound design too?** For example cave ambience, one-off sounds, sounds from a spot in the world.
5. **Which moments should have their own sound?** The list of what the mod can react to is under [Triggers](#triggers).
6. **What do you make music in**, and can you export separate stems from it? *(Owner, 25 Dec: Ableton, possibly Note
   Block Studio. Ableton exports WAV, so we need a converter to Ogg. Note Block Studio songs could be played note by note
   with vanilla sounds, which needs no pack.)*
7. **How would you like to try things out?** On your own test server, or on one the owner runs? Are you comfortable
   editing a text file, or would you rather have sliders?
8. **Are you playing in the event?** If so, which places should stay a surprise? This document names some.

For the owner: roughly how many players, and how much download is acceptable on top of today's pack? Can Luna have
file access to a test server?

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
for the work, and C can be added on top later, since a page would only edit B's settings. A's one real strength is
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
  someone passes a depth for the first time. Each one is a small hook in the mod, so the first list should be the ones
  Luna wants.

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
- **A `bed` belongs to the biome,** which clients only learn when they join. Changing one takes a restart.
- **Players keep control.** Music follows their Music slider, cues the Ambient or Blocks slider.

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

**Suggested:** decide by who's coming. If everyone will have the voice mod, stream and skip the fader. If only some
will, start with the resource pack and our own thread, and keep the output replaceable.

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
   started together, one loop seam, the stereo left/right idea, and the Music slider. Decides whether the fader is
   good enough. Ask the owner before launching the client.
2. **Folder, `check` and pack:** read `audio.toml`, report mistakes, build and send the audio pack, `play` and `stop`.
   Luna can hear her files in the game.
3. **Scenes:** depth and biome, fades, loops, pauses, `reload`, `now`, `depth`. No-pack fallback.
4. **Layers:** volume that follows depth, `solo`, `mute`, `volume`.
5. **Cues:** random and event cues, positions, ducking.
6. **Beds and places,** if Luna wants them.
7. **Event pass:** merge into the main pack, download size and time with several players, a recording, a page of
   instructions for Luna.
8. **Maybe later:** the web mixer.

## Still open

- Will every player at the event have Simple Voice Chat installed? This decides how the sound gets there.
- Everything under [Questions for Luna](#questions-for-luna).
- If the music doesn't need to react, steps 3 and 4 shrink a lot and everything can be stereo.
- Should everyone in the same place hear the same thing at the same time, or each their own?
- Should the reveal get a vanilla-sound score of its own?
