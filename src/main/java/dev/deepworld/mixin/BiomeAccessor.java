package dev.deepworld.mixin;

import net.minecraft.world.attribute.EnvironmentAttributeMap;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Lets BiomeSounds change which music clients are told a biome has, while the server runs. */
@Mixin(Biome.class)
public interface BiomeAccessor {
	@Accessor("attributes")
	EnvironmentAttributeMap deepworld$getAttributes();

	@Mutable
	@Final
	@Accessor("attributes")
	void deepworld$setAttributes(EnvironmentAttributeMap attributes);
}
