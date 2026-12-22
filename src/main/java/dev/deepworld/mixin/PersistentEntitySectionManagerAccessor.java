package dev.deepworld.mixin;

import net.minecraft.world.level.entity.EntityPersistentStorage;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The shadow's entity storage, to read a chunk's entities from disk without loading the chunk. */
@Mixin(PersistentEntitySectionManager.class)
public interface PersistentEntitySectionManagerAccessor {
	@Accessor("permanentStorage")
	EntityPersistentStorage<?> deepworld$permanentStorage();

	/** Entities in memory, including those of chunks the level doesn't show yet (or any more). */
	@Accessor("sectionStorage")
	EntitySectionStorage<?> deepworld$sectionStorage();
}
