package dev.lyn1.mymod.bot.jumpreset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

class ReachCheckTest {
	private static final double EX = 0.5;
	private static final double EY = 1.62;
	private static final double EZ = 0.5;

	private static final ReachCheck.BlockRay CLEAR = (x, y, z) -> Double.POSITIVE_INFINITY;

	/** Solid cubes as {minX, minY, minZ, maxX, maxY, maxZ}; the ray is the segment from the eye to the target. */
	private static ReachCheck.BlockRay cubes(double[]... cubes) {
		return (x, y, z) -> {
			double dx = x - EX;
			double dy = y - EY;
			double dz = z - EZ;
			double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
			double best = Double.POSITIVE_INFINITY;

			for (double[] c : cubes) {
				double t = ReachCheck.entryDistance(EX, EY, EZ, dx / len, dy / len, dz / len, c[0], c[1], c[2], c[3], c[4],
						c[5]);

				if (t <= len && t < best) {
					best = t;
				}
			}

			return best;
		};
	}

	private static ReachCheck.Result run(double[] box, double reach, ReachCheck.BlockRay blocks) {
		return ReachCheck.test(EX, EY, EZ, box[0], box[1], box[2], box[3], box[4], box[5], reach, blocks);
	}

	private static final double[] FRONT_2_2 = {0.2, 0, 2.7, 0.8, 1.8, 3.3};

	@Test
	void eyeInsideBox() {
		ReachCheck.Result r = run(new double[] {0.2, 0, 0.2, 0.8, 1.8, 0.8}, 3.0, (x, y, z) -> fail("no ray when inside"));
		assertEquals(ReachCheck.Verdict.INSIDE, r.verdict());
		assertEquals(0, r.distance(), 0);
		assertEquals(0, r.raysTried());
		assertTrue(r.reachable());
	}

	@Test
	void insideIsHalfOpen() {
		// The eye on the max face is not inside (AABB.contains), but its nearest point is itself.
		ReachCheck.Result r = ReachCheck.test(0.8, 1, 0.5, 0.2, 0, 0.2, 0.8, 1.8, 0.8, 3.0, CLEAR);
		assertEquals(ReachCheck.Verdict.NEAREST_POINT, r.verdict());
		assertEquals(0, r.distance(), 0);
		// The eye on the min face is inside.
		assertEquals(ReachCheck.Verdict.INSIDE, ReachCheck.test(0.2, 1, 0.5, 0.2, 0, 0.2, 0.8, 1.8, 0.8, 3.0, CLEAR).verdict());
	}

	@Test
	void clearNearestPoint() {
		ReachCheck.Result r = run(FRONT_2_2, 3.0, CLEAR);
		assertEquals(ReachCheck.Verdict.NEAREST_POINT, r.verdict());
		assertEquals(2.2, r.distance(), 1e-9);
		assertEquals(2.2, r.aimDistance(), 1e-9);
		assertEquals(3.0, r.reach(), 0);
		assertEquals(1, r.raysTried());
		assertTrue(r.reachable());
	}

	@Test
	void outOfRangeNeverRaycasts() {
		ReachCheck.Result r = run(FRONT_2_2, 2.0, (x, y, z) -> fail("out of range must not raycast"));
		assertEquals(ReachCheck.Verdict.OUT_OF_RANGE, r.verdict());
		assertEquals(2.2, r.distance(), 1e-9);
		assertTrue(Double.isNaN(r.aimDistance()));
		assertEquals(0, r.raysTried());
		assertFalse(r.reachable());
	}

	@Test
	void distanceEqualToReachIsOutOfRange() {
		double[] box = {0.2, 0, 3.5, 0.8, 1.8, 4.1};
		double d = 3.0;
		ReachCheck.Result r = ReachCheck.test(0.5, 1.62, 0.5, box[0], box[1], box[2], box[3], box[4], box[5], d, CLEAR);
		assertEquals(d, r.distance(), 0);
		assertEquals(ReachCheck.Verdict.OUT_OF_RANGE, r.verdict());
		assertEquals(ReachCheck.Verdict.NEAREST_POINT,
				ReachCheck.test(0.5, 1.62, 0.5, box[0], box[1], box[2], box[3], box[4], box[5], Math.nextUp(d), CLEAR).verdict());
	}

