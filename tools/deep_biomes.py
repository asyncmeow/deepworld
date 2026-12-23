"""Deep World's cave biomes below Y -64, used by generate_worldgen.py.

Each biome is built from a vanilla cave biome template plus:
- deep variants of vanilla cave features, with height ranges moved below -64 and counts
  scaled so the density per block matches vanilla (times an optional factor),
- an optional strata material rule (rock layers), applied in the shadow dimension,
- a depth-weight curve used by deepworld:deep_overworld to place it.

Zones from the handoff: Faint -64..-500, Strange -500..-1200, Alien -1200..-2032.
"""

import copy

DEEP_MIN_Y = -2032
DEEP_MAX_Y = -65
VANILLA_MIN_Y = -64
VANILLA_TOP_Y = 319

# Cave monsters, as in vanilla dripstone caves.
CAVE_MONSTERS = [
    {"type": "minecraft:spider", "count": 4, "weight": 100},
    {"type": "minecraft:zombie", "count": 4, "weight": 95},
    {"type": "minecraft:zombie_villager", "count": 1, "weight": 5},
    {"type": "minecraft:skeleton", "count": 4, "weight": 100},
    {"type": "minecraft:creeper", "count": 4, "weight": 100},
    {"type": "minecraft:enderman", "count": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 4}, "weight": 10},
    {"type": "minecraft:witch", "count": 1, "weight": 5},
]

SPAWN_CATEGORIES = [
    "ambient", "axolotls", "creature", "misc", "monster",
    "underground_water_creature", "water_ambient", "water_creature",
]

# Decoration steps, as indices into a biome's "features" list.
RAW_GENERATION = 0
LOCAL_MODIFICATIONS = 2
UNDERGROUND_STRUCTURES = 3
UNDERGROUND_ORES = 6
UNDERGROUND_DECORATION = 7
FLUID_SPRINGS = 8
VEGETAL_DECORATION = 9
STEP_COUNT = 11


def _anchor(anchor):
    if "absolute" in anchor:
        return anchor["absolute"]
    if "above_bottom" in anchor:
        return VANILLA_MIN_Y + anchor["above_bottom"]
    if "below_top" in anchor:
        return VANILLA_TOP_Y - anchor["below_top"]
    raise ValueError(anchor)


def _scale_frequency(modifier, factor):
    """Scales a count or rarity modifier by factor; returns the replacement modifier."""
    kind = modifier["type"]
    if kind == "minecraft:count":
        count = modifier["count"]
        if isinstance(count, dict) and count.get("type") == "minecraft:uniform":
            low = max(0, round(count["min_inclusive"] * factor))
            high = max(low, round(count["max_inclusive"] * factor))
            return {"type": "minecraft:count", "count": {"type": "minecraft:uniform", "min_inclusive": low, "max_inclusive": high}}
        if isinstance(count, int):
            return {"type": "minecraft:count", "count": max(1, round(count * factor))}
        raise ValueError(f"unsupported count provider {count}")
    if kind == "minecraft:rarity_filter":
        chance = modifier["chance"] / factor
        if chance <= 1:
            return {"type": "minecraft:count", "count": max(1, round(1 / chance))}
        return {"type": "minecraft:rarity_filter", "chance": max(1, round(chance))}
    raise ValueError(kind)


# Features that carve air or add fluid: kept away from cavern lakes so they can't hole them.
AWAY_FROM_LAKES = {"sulfur_pool", "amethyst_geode", "monster_room_deep", "spring_water", "spring_lava", "fossil_lower"}
# Placed lower than the spot tried, and wide: kept out of the special caverns, where they would hang in the air.
CLEAR_OF_CAVERNS = {"fossil_lower"}
# Tried very often: the biome is checked first, not last, so chunks with a corner of it don't look for caves all the way down.
BIOME_FIRST = {"sulfur_pool", "sulfur_spike", "sulfur_spike_cluster"}


def deep_placed_feature(vanilla_placed, min_y, max_y, scale=1.0, depth_weight=None, away_from_lakes=False, clear_of_caverns=False):
    """
    Copy of a vanilla placed feature placed in min_y..max_y, at the vanilla per-block density
    times scale. depth_weight adds a deepworld:depth_weight filter after the height.
    """
    placed = copy.deepcopy(vanilla_placed)
    placement = placed["placement"]
    height_index = next(i for i, m in enumerate(placement) if m["type"] == "minecraft:height_range")
    height = placement[height_index]["height"]
    vanilla_span = _anchor(height["max_inclusive"]) - _anchor(height["min_inclusive"]) + 1
    new_span = max_y - min_y + 1
    factor = new_span / max(1, vanilla_span) * scale
    if depth_weight is not None:
        # The filter drops placements; scale up so the deepest density matches the target.
        factor /= max(depth_weight.get("deep", 1.0), depth_weight.get("shallow", 0.0), 1e-6)

    placement[height_index] = {
        "type": "minecraft:height_range",
        "height": {
            "type": "minecraft:uniform",
            "min_inclusive": {"absolute": min_y},
            "max_inclusive": {"absolute": max_y},
        },
    }
    frequency_index = next(
        (i for i, m in enumerate(placement[:height_index]) if m["type"] in ("minecraft:count", "minecraft:rarity_filter")),
        None,
    )
    if frequency_index is None:
        placement.insert(0, _scale_frequency({"type": "minecraft:count", "count": 1}, factor))
        height_index += 1
    else:
        placement[frequency_index] = _scale_frequency(placement[frequency_index], factor)
    if depth_weight is not None:
        placement.insert(height_index + 1, {"type": "deepworld:depth_weight", **depth_weight})
    if away_from_lakes:
        placement.insert(height_index + 1, {"type": "deepworld:away_from_lakes"})
    if clear_of_caverns:
        placement.insert(height_index + 1, {"type": "deepworld:clear_of_caverns"})
    return placed


def _spawns(monster=None, ambient=None, extra=None):
    spawns = {category: [] for category in SPAWN_CATEGORIES}
    spawns["monster"] = monster or []
    spawns["ambient"] = ambient or []
    for category, entries in (extra or {}).items():
        spawns[category] = entries
    return {"argument": {"spawn_costs": {}, "spawns_by_category": spawns}, "modifier": "overlay"}


def _monsters(scale=1.0, add=None, remove=()):
    entries = []
    for entry in CAVE_MONSTERS:
        if entry["type"] in remove:
            continue
        entry = copy.deepcopy(entry)
        entry["weight"] = max(1, round(entry["weight"] * scale))
        entries.append(entry)
    return entries + (add or [])


BATS = [{"type": "minecraft:bat", "count": 8, "weight": 10}]


def _strata(name, layers, thickness, warp, top_fade=None):
    rule = {
        "type": "deepworld:strata",
        "layers": list(layers),
        "thickness": thickness,
        "warp_noise": "deepworld:strata_warp",
        "warp": warp,
        "random_name": f"deepworld:strata/{name}",
    }
    if top_fade:
        rule["top_fade"] = top_fade
    return rule


SCORCHED_BOTTOM = -130
SCORCHED_WARP = 10

