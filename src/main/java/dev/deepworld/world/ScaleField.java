package dev.deepworld.world;

import dev.deepworld.DeepWorld;
import dev.deepworld.worldgen.CavernZones;
import dev.deepworld.worldgen.HoleRegistry;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;

import java.util.HashSet;
import java.util.Set;

/**
 * The scale fields ({@link CavernZones#SCALE_FIELDS}): players and mobs inside shrink the further in they are, from full
 * size at the zone's edge to a fifth of it around the middle (where the mounds' half-block passages are). A scale
 * attribute modifier, which vanilla clients get and use (camera, hitbox, movement), so no client mod. It changes a
 * little at a time, so shrinking and growing are gradual; growing back waits until there's room for the bigger
 * hitbox, so nobody gets stuck in a ceiling on the way out of a mound. Saved with the entity, so a player who logs
 * out small inside a mound is still small when they log back in.
 */
public final class ScaleField {
	private static final Identifier ID = DeepWorld.id("scale_field");
	public static final double MIN = 0.2;
	/** Distance across the floor (ScaleFieldsFeature.across) where shrinking starts and where it reaches {@link #MIN}; the floor meets the wall at about 0.83, and the skeleton cavern next door opens at about 0.76, where everyone is full size. */
	private static final double OUTER = 0.74;
	private static final double INNER = 0.3;
	/** Most the scale changes per update (players every 4 ticks, mobs every 20). */
	private static final double STEP = 0.04;
	private static final double MOB_STEP = 0.2;

	/** Loaded mobs that aren't full size: looked at until they are, so none stays small outside the fields. */
	private static final Set<Mob> SMALL = new HashSet<>();

	private ScaleField() {
	}

	/** A mob saved while it was small. */
	public static void onLoad(Entity entity) {
		if (entity instanceof Mob mob && scaleOf(mob) < 1.0) {
			SMALL.add(mob);
		}
	}

	public static void reset() {
		SMALL.clear();
	}

	/** The scale for a position: 1 outside the scale fields. */
	public static double target(int x, int y, int z) {
		// Above the highest a hole can put its scale fields (HoleLayout shuffles them per hole), with room for the roof.
		if (y > dev.deepworld.worldgen.HoleLayout.highest("scale_fields") + 60 || !HoleRegistry.nearWithin(x, z, x, z, 2).isEmpty()) {
			return 1.0;
		}
		CavernZones.Zone zone = CavernZones.SCALE_FIELDS.at(x, y, z);
		if (zone == null) {
			return 1.0;
		}
		// By distance across the floor from the middle, not the zone's own (which is never small down on the floor).
		double t = Math.clamp((dev.deepworld.worldgen.ScaleFieldsFeature.across(zone, x, z) - INNER) / (OUTER - INNER), 0.0, 1.0);
		t = t * t * (3.0 - 2.0 * t);
		return MIN + (1.0 - MIN) * t;
	}

	public static void tick(ServerLevel overworld) {
		long time = overworld.getGameTime();
		if (time % 4L != 0L) {
			return;
		}
		boolean mobs = time % 20L == 0L;
		// Each mob once, however many players are near it, and those still small after the players have gone.
		Set<Mob> near = mobs ? new HashSet<>(SMALL) : Set.of();
		// Everyone, not only the overworld's players: whoever leaves it small (a portal) grows back there.
		for (ServerPlayer player : overworld.getServer().getPlayerList().getPlayers()) {
			boolean away = player.level() != overworld;
			double want = away || player.isSpectator() ? 1.0 : target(player.getBlockX(), player.getBlockY(), player.getBlockZ());
			boolean scaled = update(player, want, STEP);
			if (mobs && !away && (scaled || want < 1.0)) {
				near.addAll(overworld.getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(48.0)));
			}
		}
		for (Mob mob : near) {
			// Unloaded ones come back through onLoad.
			boolean small = !mob.isRemoved()
				&& update(mob, mob.level() != overworld ? 1.0 : target(mob.getBlockX(), mob.getBlockY(), mob.getBlockZ()), MOB_STEP);
			if (small) {
				SMALL.add(mob);
			} else {
				SMALL.remove(mob);
			}
		}
	}

	/** Moves an entity's scale toward {@code want}. Returns true if it's scaled at all (before or after). */
	private static boolean update(LivingEntity entity, double want, double step) {
		AttributeInstance scale = entity.getAttribute(Attributes.SCALE);
		if (scale == null) {
			return false;
		}
		AttributeModifier modifier = scale.getModifier(ID);
		double current = 1.0 + (modifier == null ? 0.0 : modifier.amount());
		if (Math.abs(current - want) < 1e-3) {
			return modifier != null;
		}
		double next;
		if (want < current) {
			// Stuck in something already (logged in small, say): no waiting.
			boolean stuck = !entity.level().noCollision(entity, entity.getBoundingBox().deflate(1e-3));
			next = stuck ? want : Math.max(want, current - step);
		} else {
			next = Math.min(want, current + step);
			EntityDimensions bigger = entity.getDimensions(entity.getPose()).scale((float) (next / current));
			AABB box = bigger.makeBoundingBox(entity.position()).deflate(1e-3);
			if (!entity.level().noCollision(entity, box)) {
				return true;
			}
		}
		scale.removeModifier(ID);
		if (Math.abs(next - 1.0) > 1e-3) {
			scale.addPermanentModifier(new AttributeModifier(ID, next - 1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
			return true;
		}
		return modifier != null;
	}

	/** An entity's scale from the fields (1 if none), for tests. */
	public static double scaleOf(LivingEntity entity) {
		AttributeInstance scale = entity.getAttribute(Attributes.SCALE);
		AttributeModifier modifier = scale == null ? null : scale.getModifier(ID);
		return 1.0 + (modifier == null ? 0.0 : modifier.amount());
	}
}
