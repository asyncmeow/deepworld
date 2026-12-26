# Making sound for Deep World

How to set up your own server, put your sounds in it and hear them in the game. The thinking behind it is in
[audio-design.md](audio-design.md).

**What works:** everything in here. Scenes, cues and beds play by themselves, you can try volumes while you listen, and there's
a page with sliders for it ([step 6](#6-mixing-while-you-listen)).

## 1. A server on your own computer

You need:

- **Java 25** or newer. `java -version` in a terminal says which you have.
- **A Fabric server for Minecraft 26.4**, from <https://fabricmc.net/use/server/>. Put it in a folder of its own.
- In that folder's `mods` folder: **Deep World's jar** (ask for the newest one) and **Fabric API** for 26.4.
- **ffmpeg**, which turns your WAVs into the Ogg Vorbis that Minecraft plays. On Windows `winget install ffmpeg`, on a Mac with
  Homebrew `brew install ffmpeg`, on Linux from your package manager. If `check` says "Unknown encoder 'libvorbis'", yours was built
  without Vorbis: install `vorbis-tools` instead (or as well), whose `oggenc` works too.

Start the server once. It stops and asks you to read Minecraft's EULA: agree in `eula.txt`, then start it again. In the server's
window, type `op <your name>`, so you can use commands.

Join it from ordinary Minecraft 26.4, no mods needed: Multiplayer, Direct Connection, `localhost`.

**If the server is on another computer** (a home server), put its address in `config/deepworld.properties` as
`resource_pack_host=192.168.x.x` and restart it. Your game downloads the sounds from there, on port 25567 unless the game's port was changed.

## 2. Your first sound

1. In the game: `/deepworld audio check`. The first time, this makes `config/deepworld/audio/` in the server's folder, with an example `audio.toml`.
2. Put a WAV in its `music` folder, say `music/test.wav`.
3. `/deepworld audio reload`
4. `/deepworld audio play music/test.wav`. Your game asks to load the server's resource pack: say yes. The sound plays once it has loaded.

From then on: change something, `reload`, listen. Changed volumes and fades apply at once, while the music goes on. New or changed sounds
show a loading screen for a moment, and the music starts again.

| Command | Does |
|---|---|
| `/deepworld audio check` | Lists every mistake, and changes nothing |
| `/deepworld audio reload` | Checks, then uses it. With a mistake in it, the last good version stays in use |
| `/deepworld audio play <name>` | Plays a scene, bed or file, for you only, instead of what would play here. Scenes loop until `play off`; layers that follow depth are at their loudest. A **cue** plays over what you're hearing, with its direction, pitch and ducking. A cue that belongs to an event plays a few blocks in front of you |
| `/deepworld audio play off` | Back to normal: the scene that fits where you are, with the volumes from the file |
| `/deepworld audio depth -300` | Scenes play as if you were at that depth, even on the surface. Go through a few depths to hear layers move. `depth off` ends it |
| `/deepworld audio now` | What you're hearing and why: the scenes that fit, each layer's volume, when the next pass starts |
| `/deepworld audio stop` | No scenes or cues for you, until `play off`. Beds go on: the game plays those itself, so turn the Ambient slider down |
| `/deepworld audio sliders` | A page with sliders ([step 6](#6-mixing-while-you-listen)) |

### Hearing scenes as players will

Scenes play below Y -64, once the deep world is open. `/deepworld reveal now` opens it without digging (**there's no way back to not knowing
what's down there**, so play the real thing first if you want the surprise). Then go down, for example with `/gamemode spectator`. The first
time, your game loads two packs in the dark: the mod's own, then the sounds.

**When to rejoin:** your game learns about biomes only when it joins. So leave and rejoin once after writing your first scene (or the game may
play its own music over it), and after changing which biome has which bed. `reload` tells you when. A bed's sound and volume don't need it.

A first visit cue plays once for each player, ever. `play` lets you hear it as often as you like.

## 3. Exporting from Live

- **WAV, AIFF or FLAC**, any sample rate or bit depth. Not MP3.
- **Mono** for anything that changes volume: layers that follow depth or fade. In the export window, turn on Convert to Mono.
- **Stereo** for beds, and for layers that stay at one volume. The game can't fade stereo.
- **As loud as it should ever be.** The game can turn a sound down, never up, so 0 dB in `audio.toml` is the file as it is.
  Several layers at once add up, so leave some room.
- **Mono comes out 6 dB quieter than stereo** at the same setting (measured with the player's sound in stereo). When you balance mono
  layers against a stereo one, trust what you hear in the game.
- Fades slower than 2 seconds are smooth in the game. Faster ones are heard as steps, so put those in the file.

## 4. Loops

The server starts the next pass at `loop_at`, while the rest of the file rings out over it. So everything after `loop_at` is heard
**together with the start of the file**, and the two have to fit:

- **Sounds that die away:** loop at the last bar line, and export the tail as well. Works if the start is quiet enough to leave room for it.
- **Steady sounds (pads, drones, noise):** crossfade. Let the start fade in over the same time as the end fades out, with an
  equal-power curve. With `loop_at = "2:00"` and a 4 second crossfade, the file is 2:04 long, fades in over its first 4 seconds and out over its last 4.

Without that, each seam has a bump in volume. `check` warns when it hears one (this needs ffmpeg).

The next pass can be some milliseconds off: 8 at worst when measured on one computer, more over the internet. Nobody hears that in a texture, but a beat
would stumble. Beds don't have this: the game loops them itself, exactly. So make a bed loop in the file, end to start, with no tail.

## 5. audio.toml

`#` starts a note. Text goes in quotes. Files are named from the audio folder: `"music/name.wav"`. Names
(`descent`, `drips`) are yours to choose, but each can be used only once.

```toml
[scene.descent]                              # plays while something is true
when     = { depth = [-64, -500] }           # any of: depth, biome, zone, place
fade_in  = 6                                 # seconds, 2 at least; without it, starts at full volume
fade_out = 10                                # without it, 4; 0 cuts the music off
loop_at  = "2:00"                            # or pause = [60, 180]: seconds of quiet between plays, picked at random
priority = 0                                 # higher wins; otherwise place beats biome beats depth, and a narrow depth range a wide one

  [[scene.descent.layer]]                    # up to 3 or so; they start together
  file   = "music/descent_low.wav"
  volume = "-3 dB"

  [[scene.descent.layer]]
  file   = "music/descent_high.wav"
  volume = { at_-150 = "silent", at_-450 = "-6 dB" }    # follows depth, smooth in between

[cue.drips]                                  # plays once
when  = { biome = ["deep_caves", "dripstone_caves"] }
every = [20, 90]                             # at random, this many seconds apart
files = ["cues/drip_1.wav", "cues/drip_2.wav"]          # one of them, at random
pitch = [0.9, 1.1]
from  = { distance = [6, 14] }               # blocks away, somewhere round the player

[cue.engine]
on    = "engine_fires"                       # or updraft_charge, big_heart
files = ["cues/engine_fires.wav"]
from  = "event"                              # heard from where it happens
range = 80                                   # how far away it can be heard, getting quieter all the way; without it, 64
volume = "-3 dB"
duck  = { scenes = "-12 dB", for = 8 }       # turns the scenes down for 8 seconds

[cue.village_found]
on    = "first_visit"                        # once for each player: the first time they're where when says
when  = { place = "last_village" }
files = ["cues/village_found.wav"]           # without from, it's heard all round, and can be stereo

[bed.lattice]                                # a loop that belongs to a biome
biome = "lattice"                            # or several: ["lattice", "mirror_caves"]
file  = "beds/lattice.wav"
volume = "-6 dB"

[bed.base]
biome = "others"                             # every deep biome no other bed names
file  = "beds/base.wav"
```

- **When a scene changes:** the next one has to fit for a second first, so passing a corner of another biome changes nothing. Then the old
  one fades out while the new one fades in. Go back during the fade, and it carries on where it was.
- **Between two depths** a layer's volume moves in even steps of dB, or in a straight line if one of them is `silent`. Falling fast, it takes
  2 seconds from silent to full.
- **Beds** crossfade in 2 seconds from biome to biome, and carry on without a break where the next biome has the same one. They start from the top
  when you come back. A new sound pack makes the game show its loading screen for a moment, to start the bed again.
- **Cues with a direction** (`from`) have to be mono. `every` starts counting when `when` begins to fit. While you've asked for something with
  `play`, only the cues you play are heard.
- **`duck`** turns mono layers down, for the players who hear the cue. Stereo layers and beds stay as they are.
- **Where no scene fits**, players hear the game's own music now and then, as without any scenes.
- **Biomes:** the list is under `goto biome` in [COMMANDS.md](../COMMANDS.md#going-places). `check` suggests the right name if you mistype one.
- **Zones:** `faint`, `strange`, `alien`. **Places:** `last_village`, `other_hole`. `/deepworld goto last_village` and `goto other_hole_a` take you there (a new
  world needs a few minutes to build them).
- **Depths** go from -64 at the top to -2032 at the floor.

## 6. Mixing while you listen

`/deepworld audio sliders` gives you a link. It opens a page with every scene, cue and bed, on the computer the server runs on. Click it in the
chat, and keep the page beside the game:

- **Drag a volume and you hear it**, you alone, in about a tenth of a second (stereo layers: from their next pass). Layers that follow depth have a slider for each depth.
- **Drag on the shaft** at the left to hear any depth, wherever you are. "My own depth" ends that.
- **Solo and Mute** for each layer, and a bar that shows how loud it is right now.
- **Save** writes your changes into `audio.toml`, for everyone, and uses them. Your notes and the rest of the file stay as they are. **Discard** forgets them.
- Fades, loops, pauses, cues and bed volumes are heard after saving. Files, places and biomes are changed in `audio.toml` itself.

The link is yours alone and works until the server stops, or until you ask for a new one. The page is off until someone asks for it.

**If the server is on another computer**, also put `audio_sliders_address=192.168.x.x` (that computer's address) in its `config/deepworld.properties` and
restart it. Do that only on a home network: the page isn't encrypted. It uses port 25568 unless the game's port was changed; `audio_sliders_port` picks another.

The same by command, for you alone until `play off`:

| Command | Does |
|---|---|
| `/deepworld audio solo descent_low` | Only this layer (several: solo each). The same again undoes it |
| `/deepworld audio mute descent_low` | Without this layer. The same again undoes it |
| `/deepworld audio volume -9 descent_low` | Tries a volume, and shows the line to write in `audio.toml` |

## If something's wrong

| What happens | Try |
|---|---|
| "Your game couldn't load the audio pack" | Your computer can't reach the address in the message: see `resource_pack_host` in step 1. Also check the firewall for that port |
| No question about a pack, and no sound | In the server list, Edit this server, Server Resource Packs: Enabled. Then rejoin |
| A scene doesn't start | `/deepworld audio now` says why |
| A bed doesn't start | Rejoin. `/deepworld audio now` says which bed the biome has |
| "Couldn't open the page" | Something else uses the port: set `audio_sliders_port` |
| It says it's playing, but it's silent | Check the Music slider (Ambient for cues and beds). In some biomes the game turns all music down and forgets to turn it up: press F3+T, then play it again |
| "neither ffmpeg nor oggenc" | Install ffmpeg and restart the server from a new terminal window |