# Scorched band features: (vanilla placed feature to copy the feature id from, count per chunk).
# About 7 ancient debris per chunk column (the Nether has about 1.5 in twice the height).
SCORCHED_FEATURES = {
    "ore_debris_small": ("minecraft:ore_ancient_debris_small", 8),
    "ore_ancient_debris_large": ("minecraft:ore_ancient_debris_large", 4),
    "ore_quartz": ("minecraft:ore_quartz", 4),
    "ore_nether_gold": ("minecraft:ore_nether_gold", 3),
    "ore_nether_coal": ("deepworld:ore_nether_coal", 9),
    "ore_soul_sand": ("minecraft:ore_soul_sand", 4),
    "ore_magma": ("minecraft:ore_magma", 2),
    "blackstone_blobs": ("minecraft:blackstone_blobs", 6),
    "glowstone": ("minecraft:glowstone_extra", 6),
}


def _scorched_placed():
    placed = {}
    for name, (feature, count) in SCORCHED_FEATURES.items():
        placement = [
            {"type": "minecraft:count", "count": count},
            {"type": "minecraft:in_square"},
            {"type": "minecraft:height_range", "height": {"type": "minecraft:uniform",
                "min_inclusive": {"absolute": SCORCHED_BOTTOM - SCORCHED_WARP}, "max_inclusive": {"absolute": DEEP_MAX_Y}}},
        ]
        if name == "glowstone":
            # Hanging from nether-rock ceilings, as in the Nether: from a random point in a cave,
            # search up for the ceiling and start just under it.
            placement.extend([
                {"type": "minecraft:environment_scan", "direction_of_search": "up", "max_steps": 16,
                 "target_condition": {"type": "minecraft:matching_blocks", "blocks": ["minecraft:netherrack", "minecraft:basalt", "minecraft:blackstone"]},
                 "allowed_search_condition": {"type": "minecraft:matching_block_tag", "tag": "minecraft:air"}},
                {"type": "minecraft:offset", "x": 0, "y": -1, "z": 0},
            ])
        placement.append({"type": "minecraft:biome"})
        placed[f"scorched_band/{name}"] = {"feature": feature, "placement": placement}
    return placed


