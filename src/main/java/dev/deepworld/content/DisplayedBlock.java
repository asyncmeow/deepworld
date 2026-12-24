package dev.deepworld.content;

import eu.pb4.polymer.core.api.block.PolymerBlock;
import eu.pb4.polymer.resourcepack.api.PolymerResourcePackUtils;
import eu.pb4.polymer.virtualentity.api.BlockWithElementHolder;
import eu.pb4.polymer.virtualentity.api.ElementHolder;
import eu.pb4.polymer.virtualentity.api.elements.ItemDisplayElement;
import eu.pb4.polymer.virtualentity.impl.HolderAttachmentHolder;
import net.fabricmc.fabric.api.networking.v1.context.PacketContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Brightness;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3f;

import java.util.function.Consumer;

/**
 * A custom full block shown to every client as a vanilla block (its stand-in: that block's
 * look, sounds, break particles and mining all work as normal on the client), with an item
 * display drawing the real block's model over it for players with the pack. Unlike carrier
 * block states, this takes no states from any vanilla block, so there's no limit on how many.
 * The display is a touch larger than the block so it covers the stand-in, and its brightness
 * follows the light around the block (inside a solid block, the light would be zero).
 */
public class DisplayedBlock extends Block implements PolymerBlock, BlockWithElementHolder {
	private static final float SCALE = 1.002F;
	private final BlockState standIn;

	public DisplayedBlock(Properties properties, BlockState standIn) {
		super(properties);
		this.standIn = standIn;
	}

	@Override
	public BlockState getPolymerBlockState(BlockState state, PacketContext context) {
		return this.standIn;
	}

	@Override
	public ElementHolder createElementHolder(ServerLevel level, BlockPos pos, BlockState state) {
		ElementHolder holder = new ElementHolder() {
			@Override
			public boolean startWatching(ServerGamePacketListenerImpl player) {
				// Only players with the pack: the others see the stand-in block alone.
				return PolymerResourcePackUtils.hasMainPack(player) && super.startWatching(player);
			}

			@Override
			protected void onTick() {
				tickDisplay(this, level, pos);
				DisplayedBlock.this.tickNear(level, pos);
			}
		};
		ItemDisplayElement display = new ItemDisplayElement(new ItemStack(this.asItem()));
		display.setItemDisplayContext(ItemDisplayContext.NONE);
		display.setScale(new Vector3f(SCALE));
		display.setDisplayWidth(1.0F);
		display.setDisplayHeight(1.0F);
		display.setViewRange(this.viewRange());
		display.setBrightness(light(level, pos));
		holder.addElement(display);
		return holder;
	}

	/** Gives {@code out} the packets that spawn every block display {@code player} is being shown, for a recorder's snapshot. */
	public static void resendDisplays(ServerPlayer player, Consumer<Packet<?>> out) {
		ServerLevel level = player.level();
		player.getChunkTrackingView().forEach(at -> {
			if (level.getChunkSource().getChunkNow(at.x(), at.z()) instanceof HolderAttachmentHolder chunk) {
				for (var attachment : chunk.polymerVE$getHolders()) {
					if (attachment.holder().getWatchingPlayers().contains(player.connection)) {
						attachment.holder().getElements().forEach(element -> element.startWatching(player, out::accept));
					}
				}
			}
		});
	}

	/** Every tick, for each of these in a loaded chunk. */
	protected void tickNear(ServerLevel level, BlockPos pos) {
	}

	/** How far off the display is drawn, in 64 blocks (at the usual entity distance). */
	protected float viewRange() {
		return 1.0F;
	}

	/** Ticked by Polymer, so the brightness can follow the light. */
	@Override
	public boolean tickElementHolder(ServerLevel level, BlockPos pos, BlockState state) {
		return true;
	}

	/** Keeps the display's brightness in step with the light round the block, checked once a second. */
	static void tickDisplay(ElementHolder holder, ServerLevel level, BlockPos pos) {
		if (level.getGameTime() % 20L != Math.floorMod(pos.asLong(), 20L)) {
			return;
		}
		Brightness light = light(level, pos);
		for (var element : holder.getElements()) {
			if (element instanceof ItemDisplayElement display && !light.equals(display.getBrightness())) {
				display.setBrightness(light);
			}
		}
	}

	/** The brightest block and sky light on any side of the block. */
	static Brightness light(ServerLevel level, BlockPos pos) {
		int block = 0;
		int sky = 0;
		for (Direction direction : Direction.values()) {
			BlockPos next = pos.relative(direction);
			block = Math.max(block, level.getBrightness(LightLayer.BLOCK, next));
			sky = Math.max(sky, level.getBrightness(LightLayer.SKY, next));
		}
		return new Brightness(block, sky);
	}
}
