package dev.deepworld.worldgen;

import dev.deepworld.world.DeepWorldState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Which built place someone is in, for music that belongs to it ({@code dev.deepworld.audio}). */
public final class Places {
	/** Below and above the Last Village's middle (its floor): the caves' terraces and roof. */
	private static final int VILLAGE_DOWN = 16;
	private static final int VILLAGE_UP = 44;

	private Places() {
	}

	/** "last_village", "other_hole" or "". */
	public static String at(ServerLevel level, Vec3 pos) {
		if (level.dimension() != Level.OVERWORLD || pos.y >= -64) {
			return "";
		}
		DeepWorldState state = DeepWorldState.get(level);
		if (state.isLastVillagePlaced()) {
			BlockPos middle = BlockPos.of(state.lastVillagePos());
			if (Math.abs(pos.x - middle.getX()) <= TownShape.REACH && Math.abs(pos.z - middle.getZ()) <= TownShape.REACH
				&& pos.y >= middle.getY() - VILLAGE_DOWN && pos.y <= middle.getY() + VILLAGE_UP) {
				return LastVillage.ID;
			}
		}
		return OtherHole.isInside(level, pos) ? "other_hole" : "";
	}
}
