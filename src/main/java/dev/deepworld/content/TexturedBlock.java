package dev.deepworld.content;

import eu.pb4.polymer.core.api.block.PolymerBlock;
import eu.pb4.polymer.resourcepack.api.PolymerResourcePackUtils;
import net.fabricmc.fabric.api.networking.v1.context.PacketContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A full block with its own texture (from Deep World's resource pack). Players with the pack
 * see a jigsaw block state the pack retextures ({@link JigsawCarrier}); players without it
 * see a vanilla block instead. Polymer handles the mining on the server.
 */
public class TexturedBlock extends Block implements PolymerBlock {
	/** Whether the player a chunk packet is being made for has the pack; null outside chunk packets. */
	private static final ThreadLocal<Boolean> CHUNK_PACKET_PACK = new ThreadLocal<>();

	private final BlockState textured;
	private final BlockState fallback;

	public TexturedBlock(Properties properties, String model, BlockState fallback) {
		super(properties);
		this.textured = JigsawCarrier.request(model);
		this.fallback = fallback;
	}

	@Override
	public BlockState getPolymerBlockState(BlockState state, PacketContext context) {
		Boolean settled = CHUNK_PACKET_PACK.get();
		boolean pack = settled != null ? settled : PolymerResourcePackUtils.hasMainPack(context);
		return pack ? this.textured : this.fallback;
	}

	/**
	 * Settles whether the player has the pack until {@link #endChunkPacket}. A chunk packet is measured, then written.
	 * Polymer notes a client's pack reply on the network thread, so one could land in between, and the two states' ids
	 * take different numbers of bytes: the packet didn't fit its buffer and the server crashed.
	 */
	public static void beginChunkPacket() {
		PacketContext context = PacketContext.get();
		if (context == null) {
			CHUNK_PACKET_PACK.remove();
		} else {
			CHUNK_PACKET_PACK.set(PolymerResourcePackUtils.hasMainPack(context));
		}
	}

	public static void endChunkPacket() {
		CHUNK_PACKET_PACK.remove();
	}
}
