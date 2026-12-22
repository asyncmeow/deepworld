#!/usr/bin/env python3
"""Generate Deep World's vanilla-derived worldgen overrides.

Usage:
    python3 tools/generate_worldgen.py /path/to/extracted/vanilla/data

The input is the data/ directory from the Minecraft 26.4 client jar. Keeping
this script makes the small set of vanilla differences explicit and repeatable.
"""

import copy
import json
import sys
from pathlib import Path

import deep_biomes

VANILLA_MIN_Y = -64
DEEP_MIN_Y = -2032
DEEP_HEIGHT = 2352


# The guard caves' thresholds (see guard_caves below): how wide the tight tunnels are, how much of the cheese is rooms.
GUARD_TIGHT_TUNNELS = -0.08
GUARD_ROOMS = 0.68

def load(path: Path):
    with path.open(encoding="utf-8") as f:
        return json.load(f)


def dump(path: Path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
        f.write("\n")


def convert_above_bottom_anchors(node):
    if isinstance(node, dict):
        if set(node) == {"above_bottom"}:
            return {"absolute": VANILLA_MIN_Y + node["above_bottom"]}
        return {key: convert_above_bottom_anchors(value) for key, value in node.items()}
    if isinstance(node, list):
        return [convert_above_bottom_anchors(value) for value in node]
    return node


DEEP_ORE_TOP_Y = -65
# Vanilla rates are sampled here (the deepest minable vanilla layer) and held
# constant down to the floor.
DEEP_ORE_SAMPLE_Y = -59


def anchor_y(anchor):
    anchor = convert_above_bottom_anchors(anchor)
    if "absolute" in anchor:
        return anchor["absolute"]
    if "below_top" in anchor:
        return VANILLA_MIN_Y + 384 - 1 - anchor["below_top"]
    raise ValueError(anchor)


def placements_per_block(placement, y):
    """Expected placements per chunk per block of height at y, for a vanilla ore."""
    count = 1.0
    density = None
    for modifier in placement:
        kind = modifier["type"]
        if kind == "minecraft:count":
            value = modifier["count"]
            if isinstance(value, dict):
                count *= (value["min_inclusive"] + value["max_inclusive"]) / 2
            else:
                count *= value
        elif kind == "minecraft:rarity_filter":
            count /= modifier["chance"]
        elif kind == "minecraft:height_range":
            height = modifier["height"]
            low = anchor_y(height["min_inclusive"])
            high = anchor_y(height["max_inclusive"])
            if height["type"] == "minecraft:uniform":
                density = 1.0 / (high - low + 1) if low <= y <= high else 0.0
            elif height["type"] == "minecraft:trapezoid" and not height.get("plateau"):
                half = (high - low) / 2
                mid = low + half
                density = max(0.0, 1 - abs(y - mid) / half) / half
            else:
                return 0.0
    return 0.0 if density is None else count * density


def deep_ore_placement(vanilla_placement):
    """Same feature, spread over -2032..-65 at the vanilla rate found at -59."""
    per_block = placements_per_block(vanilla_placement, DEEP_ORE_SAMPLE_Y)
    expected = per_block * (DEEP_ORE_TOP_Y - DEEP_MIN_Y + 1)
    if expected < 0.05:
        return None
    if expected >= 1:
        frequency = [{"type": "minecraft:count", "count": round(expected)}]
    else:
        frequency = [{"type": "minecraft:rarity_filter", "chance": round(1 / expected)}]
    return frequency + [
        {"type": "minecraft:in_square"},
        {
            "type": "minecraft:height_range",
            "height": {
                "type": "minecraft:uniform",
                "min_inclusive": {"absolute": DEEP_MIN_Y},
                "max_inclusive": {"absolute": DEEP_ORE_TOP_Y},
            },
        },
        {"type": "minecraft:biome"},
    ]


def replace_gradient(node, old_from, old_to, new_from, new_to):
    if isinstance(node, dict):
        if (
            node.get("type") == "minecraft:gradient"
            and node.get("axis") == "y"
            and node.get("from_coordinate") == old_from
            and node.get("to_coordinate") == old_to
        ):
            result = copy.deepcopy(node)
            result["from_coordinate"] = new_from
            result["to_coordinate"] = new_to
            return result, True
        found = False
        result = {}
        for key, value in node.items():
            result[key], child_found = replace_gradient(value, old_from, old_to, new_from, new_to)
            found |= child_found
        return result, found
    if isinstance(node, list):
        found = False
        result = []
        for value in node:
            child, child_found = replace_gradient(value, old_from, old_to, new_from, new_to)
            result.append(child)
            found |= child_found
        return result, found
    return node, False


def replace_embedded_depth(node):
    if isinstance(node, dict):
        left = node.get("left")
        if (
            node.get("type") == "minecraft:add"
            and node.get("right") == "minecraft:overworld/offset"
            and isinstance(left, dict)
            and left.get("type") == "minecraft:gradient"
            and left.get("from_coordinate") == -64
            and left.get("to_coordinate") == 320
        ):
            return "minecraft:overworld/depth", True
        found = False
        result = {}
        for key, value in node.items():
            result[key], child_found = replace_embedded_depth(value)
            found |= child_found
        return result, found
    if isinstance(node, list):
        found = False
        result = []
        for value in node:
            child, child_found = replace_embedded_depth(value)
            result.append(child)
            found |= child_found
        return result, found
    return node, False


def main():
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    vanilla = Path(sys.argv[1])
    if (vanilla / "data").is_dir():
        vanilla = vanilla / "data"
    if not (vanilla / "minecraft").is_dir():
        raise SystemExit(f"Expected a vanilla data directory containing minecraft/: {vanilla}")

    out = Path(__file__).resolve().parents[1] / "src/main/resources/data/minecraft"
    mod_out = out.parent / "deepworld"

    # Dimension type: keep the same logical top at Y=320, extend the bottom.
    dimension_type = load(vanilla / "minecraft/dimension_type/overworld.json")
    dimension_type["min_y"] = DEEP_MIN_Y
    dimension_type["height"] = DEEP_HEIGHT
    dimension_type["logical_height"] = DEEP_HEIGHT
    dump(out / "dimension_type/overworld.json", dimension_type)

    # Noise settings for the overworld. Its deep range is placeholder until
    # the shadow-dimension fill pipeline copies real terrain in.
    noise_settings = load(vanilla / "minecraft/worldgen/noise_settings/overworld.json")
    noise_settings["noise"]["min_y"] = DEEP_MIN_Y
    noise_settings["noise"]["height"] = DEEP_HEIGHT
    noise_settings["material_rule"] = "deepworld:overworld"
    dump(out / "worldgen/noise_settings/overworld.json", noise_settings)

    # Shadow dimension: same horizontal range, top at -48 so it does not pay
    # for surface generation. It uses the same biome source and seed.
    shadow_noise = copy.deepcopy(noise_settings)
    shadow_noise["noise"]["min_y"] = DEEP_MIN_Y
    shadow_noise["noise"]["height"] = 1984
    shadow_noise["material_rule"] = "deepworld:shadow"
    # Side caverns (and their lakes) are carved on top of the deep terrain, shadow only.
    # Around holes, the deep terrain is replaced by rock with ordinary tunnels
    # (deepworld:hole_guard), so a hole dug straight down doesn't open into a giant space.
    # Outermost, the shard guard (deepworld:shard_guard): no cave of any kind cuts into a shard field or its walls.
    shadow_noise["noise_router"]["final_density"] = {"type": "deepworld:shard_guard", "input": {
        "type": "deepworld:caverns",
        "input": {
            "type": "deepworld:hole_guard",
            # Mirror caves (deepworld:mirror) go under the guard, so a hole is guarded wherever it is.
            # Inside a zone it carves its own caves first (cheese-like caves plus winding tunnels), as deep rock
            # there is often nearly solid.
            "input": {
                "type": "deepworld:mirror",
                "input": "minecraft:overworld/deep/final_density",
                "caves": {"type": "minecraft:min",
                          "left": {"type": "minecraft:add", "left": 0.22,
                                        "right": {"type": "minecraft:noise", "noise": "minecraft:cave_cheese", "xz_scale": 1.0, "y_scale": 0.6666666666666666}},
                          "right": "deepworld:hole_tunnels"},
            },
            "tunnels": "deepworld:guard_caves",
        },
    }}
    # Tunnels: where two independent noises are both near zero, which traces winding tubes.
    for name in ("tunnel_a", "tunnel_b"):
        dump(mod_out / "worldgen/noise" / f"{name}.json", {"base_octave": -6, "octave_count": 2, "base_amplitude": 1.0})

    def tunnel_noise(name):
        return {"type": "minecraft:abs", "input": {"type": "minecraft:noise", "noise": f"deepworld:{name}", "xz_scale": 1.0, "y_scale": 0.6}}

    dump(mod_out / "worldgen/density_function/hole_tunnels.json", {
        "type": "minecraft:add",
        "left": {"type": "minecraft:max", "left": tunnel_noise("tunnel_a"), "right": tunnel_noise("tunnel_b")},
        "right": -0.06,
    })
    # Around a hole, the caves a hole dug straight down passes through (deepworld:hole_guard keeps out anything
    # bigger): the tunnels above, a second, tighter and wigglier set, and small rooms where a short noise peaks.
    # Tuned so a hole meets a cave about as often as in vanilla's cave layers.
    for name in ("tunnel_c", "tunnel_d"):
        dump(mod_out / "worldgen/noise" / f"{name}.json", {"base_octave": -5, "octave_count": 2, "base_amplitude": 1.0})
    dump(mod_out / "worldgen/noise/guard_rooms.json", {"base_octave": -4, "octave_count": 1, "base_amplitude": 1.0})

    def tight_noise(name):
        return {"type": "minecraft:abs", "input": {"type": "minecraft:noise", "noise": f"deepworld:{name}", "xz_scale": 1.0, "y_scale": 0.9}}

    dump(mod_out / "worldgen/density_function/guard_caves.json", {
        "type": "minecraft:min",
        "left": "deepworld:hole_tunnels",
        "right": {
            "type": "minecraft:min",
            "left": {"type": "minecraft:add", "right": GUARD_TIGHT_TUNNELS,
                     "left": {"type": "minecraft:max", "left": tight_noise("tunnel_c"), "right": tight_noise("tunnel_d")}},
            # Rooms: one short-wavelength octave, so a room is never more than about 10 blocks across.
            "right": {"type": "minecraft:add", "left": GUARD_ROOMS,
                      "right": {"type": "minecraft:mul", "left": -1.0,
                                "right": {"type": "minecraft:abs", "input": {"type": "minecraft:noise", "noise": "deepworld:guard_rooms",
                                                                              "xz_scale": 1.0, "y_scale": 1.4}}}},
        },
    })
    dump(mod_out / "worldgen/noise_settings/shadow.json", shadow_noise)

    shadow_type = copy.deepcopy(dimension_type)
    shadow_type["min_y"] = DEEP_MIN_Y
    shadow_type["height"] = 1984
    shadow_type["logical_height"] = 1984
    shadow_type["has_skylight"] = False
    dump(mod_out / "dimension_type/shadow.json", shadow_type)

    # The overworld below -64 is placeholder until filled from the shadow (biomes included),
    # so it only needs one bare biome. The shadow gets the real deep biomes.
    deep_biome_source = {
        "type": "deepworld:deep_overworld",
        "vanilla": "minecraft:overworld",
        "deep_biomes": [
            {
                "biome": "deepworld:sealed_deep",
                "min_y": DEEP_MIN_Y,
                "max_y": -65,
            }
        ],
    }
    shadow_biome_source = {
        "type": "deepworld:deep_overworld",
        "vanilla": "minecraft:overworld",
        # Far above the shadow's top (-48): every biome query in the shadow, including
        # structures' checks near Y 0, gets a deep biome. So no surface biome features
        # and no vanilla structures generate there (vanilla structures belong to the
        # overworld only; the shadow's copies would never match).
        "deep_top": 10000,
        "deep_biomes": "__DEEP_ENTRIES__",
    }
    # Dimension registry entries are generated in code rather than shipped in
    # the 26.4 jars. This is the vanilla overworld generator definition.
    dimension = {
        "type": "minecraft:overworld",
        "generator": {
            "type": "minecraft:noise",
            "biome_source": deep_biome_source,
            "settings": "minecraft:overworld",
        },
    }
    dump(out / "dimension/overworld.json", dimension)

    # Pristine copy of the overworld (same seed, type and generator) used by
    # /deepworld fill resetchunk. Only chunks that get reset are ever generated.
    dump(mod_out / "dimension/pristine.json", copy.deepcopy(dimension))

    shadow_dimension = {
        "type": "deepworld:shadow",
        "generator": {
            "type": "minecraft:noise",
            "biome_source": shadow_biome_source,
            "settings": "deepworld:shadow",
        },
    }

    # Deep ores: every vanilla ore still present at -59, at that density, down to the floor.
    deep_ores = []
    template_features = load(vanilla / "minecraft/worldgen/biome/deep_dark.json")["features"]
    for feature_id in template_features[6]:
        name = feature_id.removeprefix("minecraft:")
        if not name.startswith("ore_"):
            continue
        vanilla_placed = load(vanilla / "minecraft/worldgen/placed_feature" / f"{name}.json")
        placement = deep_ore_placement(vanilla_placed["placement"])
        if placement is None:
            continue
        dump(
            mod_out / "worldgen/placed_feature/deep" / f"{name}.json",
            {"feature": vanilla_placed["feature"], "placement": placement},
        )
        deep_ores.append(f"deepworld:deep/{name}")
    # Coal, copper and iron stop (or nearly do) above the band in vanilla, but are needed all the way down, for torches,
    # smelting, drills and trading: veins per chunk over the deep world's 1,968 layers.
    for name, count in {"coal": 90, "copper_small": 45, "iron": 70}.items():
        dump(
            mod_out / "worldgen/placed_feature/deep" / f"ore_{name}_deep.json",
            {"feature": f"minecraft:ore_{name}", "placement": [
                {"type": "minecraft:count", "count": count},
                {"type": "minecraft:in_square"},
                {"type": "minecraft:height_range", "height": {"type": "minecraft:uniform",
                    "min_inclusive": {"absolute": DEEP_MIN_Y}, "max_inclusive": {"absolute": DEEP_ORE_TOP_Y}}},
                {"type": "minecraft:biome"},
            ]},
        )
        deep_ores.append(f"deepworld:deep/ore_{name}_deep")
    # Updraft ore (Deep World's own block): hand-written placed features, in every deep biome.
    deep_ores += [f"deepworld:deep/ore_updraft_{band}" for band in ("upper", "middle", "lower")]

    def vanilla_biome(name):
        return load(vanilla / "minecraft/worldgen/biome" / f"{name}.json")

    def vanilla_placed(name):
        return load(vanilla / "minecraft/worldgen/placed_feature" / f"{name}.json")

    biomes, deep_placed, strata, entries, top_band, pockets, mirror_biome, shard_field_biome, shard_biomes, lattice_biome, cavern_biomes = deep_biomes.build(vanilla_biome, vanilla_placed, deep_ores)
    for name, biome in biomes.items():
        dump(mod_out / "worldgen/biome" / f"{name}.json", biome)
    for feature_id, feature in deep_placed.items():
        dump(mod_out / "worldgen/placed_feature" / f"{feature_id}.json", feature)
    for feature_id, feature in deep_biomes.CUSTOM_PLACED.items():
        dump(mod_out / "worldgen/placed_feature" / f"{feature_id}.json", feature)
    dump(mod_out / "worldgen/feature/giant_skeleton.json", {"type": "deepworld:giant_skeleton"})
    dump(mod_out / "worldgen/feature/showcase_tunnel.json", {"type": "deepworld:showcase_tunnel"})
    dump(mod_out / "worldgen/feature/mirror_ores.json", {"type": "deepworld:mirror_ores"})
    dump(mod_out / "worldgen/feature/shard_field.json", {"type": "deepworld:shard_field"})
    dump(mod_out / "worldgen/feature/lattice.json", {"type": "deepworld:lattice"})
    dump(mod_out / "worldgen/feature/zone_cleanup.json", {"type": "deepworld:zone_cleanup"})
    dump(mod_out / "worldgen/feature/low_gravity.json", {"type": "deepworld:low_gravity"})
    dump(mod_out / "worldgen/feature/stopped_time.json", {"type": "deepworld:stopped_time"})
    dump(mod_out / "worldgen/feature/scale_fields.json", {"type": "deepworld:scale_fields"})
    dump(mod_out / "worldgen/feature/skeleton_cavern.json", {"type": "deepworld:skeleton_cavern"})
    dump(mod_out / "worldgen/noise/strata_warp.json", deep_biomes.STRATA_WARP_NOISE)
    shadow_biome_source["deep_biomes"] = entries
    shadow_biome_source["top_band"] = top_band
    shadow_biome_source["hole_pockets"] = pockets
    shadow_biome_source["mirror_biome"] = mirror_biome
    shadow_biome_source["shard_field_biome"] = shard_field_biome
    shadow_biome_source["shard_biomes"] = shard_biomes
    shadow_biome_source["lattice_biome"] = lattice_biome
    shadow_biome_source["cavern_biomes"] = cavern_biomes
    shadow_biome_source["showcase_biomes"] = [f"deepworld:{name}" for name, spec in deep_biomes.BIOMES.items() if spec.get("showcase")]
    shadow_dimension["generator"]["biome_source"] = shadow_biome_source
    dump(mod_out / "dimension/shadow.json", shadow_dimension)

    sealed = deep_biomes.sealed_biome(vanilla_biome("deep_dark"))
    dump(mod_out / "worldgen/biome/sealed_deep.json", sealed)
    # Biomes from earlier builds, kept registered so old test worlds still load.
    dump(mod_out / "worldgen/biome/test_deep.json", sealed)
    dump(mod_out / "worldgen/biome/shadow_deep.json", biomes["deep_caves"])

    # Real bedrock band at -64..-60. The vanilla bedrock_floor rule remains
    # bottom-relative and forms the real floor at -2032.
    def y_above(y):
        return {
            "type": "minecraft:y_above",
            "add_stone_depth": False,
            "anchor": {"absolute": y},
            "surface_depth_multiplier": 0,
        }

    bedrock_band = {
        "type": "minecraft:condition",
        "if_true": y_above(-64),
        "then_run": {
            "type": "minecraft:condition",
            "if_true": {
                "type": "minecraft:not",
                "invert": y_above(-59),
            },
            "then_run": {
                "type": "minecraft:condition",
                "if_true": {
                    "type": "minecraft:vertical_gradient",
                    "false_at_and_above": {"absolute": -59},
                    "random_name": "minecraft:bedrock_floor",
                    "true_at_and_below": {"absolute": -64},
                },
                "then_run": {
                    "type": "minecraft:block",
                    "result_state": "minecraft:bedrock",
                },
            },
        },
    }
    dump(mod_out / "worldgen/material_rule/bedrock_band.json", bedrock_band)

    placeholder = {
        "type": "minecraft:condition",
        "if_true": {
            "type": "minecraft:vertical_gradient",
            "false_at_and_above": {"absolute": -63},
            "random_name": "deepworld:placeholder",
            "true_at_and_below": {"absolute": -64},
        },
        "then_run": {
            "type": "minecraft:block",
            "result_state": "minecraft:deepslate",
        },
    }
    dump(mod_out / "worldgen/material_rule/placeholder.json", placeholder)

    # The real overworld uses the band plus placeholder deepslate below it.
    vanilla_material = load(vanilla / "minecraft/worldgen/material_rule/overworld.json")
    overworld_material = {
        "type": "minecraft:sequence",
        "sequence": [
            "minecraft:bedrock_floor",
            "deepworld:bedrock_band",
            "deepworld:placeholder",
            *vanilla_material["sequence"][1:],
        ],
    }
    dump(mod_out / "worldgen/material_rule/overworld.json", overworld_material)

    # The shadow has real deep worldgen and no bedrock band at -64. Deep biome strata go
    # just before vanilla's underground rule (which would make everything deepslate).
    shadow_material = copy.deepcopy(vanilla_material)
    underground_index = shadow_material["sequence"].index("minecraft:overworld/underground")
    shadow_material["sequence"].insert(underground_index, "deepworld:deep_strata")
    # Lake shores win over strata: basalt and magma around lava lakes, clay around water.
    shadow_material["sequence"].insert(underground_index, {"type": "deepworld:lake_shore", "random_name": "deepworld:lake_shore"})
    dump(mod_out / "worldgen/material_rule/shadow.json", shadow_material)
    dump(mod_out / "worldgen/material_rule/deep_strata.json", deep_biomes.strata_material_rule(strata))

    # Preserve vanilla depth at and above -64, use a deep gradient below it.
    # The deep branch reaches the same value at -64, avoiding a discontinuity.
    depth = load(vanilla / "minecraft/worldgen/density_function/overworld/depth.json")
    deep_depth = {
        "type": "minecraft:add",
        "left": {
            "type": "minecraft:gradient",
            "axis": "y",
            "from_coordinate": DEEP_MIN_Y,
            "from_value": 0.5,
            "to_coordinate": -64,
            "to_value": 1.5,
        },
        "right": "minecraft:overworld/offset",
    }
    depth = {
        "type": "minecraft:range_choice",
        "input": "minecraft:y",
        "min_inclusive": -64.0,
        "max_exclusive": 1000000.0,
        "when_in_range": depth,
        "when_out_of_range": deep_depth,
    }
    dump(out / "worldgen/density_function/overworld/depth.json", depth)

    # Cave/final-density layers for the overworld:
    # - Y >= 0: exact vanilla.
    # - -59..0: deepslate caves stay open into the band.
    # - -64..-60: forced solid so the band seals.
    # - below -64: constant solid placeholder. The shadow dimension uses the
    #   separate deep density function above.
    vanilla_final_density = load(vanilla / "minecraft/worldgen/density_function/overworld/final_density.json")
    deep_final_density, found = replace_gradient(
        vanilla_final_density, -64, -40, DEEP_MIN_Y, DEEP_MIN_Y + 40
    )
    if not found:
        raise RuntimeError("Could not find vanilla bottom slide")
    dump(out / "worldgen/density_function/overworld/deep/final_density.json", deep_final_density)

    tweaked_final_density = copy.deepcopy(vanilla_final_density)
    tweaked_final_density, replaced = replace_gradient(tweaked_final_density, -64, -40, -64, -40)
    if not replaced:
        raise RuntimeError("Could not find deepslate bottom slide")
    # Replace the bottom-slide alpha with 1.0 rather than relocating it: the
    # deepslate branch is only used above the solid band.
    def set_gradient_alpha_one(node):
        if isinstance(node, dict):
            if (
                node.get("type") == "minecraft:gradient"
                and node.get("axis") == "y"
                and node.get("from_coordinate") == -64
                and node.get("to_coordinate") == -40
            ):
                return {"type": "minecraft:constant", "value": 1.0}, True
            found_inner = False
            result = {}
            for key, value in node.items():
                result[key], child_found = set_gradient_alpha_one(value)
                found_inner |= child_found
            return result, found_inner
        if isinstance(node, list):
            found_inner = False
            result = []
            for value in node:
                child, child_found = set_gradient_alpha_one(value)
                result.append(child)
                found_inner |= child_found
            return result, found_inner
        return node, False

    tweaked_final_density, replaced = set_gradient_alpha_one(tweaked_final_density)
    if not replaced:
        raise RuntimeError("Could not open deepslate caves")
    dump(out / "worldgen/density_function/overworld/deepslate_final_density.json", tweaked_final_density)

    final_density = {
        "type": "minecraft:range_choice",
        "input": "minecraft:y",
        "min_inclusive": -59.0,
        "max_exclusive": 1000000.0,
        "when_in_range": {
            "type": "minecraft:range_choice",
            "input": "minecraft:y",
            "min_inclusive": 0.0,
            "max_exclusive": 1000000.0,
            "when_in_range": vanilla_final_density,
            "when_out_of_range": "minecraft:overworld/deepslate_final_density",
        },
        "when_out_of_range": {
            "type": "minecraft:range_choice",
            "input": "minecraft:y",
            "min_inclusive": -64.0,
            "max_exclusive": -59.0,
            "when_in_range": {"type": "minecraft:constant", "value": 1.0},
            "when_out_of_range": {"type": "minecraft:constant", "value": 1.0},
        },
    }
    dump(out / "worldgen/density_function/overworld/final_density.json", final_density)

    # Extend the preliminary-surface search and use the new depth branch.
    preliminary = load(vanilla / "minecraft/worldgen/density_function/overworld/preliminary_surface_level.json")
    preliminary["lower_bound"] = DEEP_MIN_Y
    preliminary, found_depth = replace_embedded_depth(preliminary)
    if not found_depth:
        raise RuntimeError("Could not find embedded depth function in preliminary surface level")
    dump(out / "worldgen/density_function/overworld/preliminary_surface_level.json", preliminary)

    # Noodles extend through the deep world. Above -60 behavior is unchanged.
    noodle = load(vanilla / "minecraft/worldgen/density_function/overworld/caves/noodle.json")
    noodle_text = json.dumps(noodle)
    noodle_text = noodle_text.replace('"min_inclusive": -60.0', f'"min_inclusive": {DEEP_MIN_Y}.0')
    dump(out / "worldgen/density_function/overworld/caves/noodle.json", json.loads(noodle_text))

    # Keep carvers at their vanilla absolute Y ranges instead of spreading
    # their biased distribution across the entire deep range.
    for name in ("cave", "cave_extra_underground"):
        carver = load(vanilla / f"minecraft/worldgen/carver/{name}.json")
        carver = convert_above_bottom_anchors(carver)
        dump(out / f"worldgen/carver/{name}.json", carver)

    # Every placed feature that used a bottom-relative anchor keeps its old
    # absolute distribution (vanilla min Y -64 plus the old offset).
    for source in (vanilla / "minecraft/worldgen/placed_feature").glob("*.json"):
        feature = load(source)
        if "above_bottom" in json.dumps(feature):
            dump(out / "worldgen/placed_feature" / source.name, convert_above_bottom_anchors(feature))

    # A few configured features also use height-range block predicates with
    # bottom anchors. Make those absolute as well (notably basalt columns).
    for source in (vanilla / "minecraft/worldgen/feature").glob("*.json"):
        feature = load(source)
        if "above_bottom" in json.dumps(feature):
            dump(out / "worldgen/feature" / source.name, convert_above_bottom_anchors(feature))

    print(f"Generated Deep World worldgen overrides in {out}")


if __name__ == "__main__":
    main()