# Biome definitions. "features" maps a decoration step to (vanilla placed feature, scale) pairs;
# every biome also gets the shared set (deep ores, geodes, deep monster rooms).
BIOMES = {
    # The first ~64 blocks under the band: always nether-like, a band rather than regions, with
    # far more ancient debris than the Nether, so players can go from diamond to netherite
    # on the way down. Its bottom is warped so it doesn't end in a flat plane.
    "scorched_band": {
        "min_y": SCORCHED_BOTTOM - SCORCHED_WARP,
        "max_y": DEEP_MAX_Y,
        "top_band": {"bottom": SCORCHED_BOTTOM, "warp": SCORCHED_WARP},
        "weights": [],
        "fog": "#330808",
        "water_fog": "#3a1a10",
        "water_color": "#7a4a3a",
        "music": "minecraft:music.nether.nether_wastes",
        "particles": [{"particle": {"type": "minecraft:white_ash"}, "probability": 0.02}],
        "ambient_sounds": "nether_wastes",
        "spawns": _spawns(_monsters(scale=0.5, remove=("minecraft:witch",), add=[
            {"type": "minecraft:zombified_piglin", "count": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 3}, "weight": 60},
        ])),
        # Mostly netherrack, so the nether ores (which only replace netherrack) have room.
        "strata": (["minecraft:netherrack", "minecraft:netherrack", "minecraft:netherrack", "minecraft:netherrack",
                    "minecraft:blackstone", "minecraft:basalt", "minecraft:netherrack", "minecraft:soul_soil",
                    "minecraft:netherrack", "minecraft:smooth_basalt"], 3, 12.0),
        # Plain deepslate under the band for 2-12 blocks, with a ragged edge, so the nether
        # rock doesn't start in a flat line right under the (revealed) bedrock band.
        "strata_top_fade": {"y": -65, "depth": 16},
        "custom_features": {
            UNDERGROUND_ORES: [f"deepworld:scorched_band/{name}" for name in SCORCHED_FEATURES if name != "glowstone"],
            UNDERGROUND_DECORATION: ["deepworld:scorched_band/glowstone"],
        },
        "features": {
            FLUID_SPRINGS: [("spring_lava", 0.2)],
        },
    },
    # The ordinary deep cave: common in the Faint zone and never quite gone.
    "deep_caves": {
        "min_y": DEEP_MIN_Y,
        "max_y": DEEP_MAX_Y,
        "weights": [(-64, 10.0), (-500, 6.0), (-1200, 3.0), (-2032, 2.0)],
        "fog": None,
        "water_fog": None,
        "music": "minecraft:music.overworld.dripstone_caves",
        "spawns": _spawns(_monsters(), BATS),
        "features": {
            UNDERGROUND_DECORATION: [("dripstone_cluster", 0.25), ("pointed_dripstone", 0.25)],
            FLUID_SPRINGS: [("spring_water", 0.5), ("spring_lava", 0.15)],
            VEGETAL_DECORATION: [("glow_lichen", 2.0)],
        },
    },
    # Vanilla's cave biomes, carried on down: same music, mobs and look, with their features at
    # vanilla density per block. Lush and dripstone caves fade out through the Strange zone;
    # the deep dark is most common in the middle depths.
    "lush_caves": {
        "min_y": -900,
        "max_y": DEEP_MAX_Y,
        "weights": [(-64, 2.5), (-500, 1.5), (-900, 0.0)],
        "vanilla_attributes": "lush_caves",
        "features": {
            FLUID_SPRINGS: [("spring_water", 1.0)],
            VEGETAL_DECORATION: [("glow_lichen", 1.0), ("lush_caves_ceiling_vegetation", 1.0), ("cave_vines", 1.0),
                                 ("lush_caves_clay", 1.0), ("lush_caves_vegetation", 1.0), ("rooted_azalea_tree", 1.0),
                                 ("spore_blossom", 1.0), ("classic_vines_cave_feature", 1.0)],
        },
    },
    "dripstone_caves": {
        "min_y": -1300,
        "max_y": DEEP_MAX_Y,
        "weights": [(-64, 2.5), (-700, 2.0), (-1300, 0.0)],
        "vanilla_attributes": "dripstone_caves",
        "features": {
            LOCAL_MODIFICATIONS: [("large_dripstone", 1.0)],
            UNDERGROUND_DECORATION: [("dripstone_cluster", 1.0), ("pointed_dripstone", 1.0)],
            FLUID_SPRINGS: [("spring_water", 1.0), ("spring_lava", 0.3)],
            VEGETAL_DECORATION: [("glow_lichen", 1.0)],
        },
    },
    # Vanilla's sulfur caves: rare out in the deep, but every hole goes through one, and about half of them through a second
    # (SulfurCave, at the pockets' centres; DeepBiomeSource keeps any others away from holes). Without vanilla's rooted
    # springs, whose shafts reach up to 184 blocks above.
    "sulfur_caves": {
        "min_y": -1800,
        "max_y": DEEP_MAX_Y,
        "weights": [(-64, 0.4), (-1500, 0.4), (-1800, 0.0)],
        "vanilla_attributes": "sulfur_caves",
        "vanilla_effects": True,
        "rule": "minecraft:overworld/sulfur_cave_bands",
        "hole_pocket": {"min_y": -736, "max_y": -720, "radius": 110, "height": 26},
        "second_pocket": {"min_y": -1887, "max_y": -1153, "radius": 110, "height": 26, "layout": "sulfur_caves_two"},
        "features": {
            RAW_GENERATION + 1: [("sulfur_pool", 1.0)],
            UNDERGROUND_DECORATION: [("sulfur_spike_cluster", 1.0), ("sulfur_spike", 1.0)],
            FLUID_SPRINGS: [("spring_water", 1.0), ("spring_lava", 0.3)],
            VEGETAL_DECORATION: [("glow_lichen", 1.0)],
        },
    },
    "deep_dark": {
        "min_y": -1800,
        "max_y": -200,
        "weights": [(-200, 0.0), (-600, 1.5), (-1400, 1.5), (-1800, 0.0)],
        "vanilla_attributes": "deep_dark",
        "features": {
            UNDERGROUND_DECORATION: [("sculk_vein", 1.0), ("sculk_patch_deep_dark", 1.0)],
            VEGETAL_DECORATION: [("glow_lichen", 1.0)],
        },
    },
    # Faint: thin, tidy layers of pale rock, no mobs and no music.
    "quiet_strata": {
        "min_y": -1000,
        "max_y": DEEP_MAX_Y,
        "weights": [(-64, 1.5), (-500, 2.0), (-900, 0.5), (-1000, 0.0)],
        "fog": "#3a3a40",
        "water_fog": "#2c3440",
        "music_volume": 0.0,
        "spawns": _spawns(),
        "strata": (["minecraft:tuff", "minecraft:tuff", "minecraft:deepslate", "minecraft:deepslate",
                    "minecraft:calcite", "minecraft:smooth_basalt", "minecraft:dripstone_block"], 3, 10.0),
        "features": {
            VEGETAL_DECORATION: [("glow_lichen", 0.3)],
        },
    },
    # Faint: tree roots far deeper than any tree could reach. Rooted dirt and mud in the rock,
    # hanging roots and tangles of mangrove roots from cave ceilings. Guaranteed at every hole.
    "root_seam": {
        "min_y": -800,
        "max_y": DEEP_MAX_Y,
        "weights": [(-64, 0.0), (-150, 1.0), (-450, 1.5), (-800, 0.0)],
        "fog": "#4a3d2e",
        "water_fog": "#3a3a2a",
        "water_color": "#5b6b4a",
        "spawns": _spawns(_monsters(), BATS),
        "strata": (["minecraft:deepslate", "minecraft:deepslate", "minecraft:tuff", "minecraft:rooted_dirt",
                    "minecraft:deepslate", "minecraft:deepslate", "minecraft:packed_mud", "minecraft:rooted_dirt",
                    "minecraft:deepslate", "minecraft:mud"], 3, 14.0),
        # The root cave (RootCave) sits at the pocket centre, so keep its range there in step.
        "hole_pocket": {"min_y": -445, "max_y": -220, "radius": 48, "height": 22},
        "custom_features": {
            UNDERGROUND_ORES: ["deepworld:root_seam/rooted_dirt", "deepworld:root_seam/muddy_roots"],
            VEGETAL_DECORATION: ["deepworld:root_seam/hanging_roots", "deepworld:root_seam/mangrove_roots"],
        },
        "features": {
            FLUID_SPRINGS: [("spring_water", 0.6)],
            VEGETAL_DECORATION: [("glow_lichen", 0.4)],
        },
    },
    # Faint into Strange: bone everywhere, and the skeletons that go with it.
    "fossil_beds": {
        "min_y": -1100,
        "max_y": -100,
        "weights": [(-100, 0.0), (-300, 1.5), (-800, 1.5), (-1100, 0.0)],
        "fog": "#6e624c",
        "water_fog": "#4c4a3a",
        "music": "minecraft:music.overworld.deep_dark",
        "spawns": _spawns(_monsters(add=[{"type": "minecraft:skeleton", "count": 4, "weight": 200}]), BATS),
        "strata": (["minecraft:deepslate", "minecraft:deepslate", "minecraft:tuff", "minecraft:packed_mud",
                    "minecraft:dripstone_block", "minecraft:calcite"], 5, 14.0),
        # The signature: giant skeletons lying out in the open on cave floors.
        "custom_features": {UNDERGROUND_STRUCTURES: ["deepworld:fossil_beds/giant_skeleton"]},
        "features": {
            UNDERGROUND_STRUCTURES: [("fossil_lower", 12.0)],
            UNDERGROUND_DECORATION: [("pointed_dripstone", 0.3)],
            VEGETAL_DECORATION: [("glow_lichen", 0.6)],
        },
    },
    # Strange: copper-stained rock, patina and orange clay, damp.
    "rust_caves": {
        "min_y": -1600,
        "max_y": -400,
        "weights": [(-400, 0.0), (-700, 2.5), (-1300, 2.5), (-1600, 0.0)],
        "fog": "#5a3b2a",
        "water_fog": "#3f5a48",
        "water_color": "#6b8f6f",
        "music": "minecraft:music.overworld.dripstone_caves",
        "spawns": _spawns(_monsters(add=[{"type": "minecraft:spider", "count": 4, "weight": 100}]), BATS),
        "strata": (["minecraft:deepslate", "minecraft:deepslate", "minecraft:deepslate", "minecraft:tuff",
                    "minecraft:orange_terracotta", "minecraft:brown_terracotta", "minecraft:granite",
                    "minecraft:oxidized_copper", "minecraft:raw_copper_block"], 4, 18.0),
        "features": {
            UNDERGROUND_ORES: [("ore_copper_large", 3.0)],
            UNDERGROUND_DECORATION: [("dripstone_cluster", 1.0), ("pointed_dripstone", 1.0)],
            FLUID_SPRINGS: [("spring_water", 2.0)],
            VEGETAL_DECORATION: [("glow_lichen", 0.5)],
        },
        "custom_features": {UNDERGROUND_ORES: ["deepworld:rust_caves/iron"]},
    },
    # Strange into Alien: the Nether leaking in. Blackstone, basalt, magma, ash in the air.
    "nether_seep": {
        "min_y": DEEP_MIN_Y,
        "max_y": -700,
        "weights": [(-700, 0.0), (-1200, 2.0), (-2032, 3.0)],
        "fog": "#3a0d08",
        "water_fog": "#3a1a10",
        "water_color": "#7a4a3a",
        "music": "minecraft:music.nether.basalt_deltas",
        "particles": [{"particle": {"type": "minecraft:white_ash"}, "probability": 0.06}],
        "ambient_sounds": "basalt_deltas",
        "spawns": _spawns(_monsters(scale=0.4, remove=("minecraft:witch",), add=[
            {"type": "minecraft:zombified_piglin", "count": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 3}, "weight": 30},
        ])),
        "strata": (["minecraft:blackstone", "minecraft:blackstone", "minecraft:basalt", "minecraft:deepslate",
                    "minecraft:netherrack", "minecraft:smooth_basalt", "minecraft:magma_block"], 6, 24.0),
        "features": {
            # More than elsewhere, but lava springs open into any hole dug past them.
            FLUID_SPRINGS: [("spring_lava", 0.6)],
        },
        "custom_features": {UNDERGROUND_ORES: ["deepworld:nether_seep/coal"]},
    },
    # Strange: waxed copper burrows lit by hundreds of candles; who lights them? One beside every hole,
    # just above its cave village (CandleWarren, at the pocket centre: keep the range in step).
    "candle_warrens": {
        "min_y": -1300,
        "max_y": -400,
        "weights": [(-400, 0.0), (-550, 1.2), (-1000, 1.2), (-1300, 0.0)],
        "fog": "#6e4a2a",
        "water_fog": "#4a3a2a",
        "water_color": "#8a6a3a",
        "music_volume": 0.0,
        "particles": [{"particle": {"type": "minecraft:small_flame"}, "probability": 0.0008}],
        "spawns": _spawns(_monsters(), BATS),
        "strata": (["minecraft:deepslate", "minecraft:deepslate", "minecraft:waxed_copper_block", "minecraft:deepslate",
                    "minecraft:waxed_exposed_copper", "minecraft:tuff", "minecraft:deepslate", "minecraft:waxed_weathered_copper",
                    "minecraft:deepslate", "minecraft:waxed_cut_copper"], 2, 10.0),
        "hole_pocket": {"min_y": -445, "max_y": -220, "radius": 110, "height": 20},
        "custom_features": {
            UNDERGROUND_ORES: ["deepworld:candle_warrens/copper"],
            VEGETAL_DECORATION: ["deepworld:candle_warrens/candles", "deepworld:candle_warrens/lanterns"],
        },
        "features": {},
    },
    # Strange: snow and ice where no weather ever reached, white ash drifting down like snowfall.
    # One beside every hole (SnowCave, at the pocket centre: keep the range in step).
    "snowfall_caves": {
        "min_y": -1300,
        "max_y": -300,
        "weights": [(-300, 0.0), (-500, 1.2), (-1000, 1.2), (-1300, 0.0)],
        "fog": "#dfe7ee",
        "water_fog": "#a8c4d8",
        "water_color": "#cfe3f0",
        "music_volume": 0.0,
        "particles": [{"particle": {"type": "minecraft:white_ash"}, "probability": 0.06},
                      {"particle": {"type": "minecraft:snowflake"}, "probability": 0.004}],
        "spawns": _spawns(_monsters(add=[{"type": "minecraft:stray", "count": 4, "weight": 100}], remove=("minecraft:skeleton",)), BATS),
        # No plain ice in the rock: it melts beside any light and floods what's below.
        "strata": (["minecraft:deepslate", "minecraft:snow_block", "minecraft:packed_ice", "minecraft:deepslate",
                    "minecraft:calcite", "minecraft:snow_block", "minecraft:deepslate", "minecraft:blue_ice"], 2, 12.0),
        "hole_pocket": {"min_y": -445, "max_y": -220, "radius": 110, "height": 26},
        "custom_features": {
            UNDERGROUND_ORES: ["deepworld:snowfall_caves/packed_ice"],
            VEGETAL_DECORATION: ["deepworld:snowfall_caves/icicles", "deepworld:snowfall_caves/powder_snow", "deepworld:snowfall_caves/snow"],
        },
        "features": {},
    },
    # Alien: glassy, crystalline layers you can partly see through. Silent.
    # Strange: terrain exactly mirrored across a vertical plane (deepworld:mirror, MirrorZones places them,
    # one beside every hole). Plain level strata (no warp) and no scattered features, so nothing visible
    # breaks the symmetry. Ores come from deepworld:mirror_ores (mirrored too) instead of the usual deep ores.
    "mirror_caves": {
        "mirror": True,
        "min_y": -1700,
        "max_y": -300,
        "weights": [],
        "fog": "#c8d4dc",
        "water_fog": "#9fb2bf",
        "water_color": "#c4d6e0",
        "music_volume": 0.0,
        "spawns": _spawns(_monsters(), BATS),
        "strata": (["minecraft:deepslate", "minecraft:deepslate", "minecraft:calcite", "minecraft:deepslate",
                    "minecraft:smooth_basalt", "minecraft:deepslate", "minecraft:tuff", "minecraft:calcite"], 2, 0.0),
        "features": {},
        "custom_features": {UNDERGROUND_ORES: ["deepworld:mirror_ores"]},
    },
    # Alien: huge hollow caverns with pieces of surface biomes stuck in them (ShardZones; one beside every
    # hole). The deepworld:shard_field feature hollows them and builds the shards; each kind of shard has its
    # own biome (SHARD_KINDS below), so its own fog. Placed by ShardZones, not by weight.
    "shard_fields": {
        "shard_field": True,
        "min_y": -1950,
        "max_y": -1200,
        "weights": [],
        "fog": "#241f33",
        "water_fog": "#1c1830",
        "music_volume": 0.0,
        "particles": [{"particle": {"type": "minecraft:end_rod"}, "probability": 0.0015}],
        "spawns": _spawns(_monsters(scale=0.5), BATS),
        "custom_features": {RAW_GENERATION: ["deepworld:shard_field"]},
        "features": {},
    },
    # Alien: an enormous dark void crossed by a sparse 3D grid of blackstone beams with glow lichen; the bottom
    # is a deep pool. Placed by LatticeZones (one beside every hole too); the deepworld:lattice feature hollows it
    # and lays the beams.
    "lattice": {
        "lattice": True,
        "min_y": -1950,
        "max_y": -1200,
        "weights": [],
        "fog": "#07080d",
        "water_fog": "#04050a",
        "water_color": "#141a2e",
        "music_volume": 0.0,
        "particles": [{"particle": {"type": "minecraft:ash"}, "probability": 0.004}],
        "spawns": _spawns(_monsters(scale=0.3), BATS),
        "custom_features": {RAW_GENERATION: ["deepworld:lattice"]},
        "features": {},
    },
    # Huge caverns where players fall slowly (CavernZones.LOW_GRAVITY, LowGravity), full of floating islands;
    # the deepworld:low_gravity feature hollows them and builds the islands. Placed by shape, one by every hole too.
    "low_gravity_caverns": {
        "cavern": "low_gravity",
        "min_y": -1400,
        "max_y": -750,
        "weights": [],
        "fog": "#4a4363",
        "music_volume": 0.0,
        "particles": [{"particle": {"type": "minecraft:spore_blossom_air"}, "probability": 0.004}],
        "spawns": _spawns(_monsters(scale=0.5), BATS),
        "custom_features": {RAW_GENERATION: ["deepworld:low_gravity"]},
        "features": {},
    },
    # A cavern frozen mid-moment (CavernZones.STOPPED_TIME): glass waterfalls, sand hanging mid-fall, mobs stopped
    # mid-action (deepworld:stopped_time). Silent and still: no music, no particles, nothing spawns.
    "stopped_time": {
        "cavern": "stopped_time",
        "min_y": -1950,
        "max_y": -1250,
        "weights": [],
        "fog": "#b9a47a",
        "music_volume": 0.0,
        "spawns": _spawns(),
        "custom_features": {RAW_GENERATION: ["deepworld:stopped_time"]},
        "features": {},
    },
    # Alien: the nether's crimson and the deep dark's sculk grown over each other: nylium floors with roots and fungi,
    # weeping vines and shroomlights, crimson stems hanging like roots, sculk patches whose catalysts breathe
    # (world/Overgrowth: veins creep out and draw back). One beside every hole (OvergrowthCave, at the pocket centre).
    "overgrowth": {
        # About -850 (owner's call), and never beside the deep dark (DeepBiomeSource re-picks an overgrowth cell
        # with a deep dark neighbour), so the two aren't mistaken for each other.
        "min_y": -1060,
        "max_y": -680,
        "weights": [(-680, 0.0), (-790, 1.6), (-920, 1.6), (-1060, 0.0)],
        "fog": "#4a1616",
        "water_fog": "#3a1010",
        "water_color": "#6a2020",
        "music_volume": 0.0,
        "particles": [{"particle": {"type": "minecraft:crimson_spore"}, "probability": 0.02}],
        "ambient_sounds": "crimson_forest",
        "spawns": _spawns(_monsters(scale=0.6), BATS),
        "strata": (["minecraft:nether_wart_block", "minecraft:deepslate", "minecraft:crimson_hyphae", "minecraft:netherrack",
                    "minecraft:nether_wart_block", "minecraft:crimson_hyphae", "minecraft:deepslate", "minecraft:netherrack"], 2, 14.0),
        "hole_pocket": {"min_y": -840, "max_y": -800, "radius": 110, "height": 26},
        "custom_features": {
            # The nylium first, so the sculk round the hearts (underground decoration) spreads over it, not under it.
            # Sculk only round the catalysts (the hearts, which breathe): crimson is what the biome is made of.
            LOCAL_MODIFICATIONS: ["deepworld:overgrowth/nylium"],
            UNDERGROUND_DECORATION: ["deepworld:overgrowth/hearts"],
            VEGETAL_DECORATION: ["deepworld:overgrowth/plants", "deepworld:overgrowth/vines",
                                 "deepworld:overgrowth/stems", "deepworld:overgrowth/shroomlights"],
        },
        "features": {},
    },
    # Alien: a meadow cavern where everything inside shrinks the further in it goes (CavernZones.SCALE_FIELDS,
    # world/ScaleField): grass becomes a forest, and rock mounds in the middle hide rooms only the smallest fit into.
    # deepworld:scale_fields hollows it, lays the meadow and builds the mounds. Placed by shape, one by every hole too.
    "scale_fields": {
        "cavern": "scale_fields",
        "min_y": -1700,
        "max_y": -1000,
        "weights": [],
        "fog": "#5f6e43",
        "water_fog": "#3e4a2c",
        "music_volume": 0.0,
        "particles": [{"particle": {"type": "minecraft:spore_blossom_air"}, "probability": 0.002}],
        "spawns": _spawns(_monsters(scale=0.4), BATS),
        "custom_features": {RAW_GENERATION: ["deepworld:scale_fields"]},
        "features": {},
    },
    # The open cavern of fossils beside each scale field (CavernZones.SKELETONS). deepworld:skeleton_cavern hollows it, lays
    # the floor and builds the skeletons.
    "skeleton_cavern": {
        "cavern": "skeleton_cavern",
        "min_y": -1700,
        "max_y": -1000,
        "weights": [],
        "fog": "#6e624c",
        "water_fog": "#4c4a3a",
        "music": "minecraft:music.overworld.deep_dark",
        "spawns": _spawns(_monsters(scale=0.4, add=[{"type": "minecraft:skeleton", "count": 4, "weight": 100}]), BATS),
        "custom_features": {RAW_GENERATION: ["deepworld:skeleton_cavern"]},
        "features": {},
    },
    "glass_strata": {
        "min_y": DEEP_MIN_Y,
        "max_y": -1100,
        "weights": [(-1100, 0.0), (-1500, 3.0), (-2032, 4.0)],
        "fog": "#cfc6f2",
        "water_fog": "#8f86c2",
        "water_color": "#b9b0e8",
        "music_volume": 0.0,
        "particles": [{"particle": {"type": "minecraft:end_rod"}, "probability": 0.002}],
        "spawns": _spawns([
            {"type": "minecraft:enderman", "count": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 2}, "weight": 40},
        ]),
        # Light-giving layers (glowstone, sea lanterns) mixed in, so cave walls glow in bands.
        "strata": (["minecraft:calcite", "minecraft:calcite", "minecraft:smooth_quartz", "minecraft:amethyst_block",
                    "minecraft:tinted_glass", "minecraft:glass", "minecraft:deepslate", "minecraft:glowstone",
                    "minecraft:sea_lantern"], 2, 30.0),
        "features": {
            LOCAL_MODIFICATIONS: [("amethyst_geode", 4.0)],
        },
    },
}

