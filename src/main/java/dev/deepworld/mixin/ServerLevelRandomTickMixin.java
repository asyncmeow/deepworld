package dev.deepworld.mixin;

import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Random ticks in the deep world (below the band) only run in sections within
 * {@link #VERTICAL_SECTIONS} sections of a player's height. Vanilla random-ticks every section
 * of every chunk in simulation distance, and a column here is 127 sections tall; once large
 * open areas like a showcase are copied in, most of those sections hold something that ticks
 * (lava, dripstone, vines, crops), far above or below anyone who could see it happen.
 *
 * <p>Vanilla checks each section's {@code isRandomlyTicking()} exactly once, in index order,
 * so the section index is counted alongside.
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelRandomTickMixin {
	@Unique
	private static final int VERTICAL_SECTIONS = 6;
	@Unique
	private static final int DEEP_TOP_SECTION = -5;

	@Unique
	private LevelChunk deepworld$tickingChunk;
	@Unique
	private int deepworld$sectionIndex;
	@Unique
	private long deepworld$playersTick = Long.MIN_VALUE;
	@Unique
	private int[] deepworld$playerSections = new int[0];

	@Inject(method = "tickChunk", at = @At("HEAD"))
	private void deepworld$startChunk(LevelChunk chunk, int tickSpeed, CallbackInfo ci) {
		this.deepworld$tickingChunk = chunk;
		this.deepworld$sectionIndex = 0;
		ServerLevel self = (ServerLevel) (Object) this;
		long now = self.getGameTime();
		if (now != this.deepworld$playersTick) {
			this.deepworld$playersTick = now;
			var players = self.players();
			int[] sections = new int[players.size()];
			for (int i = 0; i < sections.length; i++) {
				ServerPlayer player = players.get(i);
				sections[i] = SectionPos.blockToSectionCoord(player.getBlockY());
			}
			this.deepworld$playerSections = sections;
		}
	}

	@Redirect(method = "tickChunk", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;isRandomlyTicking()Z"))
	private boolean deepworld$nearPlayersOnly(LevelChunkSection section) {
		int index = this.deepworld$sectionIndex++;
		if (!section.isRandomlyTicking()) {
			return false;
		}
		LevelChunk chunk = this.deepworld$tickingChunk;
		ServerLevel self = (ServerLevel) (Object) this;
		if (chunk == null || !dev.deepworld.world.DeepTicks.cullDeep || self.dimension() != Level.OVERWORLD) {
			return true;
		}
		int sectionY = chunk.getSectionYFromSectionIndex(index);
		if (sectionY > DEEP_TOP_SECTION) {
			return true;
		}
		for (int playerSection : this.deepworld$playerSections) {
			if (Math.abs(playerSection - sectionY) <= VERTICAL_SECTIONS) {
				return true;
			}
		}
		return false;
	}
}
