package dev.deepworld.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.ArrayList;
import java.util.List;

/**
 * Keeps other worldgen out of the cave villages near one chunk being decorated. Features from later steps, and from
 * neighbouring chunks decorated later, would otherwise fill houses with dripstone, ice or rock. {@code WorldGenRegionMixin}
 * asks it before every write; only the village itself may write inside.
 */
public final class VillageGuard {
	/** What a region being decorated offers the village building in it. */
	public interface Region {
		void deepworld$buildVillage(Runnable build);
	}

	private record Kept(CaveGallery gallery, BoundingBox bounds, List<BoundingBox> houses) {
	}

	private final List<Kept> kept = new ArrayList<>(1);

	/** For writes from the chunk {@code centre}, which reach one chunk out. */
	public VillageGuard(ChunkPos centre) {
		CavernField field = CavernField.current();
		if (field == null) {
			return;
		}
		for (CavernField.Cavern cavern : field.cavernsIn(centre.getMinBlockX() - 16, -2032, centre.getMinBlockZ() - 16,
			centre.getMaxBlockX() + 16, -65, centre.getMaxBlockZ() + 16)) {
			if (cavern.gallery() != null) {
				this.kept.add(new Kept(cavern.gallery(),
					new BoundingBox(cavern.minX(), cavern.minY(), cavern.minZ(), cavern.maxX(), cavern.maxY(), cavern.maxZ()),
					GalleryVillage.houseBoxes(cavern.gallery())));
			}
		}
	}

	public boolean keepsOut(BlockPos pos) {
		for (int i = 0; i < this.kept.size(); i++) {
			Kept village = this.kept.get(i);
			if (!village.bounds.isInside(pos)) {
				continue;
			}
			for (BoundingBox house : village.houses) {
				if (house.isInside(pos)) {
					return true;
				}
			}
			// The cave and a skin of about two blocks, which holds the floor, the field's lamps and so on.
			if (village.gallery.distance(pos.getX(), pos.getY(), pos.getZ()) < 1.25) {
				return true;
			}
		}
		return false;
	}
}