# Features every deep biome gets (on top of the deep ores).
SHARED_FEATURES = {
    LOCAL_MODIFICATIONS: [("amethyst_geode", 2.0)],
    UNDERGROUND_STRUCTURES: [("monster_room_deep", 1.0)],
}

# Features that get more common with depth: density is scale x shallow at -64, rising to
# scale x deep at the floor (deepworld:depth_weight).
DEPTH_WEIGHTED = {
    "amethyst_geode": {"shallow": 0.5, "deep": 1.0},
    "monster_room_deep": {"shallow": 0.4, "deep": 1.0},
}

def _range(min_y, max_y):
    return {"type": "minecraft:height_range", "height": {"type": "minecraft:uniform",
        "min_inclusive": {"absolute": min_y}, "max_inclusive": {"absolute": max_y}}}


def _on_ceiling(count, min_y, max_y):
    """Placement on cave ceilings: scan up through air to a block with a sturdy underside, then one below it."""
    return [
        {"type": "minecraft:count", "count": count},
        {"type": "minecraft:in_square"},
        _range(min_y, max_y),
        {"type": "minecraft:environment_scan", "direction_of_search": "up", "max_steps": 12,
         "allowed_search_condition": {"type": "minecraft:matching_block_tag", "tag": "minecraft:air"},
         "target_condition": {"type": "minecraft:has_sturdy_face", "direction": "down"}},
        {"type": "minecraft:offset", "x": 0, "y": -1, "z": 0},
        {"type": "minecraft:biome"},
    ]


