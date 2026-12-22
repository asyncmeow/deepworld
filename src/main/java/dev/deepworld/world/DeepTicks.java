package dev.deepworld.world;

/** Settings for ServerLevelRandomTickMixin (toggled with /deepworld debug randomticks, for comparisons). */
public final class DeepTicks {
	/** Random ticks below the band only near players' heights. */
	public static volatile boolean cullDeep = true;

	private DeepTicks() {
	}
}
