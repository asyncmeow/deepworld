package dev.deepworld.mixin;

import dev.deepworld.worldgen.NetStats;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.CompressionEncoder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Counts bytes after compression for `/deepworld stats net` (profiling only). */
@Mixin(CompressionEncoder.class)
public abstract class CompressionEncoderMixin {
	@Inject(method = "encode(Lio/netty/channel/ChannelHandlerContext;Lio/netty/buffer/ByteBuf;Lio/netty/buffer/ByteBuf;)V",
		at = @At("RETURN"))
	private void deepworld$count(ChannelHandlerContext ctx, ByteBuf in, ByteBuf out, CallbackInfo ci) {
		NetStats.recordWire(out.writerIndex());
	}
}
