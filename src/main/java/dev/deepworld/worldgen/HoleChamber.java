package dev.deepworld.worldgen;

import net.minecraft.world.level.ChunkPos;

/**
 * The guaranteed huge space for every hole: a big chamber deep down, off to one side of the
 * hole (outside its guard zone), plus a tunnel from the hole wall to it. Direction and exact
 * depth come from a hash of the hole's position, so every chunk agrees on them.
 */
public record HoleChamber(double cx, double cy, double cz, double rx, double ry, double rz,
	double tunnelX, double tunnelZ, double tunnelRadius) {
	public static final int MIN_Y = -1830;
	public static final int MAX_Y = -1690;
	/** Furthest a chamber or its tunnel reaches from the hole, in blocks. */
	public static final int REACH = 180;
	private static final double DISTANCE = 110.0;

	public static HoleChamber of(ChunkPos hole) {
		long hash = Hashing.hash(0x3C6EF372FE94F82BL, hole.x(), 0, hole.z());
		double angle = Hashing.unit(hash) * Math.PI * 2.0;
		double centreX = hole.getMiddleBlockX() + 0.5;
		double centreZ = hole.getMiddleBlockZ() + 0.5;
		double cy = -1780 + Hashing.unit(Hashing.hash(hash, 1, 2, 3)) * 40.0;
		return new HoleChamber(
			centreX + Math.cos(angle) * DISTANCE, cy, centreZ + Math.sin(angle) * DISTANCE,
			60.0, 28.0, 60.0, centreX, centreZ, 3.5
		);
	}

	/** Negative inside the chamber or its tunnel; a carve value to combine with min(). */
	public float carve(int x, int y, int z) {
		double dx = (x - this.cx) / this.rx;
		double dy = (y - this.cy) / this.ry;
		double dz = (z - this.cz) / this.rz;
		// Flatter floor, like the side caverns.
		if (dy < 0) {
			dy *= 1.6;
		}
		double chamber = Math.sqrt(dx * dx + dy * dy + dz * dz) - 1.0;
		// Tunnel: a capsule from the hole centre to the chamber centre at the chamber's depth.
		double ax = this.tunnelX;
		double az = this.tunnelZ;
		double bx = this.cx;
		double bz = this.cz;
		double lengthSq = (bx - ax) * (bx - ax) + (bz - az) * (bz - az);
		double t = Math.clamp(((x - ax) * (bx - ax) + (z - az) * (bz - az)) / lengthSq, 0.0, 1.0);
		double px = ax + (bx - ax) * t;
		double pz = az + (bz - az) * t;
		double tunnel = (Math.sqrt((x - px) * (x - px) + (y - (this.cy - this.ry * 0.5)) * (y - (this.cy - this.ry * 0.5)) + (z - pz) * (z - pz))
			- this.tunnelRadius) / this.tunnelRadius;
		return (float) (Math.min(chamber, tunnel) * 0.8);
	}
}
