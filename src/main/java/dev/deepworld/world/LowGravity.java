package dev.deepworld.world;

import dev.deepworld.DeepWorld;
import dev.deepworld.worldgen.CavernZones;
import dev.deepworld.worldgen.HoleRegistry;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.server.level.ServerLevel;

/**
 * Low gravity in the low-gravity caverns ({@link CavernZones#LOW_GRAVITY}): players inside get gravity at a fifth
 * (a jump goes about five blocks up) and fall damage at a quarter. Both are attribute modifiers, which vanilla
 * clients get and use for their own movement, so it works without a client mod. Leaving doesn't take them off at
 * once: they stay until the player stands on something or is in water, so nobody drops back to full gravity in
 * mid-air with a long fall built up. Transient modifiers, so nothing is saved (a player who logs in inside a cavern
 * gets them again on the next check).
 */
public final class LowGravity {
	private static final Identifier ID = DeepWorld.id("low_gravity");
	private static final AttributeModifier GRAVITY = new AttributeModifier(ID, -0.8, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
	private static final AttributeModifier FALL_DAMAGE = new AttributeModifier(ID, -0.75, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
	private static final int INTERVAL = 4;

	private LowGravity() {
	}

	public static void tick(ServerLevel overworld) {
		if (overworld.getGameTime() % INTERVAL != 0L) {
			return;
		}
		// Everyone, not only the overworld's players: whoever leaves it inside a cavern (a portal) would keep it on.
		for (ServerPlayer player : overworld.getServer().getPlayerList().getPlayers()) {
			boolean away = player.level() != overworld;
			AttributeInstance gravity = player.getAttribute(Attributes.GRAVITY);
			AttributeInstance fall = player.getAttribute(Attributes.FALL_DAMAGE_MULTIPLIER);
			if (gravity == null || fall == null) {
				continue;
			}
			boolean has = gravity.hasModifier(ID);
			int x = player.getBlockX();
			int z = player.getBlockZ();
			// Not in a hole's shaft: a cavern placed for one hole can reach another hole dug nearby, and
			// falling down a shaft shouldn't turn floaty above the cavern.
			boolean inside = !away && !player.isSpectator() && player.getBlockY() < -64
				&& HoleRegistry.nearWithin(x, z, x, z, 2).isEmpty()
				&& CavernZones.LOW_GRAVITY.at(x, player.getBlockY(), z) != null;
			if (inside && !has) {
				gravity.addTransientModifier(GRAVITY);
				fall.addOrUpdateTransientModifier(FALL_DAMAGE);
			} else if (!inside && has && (away || player.onGround() || player.isInWater() || player.isSpectator() || player.getAbilities().flying)) {
				gravity.removeModifier(ID);
				fall.removeModifier(ID);
			}
		}
	}

	/** Whether a player has low gravity on (for tests). */
	public static boolean on(ServerPlayer player) {
		AttributeInstance gravity = player.getAttribute(Attributes.GRAVITY);
		return gravity != null && gravity.hasModifier(ID);
	}
}
