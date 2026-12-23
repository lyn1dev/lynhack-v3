package dev.lyn1.mymod.bot.jumpreset;

/**
 * Could the bot hit its attacker back right now, with the best possible aim? A hit it could not answer is a stun hit.
 *
 * <p>This mirrors the 1.21.11 client's attack raycast ({@code LocalPlayer.raycastHitResult} and {@code pick}): a look
 * ray from the eye hits an entity where it enters the entity's hitbox (its bounding box, inflated by its pick radius,
 * which is 0 for players), if that entry point is less than the reach from the eye and the ray hits no block outline
 * first. The server accepts attacks out to the reach plus 3 blocks, so the client raycast is the real limit.
 *
 * <p>Best aim: the hitbox's closest point to the eye. The ray toward it enters the box at that point, and no point of the
 * box is closer, so if that point is out of reach the whole attacker is. If a block hides the closest point, the check
 * also tries aim lines toward a grid of points on every box face that faces the eye. Each line's entry point is clipped
 * against blocks, so a block in front of part of the attacker does not count as out of reach. The grid is a sample: a
 * gap narrower than a grid cell can be missed and read as BLOCKED. Other entities in the way are ignored (1v1).
 *
 * <p>Pure math, so unit tests can drive it. The game supplies the block raycast through {@link BlockRay}.
 */
public final class ReachCheck {
	/** Grid points along each edge of a face (GRID x GRID per face, up to 3 faces). */
	public static final int GRID = 8;

	private ReachCheck() {
	}

	/** The block raycast: the game uses {@code Level.clip} with block outlines and no fluids, like the attack raycast. */
	@FunctionalInterface
	public interface BlockRay {
		/**
		 * Distance from the eye to where the segment from the eye to (x, y, z) first hits a block outline, or
		 * {@link Double#POSITIVE_INFINITY} if the segment is clear.
		 */
		double hitDistance(double x, double y, double z);
	}

	public enum Verdict {
		/** The eye is inside the attacker's hitbox. */
		INSIDE("eye inside the hitbox", true),
		/** The ray toward the closest point reaches it. */
		NEAREST_POINT("aim at the nearest point", true),
		/** A block hides the closest point, but another aim line reaches the hitbox. */
		AROUND_BLOCK("aim around a block", true),
		/** Even the closest point is at or beyond the reach. */
		OUT_OF_RANGE("out of range", false),
		/** Points are within reach, but blocks stop every aim line tried before it reaches the hitbox. */
		BLOCKED("blocked by blocks", false);

		private final String description;
		private final boolean reachable;

		Verdict(String description, boolean reachable) {
			this.description = description;
			this.reachable = reachable;
		}

		public String description() {
			return description;
		}

		public boolean reachable() {
			return reachable;
		}
	}

	/**
	 * @param verdict     how the check decided
	 * @param distance    eye to the closest point of the hitbox, in blocks (0 inside it)
	 * @param reach       the reach tested against (the entry point must be closer than this)
	 * @param aimDistance length of the aim line that reaches the hitbox (eye to its entry point), NaN if none does
	 * @param raysTried   block raycasts made (0 when no raycast was needed)
	 */
	public record Result(Verdict verdict, double distance, double reach, double aimDistance, int raysTried) {
		public boolean reachable() {
			return verdict.reachable();
		}
	}

