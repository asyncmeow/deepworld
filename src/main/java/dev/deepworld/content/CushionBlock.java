package dev.deepworld.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Updraft cushion: nothing takes fall damage landing on it, and landing from more than
 * {@link #BURST_FALL} blocks lets out a burst of wind that pushes you back up a little.
 */
public final class CushionBlock extends DisplayedBlock {
	private static final double BURST_FALL = 4.0;

	public CushionBlock(Properties properties, BlockState standIn) {
		super(properties, standIn);
	}

	@Override
	public void fallOn(Level level, BlockState state, BlockPos pos, Entity entity, double fallDistance) {
		// No super call: that's what deals the fall damage.
		if (fallDistance > BURST_FALL && level instanceof ServerLevel server) {
			double up = Math.min(1.1, 0.4 + fallDistance * 0.025);
			Vec3 motion = Updraft.motion(entity);
			Updraft.push(entity, new Vec3(motion.x * 0.5, up, motion.z * 0.5));
			server.sendParticles(ParticleTypes.GUST_EMITTER_SMALL, pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 1, 0, 0, 0, 0);
			server.sendParticles(ParticleTypes.CLOUD, pos.getX() + 0.5, pos.getY() + 1.05, pos.getZ() + 0.5, 12, 0.6, 0.05, 0.6, 0.05);
			server.playSound(null, pos, SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.BLOCKS, 0.8F, 1.2F);
		}
		entity.resetFallDistance();
	}

	@Override
	public void bounceOn(Level level, BlockState state, BlockPos pos, Entity entity, double fallDistance) {
		// Keep the burst's push (the default stops vertical movement on landing).
		if (entity.getDeltaMovement().y <= 0.0) {
			super.bounceOn(level, state, pos, entity, fallDistance);
		}
	}
}
