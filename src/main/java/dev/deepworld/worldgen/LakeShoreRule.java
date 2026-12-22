package dev.deepworld.worldgen;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;

import java.util.List;

/**
 * {@code deepworld:lake_shore}: rock around cavern lakes. Lava lakes sit in basalt and
 * blackstone with some magma, with a crust a few blocks up the walls; water lakes sit in
 * clay and gravel. Returns nothing elsewhere, so the rest of the sequence applies.
 */
public record LakeShoreRule(Identifier randomName) implements MaterialRule {
	public static final MapCodec<LakeShoreRule> CODEC = RecordCodecBuilder.mapCodec(
		i -> i.group(Identifier.CODEC.fieldOf("random_name").forGetter(LakeShoreRule::randomName)).apply(i, LakeShoreRule::new)
	);
	/** How far up the cavern wall above the lake the shore material reaches. */
	private static final int SHORE_HEIGHT = 3;
	/** Shore thickness into the wall, as a fraction of the radius past the shell. */
	private static final double SHORE_DEPTH = 0.12;

	private static final BlockState[] LAVA_SHELL = {
		Blocks.BASALT.defaultBlockState(), Blocks.BASALT.defaultBlockState(), Blocks.BLACKSTONE.defaultBlockState(),
		Blocks.SMOOTH_BASALT.defaultBlockState(), Blocks.MAGMA_BLOCK.defaultBlockState()
	};
	/** Exposed shore: magma rarer here, since it hurts to walk on. */
	private static final BlockState[] LAVA_SHORE = {
		Blocks.BASALT.defaultBlockState(), Blocks.BASALT.defaultBlockState(), Blocks.BLACKSTONE.defaultBlockState(),
		Blocks.BLACKSTONE.defaultBlockState(), Blocks.SMOOTH_BASALT.defaultBlockState(), Blocks.BASALT.defaultBlockState(),
		Blocks.BLACKSTONE.defaultBlockState(), Blocks.MAGMA_BLOCK.defaultBlockState()
	};
	private static final BlockState[] WATER_SHELL = {
		Blocks.CLAY.defaultBlockState(), Blocks.CLAY.defaultBlockState(), Blocks.GRAVEL.defaultBlockState(),
		Blocks.TUFF.defaultBlockState()
	};
	private static final BlockState[] WATER_SHORE = {
		Blocks.CLAY.defaultBlockState(), Blocks.GRAVEL.defaultBlockState()
	};

	@Override
	public MapCodec<LakeShoreRule> codec() {
		return CODEC;
	}

	@Override
	public RuleEvaluator compile(MaterialRuleContext context) {
		PositionalRandomFactory random = context.getOrCreateRandomFactory(this.randomName);
		return (x, y, z) -> {
			if (y >= -64) {
				return null;
			}
			CavernField field = CavernField.current();
			if (field == null) {
				return null;
			}
			List<CavernField.Cavern> flooded = CavernLakes.floodedNear(field, x, z);
			for (CavernField.Cavern cavern : flooded) {
				if (x < cavern.minX() || x > cavern.maxX() || y < cavern.minY() || y > cavern.maxY()
					|| z < cavern.minZ() || z > cavern.maxZ() || y > cavern.lakeLevel() + SHORE_HEIGHT) {
					continue;
				}
				double distance = field.distance(cavern, x, y, z);
				if (distance < 0.9 || distance >= 1.0 + cavern.shell() + SHORE_DEPTH) {
					continue;
				}
				boolean lava = cavern.fluid().is(Blocks.LAVA);
				BlockState[] palette = y <= cavern.lakeLevel()
					? (lava ? LAVA_SHELL : WATER_SHELL)
					: (lava ? LAVA_SHORE : WATER_SHORE);
				return palette[random.at(x, y, z).nextInt(palette.length)];
			}
			return null;
		};
	}
}