def _on_floor(count, min_y, max_y):
    """Placement on cave floors: scan down through air to a block with a sturdy top, then one above it."""
    return [
        {"type": "minecraft:count", "count": count},
        {"type": "minecraft:in_square"},
        _range(min_y, max_y),
        {"type": "minecraft:environment_scan", "direction_of_search": "down", "max_steps": 12,
         "allowed_search_condition": {"type": "minecraft:matching_block_tag", "tag": "minecraft:air"},
         "target_condition": {"type": "minecraft:has_sturdy_face", "direction": "up"}},
        {"type": "minecraft:offset", "x": 0, "y": 1, "z": 0},
        {"type": "minecraft:biome"},
    ]


def _scatter(state, chance, where, biome, min_y, max_y):
    """deepworld:surface_scatter, once per chunk: every floor or ceiling of the biome, a share of them."""
    return {"feature": {"type": "deepworld:surface_scatter", "to_place": state, "chance": chance, "where": where,
                        "biome": f"deepworld:{biome}", "min_y": min_y, "max_y": max_y}, "placement": []}


CANDLE_COLOURS = [("candle", 6), ("white_candle", 4), ("yellow_candle", 3), ("orange_candle", 3), ("brown_candle", 1), ("red_candle", 1)]


def _candles():
    """Lit candles, 1-4 to a block, warm colours."""
    return {"type": "minecraft:weighted", "entries": [
        {"data": {"id": f"minecraft:{name}", "properties": {"candles": str(n), "lit": "true", "waterlogged": "false"}}, "weight": weight}
        for name, weight in CANDLE_COLOURS for n in range(1, 5)]}


def _in_rock(count, min_y, max_y):
    return [{"type": "minecraft:count", "count": count}, {"type": "minecraft:in_square"}, _range(min_y, max_y), {"type": "minecraft:biome"}]


def _ore(state, size):
    return {"type": "minecraft:ore", "size": size, "discard_chance_on_air_exposure": 0.0,
            "targets": [{"state": state, "target": {"predicate_type": "minecraft:tag_match", "tag": "minecraft:base_stone_overworld"}}]}


