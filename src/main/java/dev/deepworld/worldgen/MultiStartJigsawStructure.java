package dev.deepworld.worldgen;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import net.minecraft.world.level.levelgen.structure.pools.DimensionPadding;
import net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.pools.alias.PoolAliasLookup;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;

import java.util.Optional;

/** A structure that places several jigsaw starts down a single column. */
public final class MultiStartJigsawStructure extends Structure {
	public static final MapCodec<MultiStartJigsawStructure> CODEC = RecordCodecBuilder.mapCodec(
		i -> i.group(
			settingsCodec(i),
			StructureTemplatePool.CODEC.fieldOf("start_pool").forGetter(MultiStartJigsawStructure::startPool),
			Codec.intRange(1, 8).fieldOf("starts").forGetter(MultiStartJigsawStructure::starts),
			Codec.intRange(4, 256).fieldOf("spacing").forGetter(MultiStartJigsawStructure::spacing),
			HeightProvider.CODEC.fieldOf("start_height").forGetter(MultiStartJigsawStructure::startHeight)
		).apply(i, MultiStartJigsawStructure::new)
	);

	private final Holder<StructureTemplatePool> startPool;
	private final int starts;
	private final int spacing;
	private final HeightProvider startHeight;

	public MultiStartJigsawStructure(
		StructureSettings settings,
		Holder<StructureTemplatePool> startPool,
		int starts,
		int spacing,
		HeightProvider startHeight
	) {
		super(settings);
		this.startPool = startPool;
		this.starts = starts;
		this.spacing = spacing;
		this.startHeight = startHeight;
	}

	public Holder<StructureTemplatePool> startPool() {
		return this.startPool;
	}

	public int starts() {
		return this.starts;
	}

	public int spacing() {
		return this.spacing;
	}

	public HeightProvider startHeight() {
		return this.startHeight;
	}

	@Override
	public Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
		ChunkPos chunkPos = context.chunkPos();
		int baseY = this.startHeight.sample(context.random(), VerticalAnchor.Context.from(context.chunkGenerator(), context.heightAccessor()));
		BlockPos base = new BlockPos(chunkPos.getMinBlockX(), baseY, chunkPos.getMinBlockZ());
		StructurePiecesBuilder combined = new StructurePiecesBuilder();

		for (int i = 0; i < this.starts; i++) {
			int y = baseY - i * this.spacing;
			if (y < context.heightAccessor().getMinY()) {
				break;
			}
			BlockPos start = new BlockPos(base.getX(), y, base.getZ());
			Optional<GenerationStub> stub = JigsawPlacement.addPieces(
				context,
				this.startPool,
				Optional.empty(),
				1,
				start,
				false,
				Optional.empty(),
				new JigsawStructure.MaxDistance(80),
				PoolAliasLookup.EMPTY,
				DimensionPadding.ZERO,
				LiquidSettings.APPLY_WATERLOGGING
			);
			if (stub.isPresent()) {
				PiecesContainer pieces = stub.get().getPiecesBuilder().build();
				if (pieces != null) {
					pieces.pieces().forEach(combined::addPiece);
				}
			}
		}

		return combined.isEmpty() ? Optional.empty() : Optional.of(new GenerationStub(base, Either.right(combined)));
	}

	@Override
	public StructureType<?> type() {
		return DeepStructureTypes.MULTI_START;
	}
}