	@Test
	void diagonalNearestPointIsEuclidean() {
		// Box corner at (3, 1.62, 4): nearest point is (3, 1.62, 4) from (0.5, 1.62, 0.5): sqrt(2.5^2 + 3.5^2)
		double[] box = {3, 0, 4, 4, 1.8, 5};
		ReachCheck.Result r = run(box, 10, CLEAR);
		assertEquals(Math.sqrt(2.5 * 2.5 + 3.5 * 3.5), r.distance(), 1e-9);
		assertEquals(ReachCheck.Verdict.NEAREST_POINT, r.verdict());
		assertEquals(ReachCheck.Verdict.OUT_OF_RANGE, run(box, 4.2, CLEAR).verdict());
	}

	@Test
	void boxAboveEye() {
		// Box above the eye, overlapping it horizontally: nearest point is straight up at y = 3.
		double[] box = {0.2, 3.0, 0.2, 0.8, 4.0, 0.8};
		ReachCheck.Result r = run(box, 3.0, CLEAR);
		assertEquals(3.0 - 1.62, r.distance(), 1e-9);
		assertEquals(ReachCheck.Verdict.NEAREST_POINT, r.verdict());
		// Above and to the side: nearest point is the edge x = 1.5, y = 3 at z = 0.5.
		double[] side = {1.5, 3.0, 0.2, 2.5, 4.0, 0.8};
		assertEquals(Math.sqrt(1.0 + 1.38 * 1.38), run(side, 5, CLEAR).distance(), 1e-9);
	}

	@Test
	void blockAtExactlyNearestDistanceBlocksIt() {
		double d = 2.7 - 0.5;
		ReachCheck.Result r = run(FRONT_2_2, 3.0, (x, y, z) -> d);
		assertEquals(d, r.distance(), 1e-12);
		assertFalse(r.verdict() == ReachCheck.Verdict.NEAREST_POINT);
		assertFalse(r.reachable());
		// A block just beyond the nearest point does not block it.
		assertEquals(ReachCheck.Verdict.NEAREST_POINT, run(FRONT_2_2, 3.0, (x, y, z) -> Math.nextUp(d)).verdict());
	}

	@Test
	void aroundBlock() {
		double[] box = {0.2, 0, 3.0, 0.8, 1.8, 3.6};
		ReachCheck.BlockRay blocks = cubes(new double[] {0, 1, 2, 1, 2, 3});
		ReachCheck.Result r = run(box, 3.0, blocks);
		assertEquals(ReachCheck.Verdict.AROUND_BLOCK, r.verdict());
		assertEquals(2.5, r.distance(), 1e-9);
		assertTrue(r.aimDistance() > 2.5 && r.aimDistance() < 3.0, "aim " + r.aimDistance());
		assertTrue(r.raysTried() > 1, "rays " + r.raysTried());
		assertTrue(r.reachable());
	}

	@Test
	void blockedByWall() {
		double[] box = {0.2, 0, 3.0, 0.8, 1.8, 3.6};
		ReachCheck.BlockRay wall = cubes(new double[] {-1, -1, 2, 2, 4, 3});
		ReachCheck.Result r = run(box, 3.0, wall);
		assertEquals(ReachCheck.Verdict.BLOCKED, r.verdict());
		assertTrue(Double.isNaN(r.aimDistance()));
		assertTrue(r.raysTried() > 1, "rays " + r.raysTried());
		assertFalse(r.reachable());
	}

	@Test
	void sliderThreshold() {
		// Box front at 2.9 blocks: out of range at 2.85, in range at 3.0.
		double[] box = {0.2, 0, 3.4, 0.8, 1.8, 4.0};
		ReachCheck.BlockRay wall = cubes(new double[] {-1, -1, 2, 2, 4, 3});
		ReachCheck.Result r = run(box, 2.85, wall);
		assertEquals(2.9, r.distance(), 1e-9);
		assertEquals(ReachCheck.Verdict.OUT_OF_RANGE, r.verdict());
		assertEquals(0, r.raysTried());
		assertEquals(ReachCheck.Verdict.NEAREST_POINT, run(box, 3.0, CLEAR).verdict());
	}