	/** Tests a hitbox against the reach. See the class comment. */
	public static Result test(double ex, double ey, double ez, double minX, double minY, double minZ, double maxX,
			double maxY, double maxZ, double reach, BlockRay blocks) {
		// The same half-open test as AABB.contains, which the raycast uses for "eye inside the hitbox".
		if (ex >= minX && ex < maxX && ey >= minY && ey < maxY && ez >= minZ && ez < maxZ) {
			return new Result(Verdict.INSIDE, 0, reach, 0, 0);
		}

		double cx = clamp(ex, minX, maxX);
		double cy = clamp(ey, minY, maxY);
		double cz = clamp(ez, minZ, maxZ);
		double distance = length(cx - ex, cy - ey, cz - ez);

		if (!(distance < reach)) {
			return new Result(Verdict.OUT_OF_RANGE, distance, reach, Double.NaN, 0);
		}

		int rays = 1;

		if (distance < blocks.hitDistance(cx, cy, cz)) {
			return new Result(Verdict.NEAREST_POINT, distance, reach, distance, rays);
		}

		// The closest point is behind a block: try the faces that face the eye, at the centres of a GRID x GRID grid.
		for (int axis = 0; axis < 3; axis++) {
			double e = axis == 0 ? ex : axis == 1 ? ey : ez;
			double lo = axis == 0 ? minX : axis == 1 ? minY : minZ;
			double hi = axis == 0 ? maxX : axis == 1 ? maxY : maxZ;
			double face;

			if (e < lo) {
				face = lo;
			} else if (e > hi) {
				face = hi;
			} else {
				continue;
			}

			for (int i = 0; i < GRID; i++) {
				for (int j = 0; j < GRID; j++) {
					double u = (i + 0.5) / GRID;
					double v = (j + 0.5) / GRID;
					double px;
					double py;
					double pz;

					if (axis == 0) {
						px = face;
						py = minY + u * (maxY - minY);
						pz = minZ + v * (maxZ - minZ);
					} else if (axis == 1) {
						px = minX + u * (maxX - minX);
						py = face;
						pz = minZ + v * (maxZ - minZ);
					} else {
						px = minX + u * (maxX - minX);
						py = minY + v * (maxY - minY);
						pz = face;
					}

					double toPoint = length(px - ex, py - ey, pz - ez);

					if (!(toPoint > 0)) {
						continue;
					}

					// The ray toward the grid point may enter the box through another face first, nearer the eye.
					double dx = (px - ex) / toPoint;
					double dy = (py - ey) / toPoint;
					double dz = (pz - ez) / toPoint;
					double entry = entryDistance(ex, ey, ez, dx, dy, dz, minX, minY, minZ, maxX, maxY, maxZ);

					if (!(entry < reach)) {
						continue;
					}

					rays++;

					if (entry < blocks.hitDistance(ex + dx * entry, ey + dy * entry, ez + dz * entry)) {
						return new Result(Verdict.AROUND_BLOCK, distance, reach, entry, rays);
					}
				}
			}
		}

		return new Result(Verdict.BLOCKED, distance, reach, Double.NaN, rays);
	}

	/**
	 * Distance along a unit ray from outside the box to where it enters the box (the slab method), or +infinity if it
	 * misses.
	 */
	static double entryDistance(double ex, double ey, double ez, double dx, double dy, double dz, double minX,
			double minY, double minZ, double maxX, double maxY, double maxZ) {
		double near = 0;
		double far = Double.POSITIVE_INFINITY;
		double[] origin = {ex, ey, ez};
		double[] dir = {dx, dy, dz};
		double[] lo = {minX, minY, minZ};
		double[] hi = {maxX, maxY, maxZ};

		for (int axis = 0; axis < 3; axis++) {
			if (dir[axis] == 0) {
				if (origin[axis] < lo[axis] || origin[axis] > hi[axis]) {
					return Double.POSITIVE_INFINITY;
				}

				continue;
			}

			double t1 = (lo[axis] - origin[axis]) / dir[axis];
			double t2 = (hi[axis] - origin[axis]) / dir[axis];
			near = Math.max(near, Math.min(t1, t2));
			far = Math.min(far, Math.max(t1, t2));

			if (near > far) {
				return Double.POSITIVE_INFINITY;
			}
		}

		return near;
	}

	private static double clamp(double value, double min, double max) {
		return Math.max(min, Math.min(max, value));
	}

	private static double length(double x, double y, double z) {
		return Math.sqrt(x * x + y * y + z * z);
	}
}
