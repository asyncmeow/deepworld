package dev.deepworld.world;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** Shared vertical rules for systems that vanilla assumes have a shallow bottom. */
public final class DeepWorldRules {
	public static final int BAND_TOP = -60;
	public static final int BAND_BOTTOM = -64;

	private DeepWorldRules() {
	}

	/** Natural spawning keeps its vanilla range until deep spawning is added. */
	public static int naturalSpawnMinY() {
		return BAND_BOTTOM;
	}

	/** Portal and random-teleport searches may not reach through the seal. */
	public static int interactionMinY(Level level) {
		if (level.dimension() != Level.OVERWORLD) {
			return level.getMinY();
		}

		boolean revealed = level instanceof ServerLevel serverLevel && DeepWorldState.get(serverLevel).isRevealed();
		return revealed ? Math.max(level.getMinY(), BAND_BOTTOM) : BAND_TOP;
	}
}
