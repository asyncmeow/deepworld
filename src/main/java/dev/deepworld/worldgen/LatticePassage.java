package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The passage from a hole to its lattice ({@link LatticeZones#forHole}): the zone sits well out from the hole,
 * so this cave passage joins them, coming out onto the unbroken beam that runs from the zone's near wall
 * through its middle.
 */
public final class LatticePassage implements AnchorSystem.Anchored {
	public static final String ID = "lattice_passage";

	@Override
	public String id() {
		return ID;
	}

	@Override
	public int depth() {
		return LatticeZones.HOLE_DEPTH;
	}

	@Override
	public int depthFor(net.minecraft.world.level.ChunkPos hole) {
		return LatticeZones.depth(hole);
	}

	@Override
	public int triggerAbove() {
		return 160;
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
		return near(state, hole) != null;
	}

	/** Where this hole's passage reaches its zone, or null if not placed. */
	public static BlockPos near(DeepWorldState state, ChunkPos hole) {
		for (long packed : state.anchorPlacements(ID)) {
			BlockPos pos = BlockPos.of(packed);
			if (Math.abs((pos.getX() >> 4) - hole.x()) <= 8 && Math.abs((pos.getZ() >> 4) - hole.z()) <= 8
				&& LatticeZones.forHole(hole).distance(pos.getX(), pos.getY(), pos.getZ()) < 1.3) {
				return pos;
			}
		}
		return null;
	}

	/** The chunks along the side out to the zone's far end, one chunk either side. */
	@Override
	public Collection<Long> footprint(ServerLevel overworld, ChunkPos hole) {
		Direction side = LatticeZones.holeSide(hole);
		List<Long> chunks = new ArrayList<>();
		int reach = (LatticeZones.HOLE_DISTANCE + 20) / 16 + 1;
		for (int along = 0; along <= reach; along++) {
			for (int across = -1; across <= 1; across++) {
				int cx = hole.x() + side.getStepX() * along + (side.getStepX() == 0 ? across : 0);
				int cz = hole.z() + side.getStepZ() * along + (side.getStepZ() == 0 ? across : 0);
				chunks.add(ChunkPos.pack(cx, cz));
			}
		}
		return chunks;
	}

	@Override
	public BlockPos place(ServerLevel overworld, ServerLevel shadow, ChunkPos hole, RandomSource random) {
		LatticeZones.Zone zone = LatticeZones.forHole(hole);
		Direction side = LatticeZones.holeSide(hole);
		// The first spot on the middle beam (its top is a block above the zone's middle height), out along the hole's line.
		BlockPos start = null;
		for (int distance = LatticeZones.HOLE_DISTANCE - zone.rx() - 4; distance <= LatticeZones.HOLE_DISTANCE && start == null; distance++) {
			BlockPos at = HoleWallTunnel.out(hole, side, distance, zone.cy() + 2);
			if (zone.distance(at.getX(), at.getY(), at.getZ()) < 1.0 && standable(shadow, at)) {
				start = at;
			}
		}
		if (start == null) {
			start = HoleWallTunnel.out(hole, side, LatticeZones.HOLE_DISTANCE - zone.rx() + 4, zone.cy() + 2);
		}
		BlockPos from = start;
		BoundingBox[] box = new BoundingBox[1];
		FillManager.runUntracked(() -> box[0] = HoleWallTunnel.carve(shadow, hole, side, from, from.getY()));
		FillManager.refill(overworld, box[0].minX() - 1, box[0].minY() - 1, box[0].minZ() - 1, box[0].maxX() + 1, box[0].maxY() + 1, box[0].maxZ() + 1);
		return start;
	}

	private static boolean standable(ServerLevel level, BlockPos pos) {
		return level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir()
			&& level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
	}
}