# Placed features for Deep World's own features (inline), keyed by placed feature id.
CUSTOM_PLACED = {
    # Once per chunk, at its corner.
    "mirror_ores": {"feature": "deepworld:mirror_ores", "placement": []},
    "root_seam/hanging_roots": {
        "feature": {"type": "minecraft:simple_block", "to_place": {"id": "minecraft:hanging_roots"}},
        "placement": _on_ceiling(600, -800, -65),
    },
    "root_seam/mangrove_roots": {
        "feature": {"type": "minecraft:block_column", "direction": "down", "prioritize_tip": False,
                    "allowed_placement": {"type": "minecraft:matching_block_tag", "tag": "minecraft:air"},
                    "layers": [{"height": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 5},
                                "provider": {"id": "minecraft:mangrove_roots"}}]},
        "placement": _on_ceiling(150, -800, -65),
    },
    "root_seam/rooted_dirt": {"feature": _ore("minecraft:rooted_dirt", 28), "placement": _in_rock(12, -800, -65)},
    "root_seam/muddy_roots": {"feature": _ore("minecraft:muddy_mangrove_roots", 18), "placement": _in_rock(8, -800, -65)},
    # Hundreds of lit candles on every floor, the warrens' signature.
    "candle_warrens/candles": _scatter(_candles(), 0.3, "floor", "candle_warrens", -1300, -400),
    "candle_warrens/lanterns": _scatter({"id": "minecraft:waxed_copper_lantern", "properties": {"hanging": "true", "waterlogged": "false"}},
                                        0.006, "ceiling", "candle_warrens", -1300, -400),
    # The only coal there: vanilla's ore replaces stone and deepslate, not nether rock.
    "nether_seep/coal": {"feature": "deepworld:ore_nether_coal", "placement": _in_rock(110, -2032, -700)},
    "rust_caves/iron": {"feature": "minecraft:ore_iron", "placement": _in_rock(60, -1600, -400)},
    "candle_warrens/copper": {"feature": _ore("minecraft:waxed_copper_block", 24), "placement": _in_rock(10, -1300, -400)},
    # Snow drifts and powder snow pits on the floors, icicles, ice in the rock.
    "snowfall_caves/snow": _scatter({"type": "minecraft:weighted", "entries": [
        {"data": {"id": "minecraft:snow", "properties": {"layers": str(n)}}, "weight": w} for n, w in ((1, 4), (2, 3), (3, 2), (4, 1))]},
        0.55, "floor", "snowfall_caves", -1300, -300),
    "snowfall_caves/powder_snow": _scatter({"id": "minecraft:powder_snow"}, 0.08, "in_floor", "snowfall_caves", -1300, -300),
    "snowfall_caves/icicles": {
        "feature": {"type": "minecraft:block_column", "direction": "down", "prioritize_tip": False,
                    "allowed_placement": {"type": "minecraft:matching_block_tag", "tag": "minecraft:air"},
                    "layers": [{"height": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 3},
                                "provider": {"id": "minecraft:packed_ice"}}]},  # plain ice melts by a light
        "placement": _on_ceiling(500, -1300, -300),
    },
    "snowfall_caves/packed_ice": {"feature": _ore("minecraft:packed_ice", 24), "placement": _in_rock(10, -1300, -300)},
    "showcase_tunnel": {"feature": "deepworld:showcase_tunnel", "placement": []},
    # Once per chunk, before anything else: hollows the shard fields and builds their shards.
    "shard_field": {"feature": "deepworld:shard_field", "placement": []},
    "lattice": {"feature": "deepworld:lattice", "placement": []},
    "zone_cleanup": {"feature": "deepworld:zone_cleanup", "placement": []},
    "low_gravity": {"feature": "deepworld:low_gravity", "placement": []},
    "stopped_time": {"feature": "deepworld:stopped_time", "placement": []},
    "scale_fields": {"feature": "deepworld:scale_fields", "placement": []},
    "skeleton_cavern": {"feature": "deepworld:skeleton_cavern", "placement": []},
    "overgrowth/nylium": _scatter({"id": "minecraft:crimson_nylium"}, 0.7, "in_floor", "overgrowth", -1060, -680),
    "overgrowth/plants": _scatter({"type": "minecraft:weighted", "entries": [
        {"data": {"id": "minecraft:crimson_roots"}, "weight": 6}, {"data": {"id": "minecraft:crimson_fungus"}, "weight": 1}]},
        0.25, "floor", "overgrowth", -1060, -680),
    "overgrowth/vines": {
        "feature": {"type": "minecraft:block_column", "direction": "down", "prioritize_tip": True,
                    "allowed_placement": {"type": "minecraft:matching_block_tag", "tag": "minecraft:air"},
                    "layers": [{"height": {"type": "minecraft:uniform", "min_inclusive": 0, "max_inclusive": 6},
                                "provider": {"id": "minecraft:weeping_vines_plant"}},
                               {"height": 1, "provider": {"id": "minecraft:weeping_vines", "properties": {"age": "25"}}}]},
        "placement": _on_ceiling(400, -1060, -680),
    },
    "overgrowth/stems": {
        "feature": {"type": "minecraft:block_column", "direction": "down", "prioritize_tip": False,
                    "allowed_placement": {"type": "minecraft:matching_block_tag", "tag": "minecraft:air"},
                    "layers": [{"height": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 3},
                                "provider": {"id": "minecraft:crimson_stem", "properties": {"axis": "y"}}}]},
        "placement": _on_ceiling(60, -1060, -680),
    },
    # A small sculk patch with a catalyst on it: the hearts world/Overgrowth makes breathe.
    "overgrowth/hearts": {
        "feature": {"type": "minecraft:sequence", "features": [
            {"feature": {"type": "minecraft:sculk_patch", "amount_per_charge": 14, "charge_count": 4, "growth_rounds": 0,
                         "spread_attempts": 40, "spread_rounds": 1}, "placement": []},
            {"feature": {"type": "minecraft:simple_block", "to_place": {"id": "minecraft:sculk_catalyst", "properties": {"bloom": "false"}}},
             "placement": [{"type": "minecraft:block_predicate_filter", "predicate": {
                 "type": "minecraft:has_sturdy_face", "direction": "up", "offset": [0, -1, 0]}}]},
        ]},
        "placement": [{"type": "minecraft:count", "count": 40}, {"type": "minecraft:in_square"}, _range(-1060, -680), {"type": "minecraft:biome"}],
    },
    "overgrowth/shroomlights": _scatter({"id": "minecraft:shroomlight"}, 0.012, "ceiling", "overgrowth", -1060, -680),
    "fossil_beds/giant_skeleton": {
        "feature": "deepworld:giant_skeleton",
        "placement": [
            {"type": "minecraft:count", "count": 24},
            {"type": "minecraft:in_square"},
            {"type": "minecraft:height_range", "height": {"type": "minecraft:uniform",
                "min_inclusive": {"absolute": -1100}, "max_inclusive": {"absolute": -100}}},
            {"type": "deepworld:clear_of_caverns"},
            {"type": "deepworld:away_from_lakes"},
            {"type": "minecraft:biome"},
        ],
    },
}

