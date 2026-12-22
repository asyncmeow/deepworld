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
 * The passage from a hole to its cavern of one {@link CavernZones} kind: the cavern sits well out from the hole
 * (the hole guard keeps the rock near a hole solid), so this cave passage joins them, coming out on the cavern's
 * floor at its near edge. Id: the kind's name plus {@code _passage}.
 */
public final class CavernPassage implements AnchorSystem.Anchored {
	public static final CavernPassage LOW_GRAVITY = new CavernPassage(CavernZones.LOW_GRAVITY);
	public static final CavernPassage STOPPED_TIME = new CavernPassage(CavernZones.STOPPED_TIME);
	public static final CavernPassage SCALE_FIELDS = new CavernPassage(CavernZones.SCALE_FIELDS);

	private final CavernZones zones;
	private final String id;

	private CavernPassage(CavernZones zones) {
		this.zones = zones;
		this.id = zones.name + "_passage";
	}

	public CavernZones zones() {
		return this.zones;
	}

	@Override
	public String id() {
		return this.id;
	}

	@Override
	public int depth() {
		return this.zones.holeDepth;
	}

	@Override
	public int depthFor(net.minecraft.world.level.ChunkPos hole) {
		return this.zones.depth(hole);
	}

	@Override
	public int triggerAbove() {
		return 150;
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
		return this.near(state, hole) != null;
	}

	/** Where this hole's passage reaches its cavern, or null if not placed. */
	public BlockPos near(DeepWorldState state, ChunkPos hole) {
		for (long packed : state.anchorPlacements(this.id)) {
			BlockPos pos = BlockPos.of(packed);
			if (Math.abs((pos.getX() >> 4) - hole.x()) <= 12 && Math.abs((pos.getZ() >> 4) - hole.z()) <= 12
				&& this.zones.forHole(hole).distance(pos.getX(), pos.getY(), pos.getZ()) < 1.3) {
				return pos;
			}
		}
		return null;
	}

	/** The chunks along the side out to the cavern's near half, one chunk either side. */
	@Override
	public Collection<Long> footprint(ServerLevel overworld, ChunkPos hole) {
		Direction side = this.zones.holeSide(hole);
		List<Long> chunks = new ArrayList<>();
		int reach = this.zones.holeDistance / 16 + 1;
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
		CavernZones.Zone zone = this.zones.forHole(hole);
		Direction side = this.zones.holeSide(hole);
		int distanceTo = this.zones.holeDistance;
		// The nearest standable spot on the cavern's floor, out along the hole's middle line.
		BlockPos start = null;
		for (int distance = distanceTo - zone.rx() + 2; distance <= distanceTo && start == null; distance++) {
			for (int y = zone.cy() - zone.down() - 4; y <= zone.cy() + 8 && start == null; y++) {
				BlockPos at = HoleWallTunnel.out(hole, side, distance, y);
				if (zone.distance(at.getX(), at.getY(), at.getZ()) < 0.97 && standable(shadow, at)) {
					start = at;
				}
			}
		}
		if (start == null) {
			start = HoleWallTunnel.out(hole, side, distanceTo - zone.rx() + 8, zone.cy() - zone.down() + 2);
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
