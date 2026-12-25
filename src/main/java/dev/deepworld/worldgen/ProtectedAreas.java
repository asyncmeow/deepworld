package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Where Deep World's own structures are, for things that must leave them alone (the updraft charge): the hole's
 * villages, random cave villages, the special caverns (stopped time, low gravity, scale fields, shard fields, lattices and
 * mirrors), the hole's other caves, the first-hole mineshaft's room, the lift shaft, and the showcase with its tunnel. A hole's own chunk
 * is never protected: digging it is the point.
 */
public final class ProtectedAreas {
	/** How far each reaches from its recorded middle: {sideways, down, up}. */
	private static final Map<String, int[]> REACH = Map.ofEntries(
		Map.entry(HoleInfo.MINESHAFT_ID, new int[]{8, 5, 6}),
		Map.entry(UpdraftCave.ID, new int[]{17, 6, 10}),
		Map.entry(RootCave.ID, new int[]{22, 8, 14}),
		Map.entry(SnowCave.ID, new int[]{22, 8, 14}),
		Map.entry(CandleWarren.ID, new int[]{24, 8, 14}),
		Map.entry(OvergrowthCave.ID, new int[]{26, 10, 18}),
		Map.entry(SulfurCave.ID, new int[]{24, 9, 16}),
		Map.entry(SulfurCave.DEEP_ID, new int[]{24, 9, 16}),
		Map.entry("other_hole", new int[]{24, 16, 24}),
		Map.entry(HoleVillageAnchor.ID, new int[]{CaveGallery.REACH, CaveGallery.REACH_DOWN, CaveGallery.REACH_UP}));

	/** A special cavern's shape reaches 1.0 at its walls; this takes in some of the rock behind them. */
	private static final double CAVERN_EDGE = 1.2;

	private interface Shape {
		double distance(int x, int y, int z);
	}

	private ProtectedAreas() {
	}

	/** What has been built so far, at every hole. */
	static List<BoundingBox> placed(DeepWorldState state) {
		List<BoundingBox> boxes = new ArrayList<>();
		for (long packed : state.anchorPlacements(LiftShaft.ID)) {
			// Its saved place is the top station's floor.
			BlockPos top = BlockPos.of(packed);
			boxes.add(new BoundingBox(top.getX() - 11, LiftShaft.BOTTOM - 2, top.getZ() - 11, top.getX() + 11, top.getY() + 7, top.getZ() + 11));
			boxes.add(LiftWorkshops.around(top));
		}
		REACH.forEach((id, size) -> {
			for (long packed : state.anchorPlacements(id)) {
				boxes.add(box(BlockPos.of(packed), size));
			}
		});
		if (state.isLastVillagePlaced()) {
			boxes.add(box(BlockPos.of(state.lastVillagePos()), new int[]{LastVillage.REACH, 20, 50}));
		}
		return boxes;
	}

	/** A test for protected blocks, good within {@code reach} of the centre. */
	public static Predicate<BlockPos> around(ServerLevel level, BlockPos centre, int reach) {
		BoundingBox near = new BoundingBox(centre).inflatedBy(reach);
		DeepWorldState state = DeepWorldState.get(level.getServer().overworld());
		List<BoundingBox> boxes = new ArrayList<>();
		placed(state).forEach(box -> add(boxes, near, box));
		CavernField field = CavernField.current();
		if (field != null) {
			for (CavernField.Cavern cavern : field.cavernsIn(near.minX(), near.minY(), near.minZ(), near.maxX(), near.maxY(), near.maxZ(), false)) {
				if (CaveVillageStructure.hasVillage(cavern)) {
					add(boxes, near, new BoundingBox(cavern.minX(), cavern.minY(), cavern.minZ(), cavern.maxX(), cavern.maxY(), cavern.maxZ()));
				}
			}
		}
		List<Shape> caverns = specialCaverns(near);
		List<ChunkPos> holes = HoleRegistry.nearWithin(near.minX(), near.minZ(), near.maxX(), near.maxZ(), 0);
		boolean showcase = Showcase.overlaps(near.minX(), near.minY(), near.minZ(), near.maxX(), near.maxY(), near.maxZ());
		boolean tunnel = Showcase.overlapsTunnel(near.minX(), near.minY(), near.minZ(), near.maxX(), near.maxY(), near.maxZ());
		return pos -> {
			for (ChunkPos hole : holes) {
				if (pos.getX() >> 4 == hole.x() && pos.getZ() >> 4 == hole.z()) {
					return false;
				}
			}
			for (BoundingBox box : boxes) {
				if (box.isInside(pos)) {
					return true;
				}
			}
			for (Shape cavern : caverns) {
				if (cavern.distance(pos.getX(), pos.getY(), pos.getZ()) < CAVERN_EDGE) {
					return true;
				}
			}
			return showcase && Showcase.inside(pos.getX(), pos.getY(), pos.getZ())
				|| tunnel && Showcase.nearTunnel(pos.getX(), pos.getY(), pos.getZ(), 4);
		};
	}

	private static List<Shape> specialCaverns(BoundingBox near) {
		// Looked up a little wider, as the protected rock goes past the shapes' own edges.
		BoundingBox wide = near.inflatedBy(16);
		int x0 = wide.minX(), y0 = wide.minY(), z0 = wide.minZ(), x1 = wide.maxX(), y1 = wide.maxY(), z1 = wide.maxZ();
		List<Shape> shapes = new ArrayList<>();
		for (CavernZones zones : CavernZones.all()) {
			zones.near(x0, y0, z0, x1, y1, z1).forEach(zone -> shapes.add(zone::distance));
		}
		ShardZones.near(x0, y0, z0, x1, y1, z1).forEach(zone -> shapes.add(zone::distance));
		LatticeZones.near(x0, y0, z0, x1, y1, z1).forEach(zone -> shapes.add(zone::distance));
		MirrorZones.near(x0, y0, z0, x1, y1, z1).forEach(zone -> shapes.add(zone::distance));
		return shapes;
	}

	private static BoundingBox box(BlockPos centre, int[] size) {
		return new BoundingBox(centre.getX() - size[0], centre.getY() - size[1], centre.getZ() - size[0],
			centre.getX() + size[0], centre.getY() + size[2], centre.getZ() + size[0]);
	}

	private static void add(List<BoundingBox> boxes, BoundingBox near, BoundingBox box) {
		if (box.intersects(near)) {
			boxes.add(box);
		}
	}
}
