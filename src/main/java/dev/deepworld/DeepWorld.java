package dev.deepworld;

import net.fabricmc.api.ModInitializer;
import dev.deepworld.worldgen.DeepBiomeSource;
import dev.deepworld.worldgen.DepthWeightFilter;
import dev.deepworld.worldgen.DeepStructureTypes;
import dev.deepworld.world.RevealManager;
import dev.deepworld.worldgen.DebugCommands;
import dev.deepworld.worldgen.DebugPickaxe;
import dev.deepworld.worldgen.EngineManager;
import dev.deepworld.worldgen.FillManager;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class DeepWorld implements ModInitializer {
	public static final String MOD_ID = "deepworld";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		dev.deepworld.content.RockBlast.loadStrength();
		Registry.register(BuiltInRegistries.BIOME_SOURCE, id("deep_overworld"), DeepBiomeSource.CODEC);
		Registry.register(BuiltInRegistries.PLACEMENT_MODIFIER_TYPE, id("depth_weight"), DepthWeightFilter.CODEC);
		Registry.register(BuiltInRegistries.PLACEMENT_MODIFIER_TYPE, id("away_from_lakes"), dev.deepworld.worldgen.AwayFromLakesFilter.CODEC);
		Registry.register(BuiltInRegistries.PLACEMENT_MODIFIER_TYPE, id("clear_of_caverns"), dev.deepworld.worldgen.ClearOfCavernsFilter.CODEC);
		Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, id("caverns"), dev.deepworld.worldgen.CavernDensityFunction.CODEC);
		Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, id("hole_guard"), dev.deepworld.worldgen.HoleGuardDensityFunction.CODEC);
		Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, id("mirror"), dev.deepworld.worldgen.MirrorDensityFunction.CODEC);
		Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, id("shard_guard"), dev.deepworld.worldgen.ShardGuardDensityFunction.CODEC);
		Registry.register(BuiltInRegistries.FEATURE_TYPE, id("giant_skeleton"), dev.deepworld.worldgen.GiantSkeletonFeature.CODEC);
		Registry.register(BuiltInRegistries.FEATURE_TYPE, id("showcase_tunnel"), dev.deepworld.worldgen.ShowcaseTunnelFeature.CODEC);
		Registry.register(BuiltInRegistries.FEATURE_TYPE, id("mirror_ores"), dev.deepworld.worldgen.MirrorOresFeature.CODEC);
		Registry.register(BuiltInRegistries.FEATURE_TYPE, id("surface_scatter"), dev.deepworld.worldgen.SurfaceScatterFeature.CODEC);
		Registry.register(BuiltInRegistries.FEATURE_TYPE, id("shard_field"), dev.deepworld.worldgen.ShardFieldFeature.CODEC);
		Registry.register(BuiltInRegistries.FEATURE_TYPE, id("lattice"), dev.deepworld.worldgen.LatticeFeature.CODEC);
		Registry.register(BuiltInRegistries.FEATURE_TYPE, id("zone_cleanup"), dev.deepworld.worldgen.ZoneCleanupFeature.CODEC);
		Registry.register(BuiltInRegistries.FEATURE_TYPE, id("low_gravity"), dev.deepworld.worldgen.LowGravityFeature.CODEC);
		Registry.register(BuiltInRegistries.FEATURE_TYPE, id("stopped_time"), dev.deepworld.worldgen.StoppedTimeFeature.CODEC);
		Registry.register(BuiltInRegistries.FEATURE_TYPE, id("scale_fields"), dev.deepworld.worldgen.ScaleFieldsFeature.CODEC);
		Registry.register(BuiltInRegistries.FEATURE_TYPE, id("skeleton_cavern"), dev.deepworld.worldgen.SkeletonCavernFeature.CODEC);
		Registry.register(BuiltInRegistries.MATERIAL_RULE_TYPE, id("strata"), dev.deepworld.worldgen.StrataRule.CODEC);
		Registry.register(BuiltInRegistries.MATERIAL_RULE_TYPE, id("lake_shore"), dev.deepworld.worldgen.LakeShoreRule.CODEC);
		dev.deepworld.content.DeepContent.register();
		dev.deepworld.content.DeepItems.register();
		dev.deepworld.world.DeepPack.bootstrap();
		DeepStructureTypes.bootstrap();
		FillManager.bootstrap();
		dev.deepworld.worldgen.PregenManager.bootstrap();
		dev.deepworld.worldgen.PreCopy.bootstrap();
		dev.deepworld.worldgen.ShadowBuild.bootstrap();
		DebugPickaxe.register();
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			FillManager.tick(server.overworld());
			dev.deepworld.worldgen.PregenManager.tick(server.overworld());
			dev.deepworld.worldgen.PreCopy.tick(server.overworld());
			dev.deepworld.worldgen.ShowcasePrep.tick(server.overworld());
			dev.deepworld.worldgen.HoleTest.tick(server.overworld());
			dev.deepworld.worldgen.SimDig.tick(server.overworld());
			RevealManager.tick(server.overworld());
			dev.deepworld.worldgen.AnchorSystem.tick(server.overworld());
			dev.deepworld.worldgen.LateZones.tick(server.overworld());
			dev.deepworld.worldgen.ShadowBuild.tick(server.overworld());
			dev.deepworld.worldgen.DebugGoto.tick(server.overworld());
			dev.deepworld.worldgen.OtherHole.tickEffects(server.overworld());
			EngineManager.tick(server.overworld());
			dev.deepworld.world.DeepSpawner.tick(server.overworld());
			dev.deepworld.world.DeepPack.tick(server);
			dev.deepworld.audio.DeepAudio.tick(server);
			dev.deepworld.content.Updraft.tick(server);
			dev.deepworld.content.UpdraftDrill.tick(server);
			dev.deepworld.content.UpdraftCharge.tick(server);
			dev.deepworld.world.LowGravity.tick(server.overworld());
			dev.deepworld.world.ScaleField.tick(server.overworld());
			dev.deepworld.world.Overgrowth.tick(server.overworld());
			dev.deepworld.worldgen.UpdraftCave.tick(server.overworld());
			dev.deepworld.worldgen.NetStats.tick(server);
		});
		// Cavern lakes pick their fluid from the deep biome at the cavern.
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents.LOAD.register((server, world) -> {
			if (world.dimension() == net.minecraft.world.level.Level.OVERWORLD) {
				dev.deepworld.worldgen.DeepFluids.setWorldSeed(world.getSeed());
				if (dev.deepworld.world.DeepWorldState.get(world).checkSeed(world.getSeed())) {
					LOGGER.warn("Deep World: this world's Deep World data was from a different world seed, so it was cleared."
						+ " (Usually caught before the world loads, with the old shadow terrain deleted too; see StaleDataCheck.)");
				}
				// Holes must be known before any shadow chunk near them generates.
				dev.deepworld.worldgen.HoleRegistry.publish(dev.deepworld.world.DeepWorldState.get(world).holeChunkKeys());
			}
			if (world.dimension() == FillManager.SHADOW_DIMENSION) {
				// Seeds the zones and the hole layout (MirrorDensityFunction), which otherwise happens with the first new chunk: until
				// then, after a restart, low gravity and the scale fields did nothing and a hole's layout came out wrong.
				if (world.getChunkSource().getGenerator() instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator noise) {
					world.getChunkSource().randomState().getSampler(noise.generatorSettings().value().noiseRouter().finalDensity());
				}
				dev.deepworld.worldgen.CavernField.setBiomeLookup(world.getChunkSource().getGenerator().getBiomeSource()
					.createUncachedResolver(world.getChunkSource().randomState()));
			}
		});
		// However a shadow chunk came to be finished (its neighbours are asked for in other ways too), it's known to be there.
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents.CHUNK_LOAD.register((world, chunk, fresh) -> {
			if (world.dimension() == FillManager.SHADOW_DIMENSION) {
				dev.deepworld.world.DeepWorldState.get(world.getServer().overworld()).markPregenerated(chunk.getPos().pack());
			}
			RevealManager.onChunkLoad(world, chunk.getPos());
		});
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents.CHUNK_UNLOAD.register((world, chunk) -> RevealManager.onChunkUnload(world, chunk.getPos()));
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> dev.deepworld.world.ScaleField.onLoad(entity));
		// Before any world loads: old-world data written back into a fresh world folder.
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTING.register(dev.deepworld.world.StaleDataCheck::run);
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(dev.deepworld.world.DeepPack::start);
		// After DeepPack: its web server sends the audio too.
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(dev.deepworld.audio.DeepAudio::start);
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(dev.deepworld.world.SlowStop::watch);
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server -> dev.deepworld.world.DeepPack.stop());
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server -> dev.deepworld.audio.DeepAudio.stop());
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server -> dev.deepworld.world.Overgrowth.clear(server.overworld()));
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server -> dev.deepworld.content.UpdraftCharge.clear());
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			RevealManager.reset();
			dev.deepworld.worldgen.ShadowBuild.reset();
			dev.deepworld.world.ScaleField.reset();
			dev.deepworld.worldgen.LiftShaft.reset();
			dev.deepworld.worldgen.LateZones.reset();
			dev.deepworld.worldgen.HoleInfo.reset();
		});
		net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register(
			(handler, sender, server) -> {
				dev.deepworld.world.DeepPack.onJoin(handler.player);
				dev.deepworld.audio.DeepAudio.onJoin(handler.player);
			});
		net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
			(handler, server) -> {
				dev.deepworld.world.DeepPack.onLeave(handler.player);
				dev.deepworld.audio.DeepAudio.onLeave(handler.player);
				dev.deepworld.content.Updraft.onLeave(handler.player);
				dev.deepworld.content.UpdraftDrill.onLeave(handler.player);
			});
		dev.deepworld.worldgen.BuriedVillagers.register();
		DebugCommands.register();
		LOGGER.info("Deep World initialized");
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