# Alien: single-colour palettes. Every block of the rock, the glass hanging from the ceilings, the candles on the
# floors and the lamps are one colour (or, for mono, white through grey to black). Scattered by weight in the deep,
# and every showcase has a district of each (Showcase.districtAt), so each hole has all five near it.
PALETTES = {
    "red": {
        "fog": "#6e1a1c", "water": "#8a2a2a", "particle": ("minecraft:crimson_spore", 0.01),
        "strata": ["red_terracotta", "red_concrete", "red_terracotta", "red_nether_bricks", "nether_wart_block",
                   "red_terracotta", "red_mushroom_block", "red_concrete"],
        "glass": ["red_stained_glass"], "candles": ["red_candle"], "accent": ["red_glazed_terracotta"],
        "lamp": "shroomlight", "extra": [("floor", {"id": "minecraft:red_mushroom"}, 0.05)],
    },
    "blue": {
        "fog": "#1d2f78", "water": "#2a3fa0", "particle": ("minecraft:warped_spore", 0.008),
        "strata": ["blue_terracotta", "blue_concrete", "light_blue_terracotta", "blue_ice", "blue_terracotta",
                   "cyan_terracotta", "blue_concrete", "blue_ice"],
        "glass": ["blue_stained_glass", "light_blue_stained_glass"], "candles": ["blue_candle", "light_blue_candle"],
        "accent": ["blue_glazed_terracotta", "light_blue_glazed_terracotta"],
        "lamp": "sea_lantern",
        "extra": [("ceiling", {"id": "minecraft:soul_lantern", "properties": {"hanging": "true", "waterlogged": "false"}}, 0.006)],
    },
    "green": {
        "fog": "#2c5a24", "water": "#3a7a30", "particle": ("minecraft:spore_blossom_air", 0.004),
        "strata": ["green_terracotta", "green_concrete", "moss_block", "lime_terracotta", "green_concrete",
                   "waxed_oxidized_copper", "green_terracotta", "moss_block"],
        "glass": ["green_stained_glass", "lime_stained_glass"], "candles": ["green_candle", "lime_candle"],
        "accent": ["green_glazed_terracotta", "lime_glazed_terracotta"],
        "lamp": "verdant_froglight", "extra": [("floor", {"id": "minecraft:moss_carpet"}, 0.3)],
    },
    "purple": {
        "fog": "#4e2470", "water": "#6a3a96", "particle": ("minecraft:reverse_portal", 0.004),
        "strata": ["purple_terracotta", "purple_concrete", "purpur_block", "amethyst_block", "purple_concrete",
                   "magenta_terracotta", "purpur_block", "purple_terracotta"],
        "glass": ["purple_stained_glass", "magenta_stained_glass"], "candles": ["purple_candle", "magenta_candle"],
        "accent": ["purple_glazed_terracotta", "magenta_glazed_terracotta"],
        "lamp": "pearlescent_froglight",
        "extra": [("floor", {"id": "minecraft:amethyst_cluster", "properties": {"facing": "up", "waterlogged": "false"}}, 0.03)],
    },
    "mono": {
        "fog": "#8a8a8a", "water": "#9a9a9a", "particle": ("minecraft:white_ash", 0.02),
        "strata": ["white_concrete", "calcite", "light_gray_concrete", "gray_concrete", "black_concrete", "blackstone",
                   "smooth_basalt", "quartz_block"],
        "glass": ["white_stained_glass", "light_gray_stained_glass", "gray_stained_glass", "black_stained_glass"],
        "candles": ["white_candle", "light_gray_candle", "gray_candle", "black_candle"],
        # Greys only: white, light gray and black glazed terracotta all have colour in them.
        "accent": ["chiseled_quartz_block", "quartz_pillar", "gray_glazed_terracotta", "chiseled_deepslate",
                   "chiseled_polished_blackstone", "coal_block"],
        "lamp": "sea_lantern",
        "extra": [("floor", {"id": "minecraft:end_rod", "properties": {"facing": "up"}}, 0.01)],
    },
}
PALETTE_MIN_Y = -2032
PALETTE_MAX_Y = -1100


def _weighted(states):
    return {"type": "minecraft:weighted", "entries": [{"data": state, "weight": 1} for state in states]}


def _add_palettes():
    for colour, p in PALETTES.items():
        name = f"{colour}_palette"
        lo, hi = PALETTE_MIN_Y, PALETTE_MAX_Y
        BIOMES[name] = {
            "showcase": True,
            "min_y": lo,
            "max_y": hi,
            "weights": [(-1100, 0.0), (-1350, 0.6), (-2032, 0.6)],
            # A band round every hole, seen in the shaft walls while digging; HoleLayout picks its depth per hole
            # (between -1120 and -1920, clear of the zones), so min/max here only bound the search.
            "hole_pocket": {"min_y": -1905, "max_y": -1135, "radius": 34, "height": 11},
            "fog": p["fog"],
            "water_fog": p["fog"],
            "water_color": p["water"],
            "music_volume": 0.0,
            "particles": [{"particle": {"type": p["particle"][0]}, "probability": p["particle"][1]}],
            "spawns": _spawns(_monsters(scale=0.6), BATS),
            "strata": ([f"minecraft:{b}" for b in p["strata"]], 2, 12.0),
            "custom_features": {VEGETAL_DECORATION: [f"deepworld:{name}/{f}" for f in
                                                     ["glass", "candles", "accent", "lamps"] + [f"extra{i}" for i in range(len(p["extra"]))]]},
            "features": {},
        }
        CUSTOM_PLACED[f"{name}/glass"] = {
            "feature": {"type": "minecraft:block_column", "direction": "down", "prioritize_tip": False,
                        "allowed_placement": {"type": "minecraft:matching_block_tag", "tag": "minecraft:air"},
                        "layers": [{"height": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 4},
                                    "provider": _weighted([{"id": f"minecraft:{g}"} for g in p["glass"]])}]},
            "placement": _on_ceiling(300, lo, hi),
        }
        CUSTOM_PLACED[f"{name}/candles"] = _scatter(_weighted([
            {"id": f"minecraft:{c}", "properties": {"candles": str(n), "lit": "true", "waterlogged": "false"}}
            for c in p["candles"] for n in range(1, 5)]), 0.05, "floor", name, lo, hi)
        CUSTOM_PLACED[f"{name}/accent"] = _scatter(_weighted([{"id": f"minecraft:{a}"} for a in p["accent"]]), 0.04, "in_floor", name, lo, hi)
        CUSTOM_PLACED[f"{name}/lamps"] = _scatter({"id": f"minecraft:{p['lamp']}"}, 0.012, "ceiling", name, lo, hi)
        for i, (where, state, chance) in enumerate(p["extra"]):
            CUSTOM_PLACED[f"{name}/extra{i}"] = _scatter(state, chance, where, name, lo, hi)


_add_palettes()

STRATA_WARP_NOISE = {"base_octave": -7, "octave_count": 3, "base_amplitude": 1.0}


def sealed_biome(template):
    """Overworld below -64 before fill: nothing generates, nothing spawns."""
    biome = copy.deepcopy(template)
    biome["attributes"] = {"minecraft:gameplay/natural_mob_spawns": _spawns()}
    biome["features"] = [[] for _ in range(STEP_COUNT)]
    biome["carvers"] = []
    return biome


