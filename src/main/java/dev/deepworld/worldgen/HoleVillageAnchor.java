package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * A cave village beside every hole, around Y -500: a {@link GalleryVillage} dug into the shadow, its gallery running away from
 * the hole, joined by a winding passage at its near end to an opening in the hole wall. Random cave villages still
 * generate as well; those keep away from holes, so without this a hole never passes one.
 */
public final class HoleVillageAnchor implements AnchorSystem.Anchored {
	public static final String ID = "hole_village";
	private static final int DEPTH = -500;
	/** The gallery's middle, out from the hole's: its near mouth ends just behind the hole's wall. */
	private static final int DISTANCE = 55;

	@Override
	public String id() {
		return ID;
	}

	@Override
	public int depth() {
		return DEPTH;
	}

	@Override
	public int triggerAbove() {
		// Well before the fill can reach it, even for a player falling down the hole.
		return 400;
	}

	@Override
	public boolean requiresHole() {
		return true;
	}

	@Override
	public boolean isPlaced(DeepWorldState state) {
		return false;
	}

	@Override
	public boolean isPlacedFor(DeepWorldState state, ChunkPos hole) {
		for (long packed : state.anchorPlacements(ID)) {
			BlockPos pos = BlockPos.of(packed);
			if (Math.abs((pos.getX() >> 4) - hole.x()) <= 8 && Math.abs((pos.getZ() >> 4) - hole.z()) <= 8) {
				return true;
			}
		}
		return false;
	}

	@Override
	public BlockPos place(ServerLevel overworld, ServerLevel shadow, ChunkPos hole, RandomSource random) {
		int cy = DEPTH + random.nextInt(21) - 10;
		// Sides facing away from the showcase first, so the village stays in rock.
		Showcase showcase = Showcase.of(hole);
		double awayX = hole.getMiddleBlockX() - showcase.centreX();
		double awayZ = hole.getMiddleBlockZ() - showcase.centreZ();
		java.util.List<Direction> sides = new java.util.ArrayList<>(java.util.List.of(HoleWallTunnel.SIDES));
		sides.sort(java.util.Comparator.comparingDouble(candidate -> -(candidate.getStepX() * awayX + candidate.getStepZ() * awayZ)));
		// A side whose space isn't copied into the overworld yet if there is one; otherwise the
		// first, and the copied part is copied again afterwards (players' changes are kept).
		Direction chosen = null;
		for (Direction side : sides) {
			int[] box = box(hole, side, cy);
			if (!AnchorSystem.anyFilled(overworld, box[0], box[1], box[2], box[3], box[4], box[5])) {
				chosen = side;
				break;
			}
		}
		boolean refill = chosen == null;
		Direction side = refill ? sides.getFirst() : chosen;
		CaveGallery gallery = gallery(hole, side, cy, overworld.getSeed());
		FillManager.runUntracked(() -> build(shadow, gallery, hole, side));
		// Always: copies of this area may already be on their way from before the village existed.
		{
			int[] box = box(hole, side, cy);
			FillManager.refill(overworld, box[0], box[1], box[2], box[3], box[4], box[5]);
		}
		return new BlockPos(gallery.cx, gallery.cy, gallery.cz);
	}

	/** The village's cave, running straight out from the hole's side. */
	private static CaveGallery gallery(ChunkPos hole, Direction side, int cy, long worldSeed) {
		BlockPos centre = HoleWallTunnel.out(hole, side, DISTANCE, cy);
		return new CaveGallery(centre.getX(), centre.getY(), centre.getZ(), side, Hashing.hash(worldSeed, centre.getX(), centre.getY(), centre.getZ()));
	}

	/** Everything the village and its passage can touch: {minX, minY, minZ, maxX, maxY, maxZ}. */
	private static int[] box(ChunkPos hole, Direction side, int cy) {
		CavernField.Cavern cavern = gallery(hole, side, cy, 0L).cavern();
		BlockPos near = HoleWallTunnel.out(hole, side, 8, cy);
		return new int[]{
			Math.min(cavern.minX(), near.getX() - 3), cavern.minY(), Math.min(cavern.minZ(), near.getZ() - 3),
			Math.max(cavern.maxX(), near.getX() + 3), cavern.maxY(), Math.max(cavern.maxZ(), near.getZ() + 3)
		};
	}

	private static void build(ServerLevel shadow, CaveGallery gallery, ChunkPos hole, Direction side) {
		CavernField.Cavern cavern = gallery.cavern();
		GalleryVillage village = new GalleryVillage(shadow,
			new BoundingBox(cavern.minX(), cavern.minY(), cavern.minZ(), cavern.maxX(), cavern.maxY(), cavern.maxZ()), gallery, true);
		village.build();
		// The passage joins the gallery's near end, which is on the hole's middle line.
		BlockPos end = gallery.at(-CaveGallery.HALF, 0, 0);
		BlockPos start = end.atY(gallery.floor(end.getX(), end.getZ()));
		HoleWallTunnel.carve(shadow, hole, side, start, start.getY());
		dev.deepworld.DeepWorld.LOGGER.info("Deep World: hole village passage from {}", start);
	}
}
