package dev.deepworld.worldgen.source;

import dev.deepworld.worldgen.MirrorZones;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A chunk on the copied-over side of a mirror zone, as the fill copies it: its own blocks, except that wherever the
 * zone is mirrored ({@link MirrorZones#MIRRORED}) each block is the source side's block at the reflected position,
 * itself mirrored. The terrain is already symmetric (the density function mirrors it), but features and structures
 * placed afterwards (ore blobs, geodes, a hole's caves wandering in) only land on one side; mirroring at copy time
 * keeps whatever is there symmetric, whatever placed it. {@code reflected} holds the source chunks the reflection
 * reads (a chunk's reflection can straddle two, as planes are on multiples of 4).
 */
public final class MirroredSourceChunk implements SourceChunk {
	private final SourceChunk base;
	private final List<MirrorZones.Zone> zones;
	private final Map<Long, SourceChunk> reflected;
	private final Int2ObjectOpenHashMap<LevelChunkSection> sections = new Int2ObjectOpenHashMap<>();

	public MirroredSourceChunk(SourceChunk base, List<MirrorZones.Zone> zones, Map<Long, SourceChunk> reflected) {
		this.base = base;
		this.zones = zones;
		this.reflected = reflected;
	}

	/** The zones whose mirrored part reaches into this chunk on the copied-over side. */
	public static List<MirrorZones.Zone> zonesFor(ChunkPos pos, int minY, int maxY) {
		List<MirrorZones.Zone> result = new ArrayList<>();
		for (MirrorZones.Zone zone : MirrorZones.near(pos.getMinBlockX(), minY, pos.getMinBlockZ(), pos.getMaxBlockX(), maxY, pos.getMaxBlockZ())) {
			int min = zone.normalX() ? pos.getMinBlockX() : pos.getMinBlockZ();
			int max = zone.normalX() ? pos.getMaxBlockX() : pos.getMaxBlockZ();
			// Some part of the chunk is on the copied-over side (offset * sourceSign < 0).
			if ((min - zone.plane()) * zone.sourceSign() < 0 || (max - zone.plane()) * zone.sourceSign() < 0) {
				result.add(zone);
			}
		}
		return result;
	}

	/** The source chunks the reflection of {@code pos} across these zones reads. */
	public static List<ChunkPos> reflectedChunks(ChunkPos pos, List<MirrorZones.Zone> zones) {
		List<ChunkPos> result = new ArrayList<>();
		for (MirrorZones.Zone zone : zones) {
			int a = 2 * zone.plane() - (zone.normalX() ? pos.getMaxBlockX() : pos.getMaxBlockZ());
			int b = 2 * zone.plane() - (zone.normalX() ? pos.getMinBlockX() : pos.getMinBlockZ());
			for (int c = SectionPos.blockToSectionCoord(a); c <= SectionPos.blockToSectionCoord(b); c++) {
				ChunkPos chunk = zone.normalX() ? new ChunkPos(c, pos.z()) : new ChunkPos(pos.x(), c);
				if (!result.contains(chunk) && !chunk.equals(pos)) {
					result.add(chunk);
				}
			}
		}
		return result;
	}

	@Override
	public ChunkPos pos() {
		return this.base.pos();
	}

	@Override
	public LevelChunkSection section(int sectionY) {
		LevelChunkSection cached = this.sections.get(sectionY);
		if (cached != null) {
			return cached;
		}
		LevelChunkSection own = this.base.section(sectionY);
		if (own == null) {
			return null;
		}
		LevelChunkSection result = null;
		ChunkPos pos = this.base.pos();
		int baseY = SectionPos.sectionToBlockCoord(sectionY);
		for (MirrorZones.Zone zone : this.zones) {
			if (baseY + 15 < zone.cy() - zone.height() || baseY > zone.cy() + zone.height()) {
				continue;
			}
			Mirror mirror = zone.normalX() ? Mirror.FRONT_BACK : Mirror.LEFT_RIGHT;
			for (int lx = 0; lx < 16; lx++) {
				int x = pos.getMinBlockX() + lx;
				for (int lz = 0; lz < 16; lz++) {
					int z = pos.getMinBlockZ() + lz;
					if (((zone.normalX() ? x : z) - zone.plane()) * zone.sourceSign() >= 0) {
						continue;
					}
					int sx = zone.normalX() ? 2 * zone.plane() - x : x;
					int sz = zone.normalX() ? z : 2 * zone.plane() - z;
					SourceChunk from = sx >> 4 == pos.x() && sz >> 4 == pos.z() ? this.base
						: this.reflected.get(ChunkPos.pack(sx >> 4, sz >> 4));
					LevelChunkSection fromSection = from == null ? null : from.section(sectionY);
					if (fromSection == null) {
						continue;
					}
					for (int ly = 0; ly < 16; ly++) {
						if (zone.distance(x, baseY + ly, z) >= MirrorZones.MIRRORED) {
							continue;
						}
						BlockState state = fromSection.getBlockState(sx & 15, ly, sz & 15).mirror(mirror);
						LevelChunkSection current = result != null ? result : own;
						if (current.getBlockState(lx, ly, lz) != state) {
							if (result == null) {
								result = own.copy();
								result.recalcBlockCounts();
							}
							result.setBlockState(lx, ly, lz, state, false);
						}
					}
				}
			}
		}
		LevelChunkSection section = result != null ? result : own;
		this.sections.put(sectionY, section);
		return section;
	}

	/**
	 * Block entities to match {@link #section}: this chunk's own outside the mirrored parts, and inside them the
	 * source side's, moved to their reflected positions (a chest there is the source side's chest, contents and all).
	 */
	@Override
	public Map<BlockPos, CompoundTag> blockEntities(int sectionY) {
		Map<BlockPos, CompoundTag> own = this.base.blockEntities(sectionY);
		ChunkPos pos = this.base.pos();
		int baseY = SectionPos.sectionToBlockCoord(sectionY);
		Map<BlockPos, CompoundTag> result = null;
		for (MirrorZones.Zone zone : this.zones) {
			if (baseY + 15 < zone.cy() - zone.height() || baseY > zone.cy() + zone.height()) {
				continue;
			}
			if (result == null) {
				result = new java.util.HashMap<>(own);
			}
			result.keySet().removeIf(at -> mirrored(zone, at.getX(), at.getY(), at.getZ()));
			Map<BlockPos, CompoundTag> out = result;
			List<SourceChunk> sources = new ArrayList<>(this.reflected.values());
			sources.add(this.base);
			sources.removeIf(java.util.Objects::isNull);
			for (SourceChunk source : sources) {
				source.blockEntities(sectionY).forEach((at, tag) -> {
					int x = zone.normalX() ? 2 * zone.plane() - at.getX() : at.getX();
					int z = zone.normalX() ? at.getZ() : 2 * zone.plane() - at.getZ();
					if (x >> 4 != pos.x() || z >> 4 != pos.z() || !mirrored(zone, x, at.getY(), z)) {
						return;
					}
					CompoundTag copy = tag.copy();
					copy.putInt("x", x);
					copy.putInt("z", z);
					out.put(new BlockPos(x, at.getY(), z), copy);
				});
			}
		}
		return result != null ? result : own;
	}

	/** Whether a block is on the copied-over side, inside the part that's mirrored. */
	private static boolean mirrored(MirrorZones.Zone zone, int x, int y, int z) {
		return ((zone.normalX() ? x : z) - zone.plane()) * zone.sourceSign() < 0 && zone.distance(x, y, z) < MirrorZones.MIRRORED;
	}

	@Override
	public void scheduleTicks(int sectionY, LevelChunk target, long gameTime) {
		this.base.scheduleTicks(sectionY, target, gameTime);
	}

	@Override
	public Map<Structure, StructureStart> starts() {
		return this.base.starts();
	}

	@Override
	public Map<Structure, LongSet> references() {
		return this.base.references();
	}

	@Override
	public List<Entity> entities(int sectionY) {
		return this.base.entities(sectionY);
	}

	@Override
	public boolean entitiesReady() {
		return this.base.entitiesReady();
	}
}
