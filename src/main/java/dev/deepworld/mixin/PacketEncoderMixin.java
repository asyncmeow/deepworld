package dev.deepworld.mixin;

import dev.deepworld.worldgen.NetStats;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.PacketEncoder;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Counts encoded packet bytes per packet type for `/deepworld stats net` (profiling only). */
@Mixin(PacketEncoder.class)
public abstract class PacketEncoderMixin {
	@Inject(method = "encode(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;Lio/netty/buffer/ByteBuf;)V",
		at = @At("RETURN"))
	private void deepworld$count(ChannelHandlerContext ctx, Packet<?> packet, ByteBuf out, CallbackInfo ci) {
		NetStats.recordPacket(packet.type().id().toString(), out.writerIndex());
	}
}