	@Test
	void entryDistanceHit() {
		assertEquals(2.0, ReachCheck.entryDistance(0, 0, 0, 0, 0, 1, -1, -1, 2, 1, 1, 3), 1e-12);
		double s = Math.sqrt(0.5);
		assertEquals(2.0 * Math.sqrt(2), ReachCheck.entryDistance(0, 0, 0, s, 0, s, 2, -1, 2, 4, 1, 4), 1e-9);
	}

	@Test
	void entryDistanceMiss() {
		assertEquals(Double.POSITIVE_INFINITY, ReachCheck.entryDistance(0, 0, 0, 1, 0, 0, 2, 1, -1, 3, 2, 1), 0);
		double s = Math.sqrt(0.5);
		assertEquals(Double.POSITIVE_INFINITY, ReachCheck.entryDistance(0, 0, 0, s, 0, s, 5, -1, 1, 6, 1, 2), 0);
	}

	@Test
	void entryDistanceAxisParallelMiss() {
		// dy = 0 and the eye is above the box: a miss whatever the other slabs say.
		assertEquals(Double.POSITIVE_INFINITY, ReachCheck.entryDistance(0, 5, 0, 0, 0, 1, -1, -1, 2, 1, 1, 3), 0);
		assertEquals(Double.POSITIVE_INFINITY, ReachCheck.entryDistance(0, -5, 0, 0, 0, 1, -1, -1, 2, 1, 1, 3), 0);
		// dx = 0 inside the x slab hits.
		assertEquals(2.0, ReachCheck.entryDistance(0, 0, 0, 0, 0, 1, -1, -1, 2, 1, 1, 3), 1e-12);
	}

	@Test
	void entryDistancePointingAway() {
		assertEquals(Double.POSITIVE_INFINITY, ReachCheck.entryDistance(0, 0, 0, 0, 0, -1, -1, -1, 2, 1, 1, 3), 0);
	}

	@Test
	void verdictFlags() {
		List<ReachCheck.Verdict> reachable = List.of(ReachCheck.Verdict.INSIDE, ReachCheck.Verdict.NEAREST_POINT,
				ReachCheck.Verdict.AROUND_BLOCK);

		for (ReachCheck.Verdict v : ReachCheck.Verdict.values()) {
			assertEquals(reachable.contains(v), v.reachable(), v.name());
			assertFalse(v.description().isEmpty());
		}
	}

	@Test
	void withoutBlocksReachableIffNearestPointInRange() {
		Random rnd = new Random(12345);

		for (int i = 0; i < 200; i++) {
			double ex = rnd.nextDouble() * 10 - 5;
			double ey = rnd.nextDouble() * 4 - 1;
			double ez = rnd.nextDouble() * 10 - 5;
			double minX = rnd.nextDouble() * 10 - 5;
			double minY = rnd.nextDouble() * 4 - 1;
			double minZ = rnd.nextDouble() * 10 - 5;
			double maxX = minX + 0.1 + rnd.nextDouble() * 2;
			double maxY = minY + 0.1 + rnd.nextDouble() * 2;
			double maxZ = minZ + 0.1 + rnd.nextDouble() * 2;
			double reach = 2.5 + rnd.nextDouble() * 0.5;
			ReachCheck.Result r = ReachCheck.test(ex, ey, ez, minX, minY, minZ, maxX, maxY, maxZ, reach, CLEAR);
			double cx = Math.max(minX, Math.min(maxX, ex)) - ex;
			double cy = Math.max(minY, Math.min(maxY, ey)) - ey;
			double cz = Math.max(minZ, Math.min(maxZ, ez)) - ez;
			double d = Math.sqrt(cx * cx + cy * cy + cz * cz);
			assertEquals(d, r.distance(), 1e-12);
			assertEquals(d < reach, r.reachable(), "case " + i + " d=" + d + " reach=" + reach);
			assertTrue(r.raysTried() <= 1);
		}
	}
}