def build(vanilla_biomes, load_placed, deep_ore_ids):
    """
    Returns (biomes, placed_features, strata_rules, biome_source_entries, top_band, hole_pockets, mirror_biome).
    load_placed(name) loads a vanilla placed feature; deep_ore_ids are the deep ore placed
    feature ids that every biome gets.
    """
    template = vanilla_biomes("dripstone_caves")
    biomes = {}
    placed = {}
    strata = {}
    entries = []
    top_band = None
    pockets = []
    mirror_biome = None
    shard_field_biome = None
    lattice_biome = None
    cavern_biomes = []
    placed.update(_scorched_placed())

    for name, spec in BIOMES.items():
        biome = copy.deepcopy(template)
        if "vanilla_attributes" in spec:
            # Music, mobs and visuals straight from the vanilla biome.
            attributes = copy.deepcopy(vanilla_biomes(spec["vanilla_attributes"])["attributes"])
        else:
            attributes = {"minecraft:gameplay/natural_mob_spawns": spec["spawns"]}
        if spec.get("music"):
            attributes["minecraft:audio/background_music"] = {
                "default": {"max_delay": 24000, "min_delay": 12000, "sound": spec["music"]}
            }
        if "music_volume" in spec:
            attributes["minecraft:audio/music_volume"] = spec["music_volume"]
        if spec.get("fog"):
            attributes["minecraft:visual/fog_color"] = spec["fog"]
            # Without it the overworld's blue sky shows wherever a view runs out of blocks (the lattice's void).
            attributes["minecraft:visual/sky_color"] = spec["fog"]
        if spec.get("water_fog"):
            attributes["minecraft:visual/water_fog_color"] = spec["water_fog"]
        if spec.get("particles"):
            attributes["minecraft:visual/ambient_particles"] = {"argument": spec["particles"], "modifier": "append"}
        if spec.get("ambient_sounds"):
            attributes["minecraft:audio/ambient_sounds"] = vanilla_biomes(spec["ambient_sounds"])["attributes"]["minecraft:audio/ambient_sounds"]
        biome["attributes"] = attributes
        biome["effects"] = {"water_color": spec.get("water_color", "#3f76e4")}
        if spec.get("vanilla_effects"):
            biome["effects"] = copy.deepcopy(vanilla_biomes(spec["vanilla_attributes"])["effects"])
        biome["carvers"] = []

        steps = [[] for _ in range(STEP_COUNT)]
        if not spec.get("mirror"):
            steps[UNDERGROUND_ORES].extend(deep_ore_ids)
        plain = spec.get("mirror") or spec.get("shard_field") or spec.get("lattice") or spec.get("cavern")
        # Shared and biome-specific entries for the same feature add up.
        feature_specs = {}
        for source in (({} if plain else SHARED_FEATURES), spec["features"]):
            for step, items in source.items():
                merged = feature_specs.setdefault(step, {})
                for vanilla_name, scale in items:
                    merged[vanilla_name] = merged.get(vanilla_name, 0.0) + scale
        for step, items in sorted(feature_specs.items()):
            for vanilla_name, scale in items.items():
                feature_id = f"deep/{name}/{vanilla_name}"
                placed[feature_id] = deep_placed_feature(
                    load_placed(vanilla_name), max(spec["min_y"], DEEP_MIN_Y + 6), spec["max_y"], scale,
                    DEPTH_WEIGHTED.get(vanilla_name), vanilla_name in AWAY_FROM_LAKES, vanilla_name in CLEAR_OF_CAVERNS,
                )
                if vanilla_name in BIOME_FIRST:
                    placement = placed[feature_id]["placement"]
                    height = next(i for i, m in enumerate(placement) if m["type"] == "minecraft:height_range")
                    placement.insert(height + 1, {"type": "minecraft:biome"})
                steps[step].append(f"deepworld:{feature_id}")
        for step, ids in spec.get("custom_features", {}).items():
            steps[step].extend(ids)
        # Updraft ore was added to the biomes after the rest, at the end of the ore step; keep it there
        # (feature order within a step changes what generates).
        updraft = [i for i in steps[UNDERGROUND_ORES] if "ore_updraft" in i]
        steps[UNDERGROUND_ORES] = [i for i in steps[UNDERGROUND_ORES] if "ore_updraft" not in i] + updraft
        # Last of all: clear what other features built in the lattice and shard fields (zone_cleanup), and anything
        # left inside a showcase tunnel.
        steps[STEP_COUNT - 1].append("deepworld:zone_cleanup")
        steps[STEP_COUNT - 1].append("deepworld:showcase_tunnel")
        biome["features"] = steps
        biomes[name] = biome

        if "rule" in spec:
            strata[name] = spec["rule"]
        if "strata" in spec:
            layers, thickness, warp = spec["strata"]
            strata[name] = _strata(name, layers, thickness, warp, spec.get("strata_top_fade"))

        if "hole_pocket" in spec:
            pockets.append({"biome": f"deepworld:{name}", **spec["hole_pocket"]})
        if "second_pocket" in spec:
            pockets.append({"biome": f"deepworld:{name}", **spec["second_pocket"]})
        if "top_band" in spec:
            top_band = {"biome": f"deepworld:{name}", **spec["top_band"]}
            continue
        if spec.get("mirror"):
            # Placed by MirrorZones, not by weight.
            mirror_biome = f"deepworld:{name}"
            continue
        if spec.get("shard_field"):
            shard_field_biome = f"deepworld:{name}"
            continue
        if spec.get("lattice"):
            lattice_biome = f"deepworld:{name}"
            continue
        if spec.get("cavern"):
            cavern_biomes.append({"zones": spec["cavern"], "biome": f"deepworld:{name}"})
            continue
        entries.append({
            "biome": f"deepworld:{name}",
            "min_y": spec["min_y"],
            "max_y": spec["max_y"],
            "weights": [{"y": y, "weight": weight} for y, weight in spec["weights"]],
        })

    # One biome per kind of shard, in ShardZones.Kind order: the vanilla biome (colours, temperature, music,
    # mobs) with its own fog, and only the shard field feature (in case a chunk has nothing but a shard).
    shard_biomes = []
    for kind, vanilla_name, fog in SHARD_KINDS:
        biome = copy.deepcopy(vanilla_biomes(vanilla_name))
        biome["attributes"]["minecraft:visual/fog_color"] = fog
        biome["attributes"]["minecraft:visual/sky_color"] = fog
        steps = [[] for _ in range(STEP_COUNT)]
        steps[RAW_GENERATION].append("deepworld:shard_field")
        steps[STEP_COUNT - 1].append("deepworld:zone_cleanup")
        steps[STEP_COUNT - 1].append("deepworld:showcase_tunnel")
        biome["features"] = steps
        biome["carvers"] = []
        biomes[f"shard_{kind}"] = biome
        shard_biomes.append(f"deepworld:shard_{kind}")
    return biomes, placed, strata, entries, top_band, pockets, mirror_biome, shard_field_biome, shard_biomes, lattice_biome, cavern_biomes


# Kinds of shard (ShardZones.Kind order): name, the vanilla biome it copies, its fog.
SHARD_KINDS = [
    ("desert", "desert", "#d8c18c"),
    ("snowy_taiga", "snowy_taiga", "#c3d3e2"),
    ("ocean", "ocean", "#2f6ea6"),
    ("badlands", "badlands", "#c06f3a"),
    ("mushroom_fields", "mushroom_fields", "#8b7598"),
    ("cherry_grove", "cherry_grove", "#e8b2cb"),
]


def strata_material_rule(strata):
    """Per-biome strata, only below -64. Goes before vanilla's underground rule."""
    rules = []
    for name, rule in strata.items():
        rules.append({
            "type": "minecraft:condition",
            "if_true": {"type": "minecraft:biome", "biome_is": [f"deepworld:{name}"]},
            "then_run": rule,
        })
    return {
        "type": "minecraft:condition",
        "if_true": {
            "type": "minecraft:not",
            "invert": {"type": "minecraft:y_above", "anchor": {"absolute": -64}, "surface_depth_multiplier": 0, "add_stone_depth": False},
        },
        "then_run": {"type": "minecraft:sequence", "sequence": rules},
    }
