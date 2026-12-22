package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * The passage from a hole to its mirror zone ({@link MirrorZones#forHole}): the hole guard keeps the
 * rock near a hole solid, so the zone sits beside the hole and this cave passage joins them. It runs
 * out along the zone's plane to the nearest open ground in the zone, so you arrive on the line the
 * caves are mirrored across.
 */
public final class MirrorPassage implements AnchorSystem.Anchored {
	public static final String ID = "mirror_passage";

	@Override
	public String id() {
		return ID;
	}

	@Override
	public int depth() {
		return MirrorZones.HOLE_DEPTH;
	}

	@Override
	public int depthFor(net.minecraft.world.level.ChunkPos hole) {
		return MirrorZones.depth(hole);
	}

	@Override
	public int triggerAbove() {
		return 120;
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
				&& MirrorZones.forHole(hole).distance(pos.getX(), pos.getY(), pos.getZ()) < 1.2) {
				return pos;
			}
		}
		return null;
	}

	/** The chunks along the side out to the zone's far end, one chunk either side. */
	@Override
	public Collection<Long> footprint(ServerLevel overworld, ChunkPos hole) {
		Direction side = MirrorZones.holeSide(hole);
		List<Long> chunks = new ArrayList<>();
		int reach = (MirrorZones.HOLE_DISTANCE + 64) / 16 + 1;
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
		MirrorZones.Zone zone = MirrorZones.forHole(hole);
		Direction side = MirrorZones.holeSide(hole);
		// The nearest standable spot inside the zone, on its plane (the hole's middle line).
		BlockPos start = null;
		for (int distance = MirrorZones.HOLE_DISTANCE - 40; distance <= MirrorZones.HOLE_DISTANCE + 20 && start == null; distance++) {
			for (int dy = 0; dy <= 16 && start == null; dy++) {
				for (int sign : new int[] {-1, 1}) {
					BlockPos at = HoleWallTunnel.out(hole, side, distance, zone.cy() + dy * sign);
					if (zone.distance(at.getX(), at.getY(), at.getZ()) < 0.85 && standable(shadow, at)) {
						start = at;
						break;
					}
				}
			}
		}
		if (start == null) {
			// Solid all the way: end the passage in the zone's middle anyway.
			start = HoleWallTunnel.out(hole, side, MirrorZones.HOLE_DISTANCE - 20, zone.cy());
		}
		BlockPos from = start;
		BoundingBox[] box = new BoundingBox[1];
		FillManager.runUntracked(() -> box[0] = HoleWallTunnel.carve(shadow, hole, side, from, from.getY()));
		// The passage winds about the plane, so inside the zone it would break the reflection: mirror it too.
		BoundingBox mirrored = reflectPassage(shadow, zone, box[0]);
		FillManager.refill(overworld, mirrored.minX() - 1, mirrored.minY() - 1, mirrored.minZ() - 1, mirrored.maxX() + 1, mirrored.maxY() + 1, mirrored.maxZ() + 1);
		return start;
	}

	/**
	 * Copies the source side of the zone onto the other side, over the passage's box and its reflection, wherever the
	 * zone is mostly mirrored ({@link MirrorZones#MIRRORED}): the passage then looks mirrored like the rest. Returns the
	 * box that may have changed.
	 */
	private static BoundingBox reflectPassage(ServerLevel shadow, MirrorZones.Zone zone, BoundingBox passage) {
		int plane = zone.plane();
		BoundingBox both;
		if (zone.normalX()) {
			both = new BoundingBox(Math.min(passage.minX(), 2 * plane - passage.maxX()), passage.minY() - 1, passage.minZ(),
				Math.max(passage.maxX(), 2 * plane - passage.minX()), passage.maxY() + 1, passage.maxZ());
		} else {
			both = new BoundingBox(passage.minX(), passage.minY() - 1, Math.min(passage.minZ(), 2 * plane - passage.maxZ()),
				passage.maxX(), passage.maxY() + 1, Math.max(passage.maxZ(), 2 * plane - passage.minZ()));
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockPos.MutableBlockPos source = new BlockPos.MutableBlockPos();
		int[] changed = {0};
		FillManager.runUntracked(() -> {
			// First the passage's open space on the copied-over side is opened on the source side too, so the
			// reflection keeps the whole passage open rather than filling the bits that wandered across.
			for (int x = passage.minX(); x <= passage.maxX(); x++) {
				for (int z = passage.minZ(); z <= passage.maxZ(); z++) {
					int offset = (zone.normalX() ? x : z) - plane;
					if (offset * zone.sourceSign() >= 0) {
						continue;
					}
					for (int y = passage.minY(); y <= passage.maxY(); y++) {
						if (zone.distance(x, y, z) >= MirrorZones.MIRRORED || !shadow.getBlockState(pos.set(x, y, z)).isAir()) {
							continue;
						}
						if (zone.normalX()) {
							source.set(2 * plane - x, y, z);
						} else {
							source.set(x, y, 2 * plane - z);
						}
						if (!shadow.getBlockState(source).isAir()) {
							shadow.setBlock(source, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
						}
					}
				}
			}
			for (int x = both.minX(); x <= both.maxX(); x++) {
				for (int z = both.minZ(); z <= both.maxZ(); z++) {
					int offset = (zone.normalX() ? x : z) - plane;
					if (offset * zone.sourceSign() >= 0) {
						continue;
					}
					for (int y = both.minY(); y <= both.maxY(); y++) {
						if (zone.distance(x, y, z) >= MirrorZones.MIRRORED) {
							continue;
						}
						pos.set(x, y, z);
						if (zone.normalX()) {
							source.set(2 * plane - x, y, z);
						} else {
							source.set(x, y, 2 * plane - z);
						}
						BlockState from = shadow.getBlockState(source);
						BlockState mirrored = from.mirror(zone.normalX() ? net.minecraft.world.level.block.Mirror.FRONT_BACK : net.minecraft.world.level.block.Mirror.LEFT_RIGHT);
						if (shadow.getBlockState(pos) != mirrored) {
							shadow.setBlock(pos, mirrored, 2);
							changed[0]++;
						}
					}
				}
			}
		});
		dev.deepworld.DeepWorld.LOGGER.info("Deep World: mirrored {} blocks of the mirror passage", changed[0]);
		return both;
	}

	private static boolean standable(ServerLevel level, BlockPos pos) {
		return level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir()
			&& level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
	}
}
