package dev.lyn1.mymod.bot.jumpreset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Random;

import org.junit.jupiter.api.Test;

import dev.lyn1.mymod.bot.jumpreset.JumpPlanner.Mode;
import dev.lyn1.mymod.bot.jumpreset.JumpPlanner.Plan;

class JumpPlannerTest {
	private static final long ARRIVAL = 1_000_021_400_000L;

	private static Plan plan(long now, double boundary, int margin, int holdMin, int holdMax, Random r) {
		return JumpPlanner.plan(ARRIVAL, now, 5, boundary, 50, holdMin, holdMax, margin, r);
	}

	@Test
	void pressStaysInWindowAndHitsBothEnds() {
		Random r = new Random(1);
		long min = Long.MAX_VALUE;
		long max = Long.MIN_VALUE;

		for (int i = 0; i < 20_000; i++) {
			Plan p = plan(1_000_021, 1_000_050.0, 0, 60, 70, r);
			min = Math.min(min, p.pressAtMs());
			max = Math.max(max, p.pressAtMs());
			assertEquals(5, p.targetTick());
		}

		assertEquals(1_000_021, min);
		assertEquals(1_000_050, max);
	}

	@Test
	void elapsedIffBeforeNow() {
		Random r = new Random(2);
		EnumSet<Mode> seen = EnumSet.noneOf(Mode.class);

		for (int i = 0; i < 2_000; i++) {
			Plan p = plan(1_000_030, 1_000_050.0, 0, 60, 70, r);
			seen.add(p.mode());
			assertEquals(p.pressAtMs() < 1_000_030 ? Mode.ELAPSED : Mode.RANDOM, p.mode());
		}

		assertTrue(seen.contains(Mode.RANDOM) && seen.contains(Mode.ELAPSED));
	}

	@Test
	void marginAndFractionalBoundary() {
		assertEquals(1_000_045, plan(1_000_022, 1_000_050.0, 5, 60, 70, new Random(3)).windowHiMs());
		assertEquals(1_000_049, plan(1_000_022, 1_000_049.7, 0, 60, 70, new Random(3)).windowHiMs());
	}

	@Test
	void arrivalAfterBoundaryIsAsap() {
		Plan p = JumpPlanner.plan(1_000_051_200_000L, 1_000_052, 5, 1_000_050.0, 50, 60, 70, 0, new Random(4));
		assertEquals(Mode.ASAP, p.mode());
		assertEquals(1_000_051, p.pressAtMs());
		assertTrue(p.windowHiMs() < p.windowLoMs());
	}

	@Test
	void holdRange() {
		Random r = new Random(5);
		long min = Long.MAX_VALUE;
		long max = Long.MIN_VALUE;

		for (int i = 0; i < 5_000; i++) {
			long h = plan(1_000_022, 1_000_050.0, 0, 60, 70, r).holdMs();
			min = Math.min(min, h);
			max = Math.max(max, h);
		}

		assertEquals(60, min);
		assertEquals(70, max);

		for (int i = 0; i < 100; i++) {
			assertEquals(65, plan(1_000_022, 1_000_050.0, 0, 65, 65, r).holdMs());
		}
	}

	@Test
	void timingFields() {
		Plan p = plan(1_000_022, 1_000_050.0, 0, 60, 70, new Random(6));
		assertEquals(28.6, p.msLeftAtArrival(), 1e-6);
		assertEquals(21.4, p.msIntoTickAtArrival(), 1e-6);
		assertEquals(1_000_050.0, p.boundaryMs());
	}

	@Test
	void unknownBoundary() {
		Plan p = plan(1_000_030, Double.NaN, 0, 60, 70, new Random(7));
		assertEquals(Mode.ASAP, p.mode());
		assertEquals(1_000_030, p.pressAtMs());
		assertTrue(Double.isNaN(p.msLeftAtArrival()));
		assertTrue(Double.isNaN(p.msIntoTickAtArrival()));
		assertEquals(1_000_021, plan(1_000_010, Double.NaN, 0, 60, 70, new Random(7)).pressAtMs());
	}

	@Test
	void sameSeedSamePlan() {
		assertEquals(plan(1_000_025, 1_000_050.0, 0, 60, 70, new Random(8)),
				plan(1_000_025, 1_000_050.0, 0, 60, 70, new Random(8)));
	}

	@Test
	void uniformOverWindow() {
		Random r = new Random(9);
		// window 1000021 .. 1000050 = 30 ms
		int[] counts = new int[30];
		int n = 30_000;

		for (int i = 0; i < n; i++) {
			counts[(int) (plan(1_000_021, 1_000_050.0, 0, 60, 70, r).pressAtMs() - 1_000_021)]++;
		}

		double expected = n / 30.0;

		for (int c : counts) {
			assertTrue(c > expected * 0.8 && c < expected * 1.2, "count " + c);
		}
	}

	private static Plan late(long now, double boundary, int lateMin, int lateMax, Random r) {
		return JumpPlanner.planLate(ARRIVAL, now, 5, boundary, 50, 60, 70, lateMin, lateMax, r);
	}

	private static Plan late(long now, double boundary, int lateMax, Random r) {
		return late(now, boundary, 1, lateMax, r);
	}

	@Test
	void lateWindowFractionalAndWholeBoundary() {
		for (double b : new double[] {1_000_050.37, 1_000_050.0, 1_000_049.999}) {
			long floorB = (long) Math.floor(b);

			for (int seed = 0; seed < 2_000; seed++) {
				Plan p = late(1_000_030, b, 50, new Random(seed));
				assertEquals(Mode.LATE, p.mode());
				assertEquals(floorB + 1, p.windowLoMs());
				assertEquals(floorB + 50, p.windowHiMs());
				assertTrue(p.pressAtMs() >= floorB + 1 && p.pressAtMs() <= floorB + 50, "press " + p.pressAtMs());
				assertTrue(p.pressAtMs() > b, "press must be after the boundary");
				assertEquals(5, p.targetTick());
				assertEquals(b, p.boundaryMs());
			}
		}
	}

	@Test
	void lateEveryValueOccursAndHoldInRange() {
		Random r = new Random(11);
		int[] counts = new int[5];
		long holdMin = Long.MAX_VALUE;
		long holdMax = Long.MIN_VALUE;

		for (int i = 0; i < 10_000; i++) {
			Plan p = late(1_000_030, 1_000_050.4, 5, r);
			counts[(int) (p.pressAtMs() - 1_000_051)]++;
			holdMin = Math.min(holdMin, p.holdMs());
			holdMax = Math.max(holdMax, p.holdMs());
		}

		for (int c : counts) {
			assertTrue(c > 1_500 && c < 2_500, "count " + c);
		}

		assertEquals(60, holdMin);
		assertEquals(70, holdMax);
	}

	@Test
	void lateNonFiniteBoundary() {
		for (int seed = 0; seed < 500; seed++) {
			Plan p = late(1_000_030, Double.NaN, 50, new Random(seed));
			assertEquals(Mode.LATE, p.mode());
			assertEquals(1_000_031, p.windowLoMs());
			assertEquals(1_000_080, p.windowHiMs());
			assertTrue(p.pressAtMs() >= 1_000_031 && p.pressAtMs() <= 1_000_080);
			assertTrue(Double.isNaN(p.msLeftAtArrival()));
		}

		// arrival (1000021 ms) later than now: the arrival wins
		assertEquals(1_000_022, late(1_000_010, Double.NaN, 10, new Random(1)).windowLoMs());
		assertEquals(1_000_022, JumpPlanner.planLate(ARRIVAL, 1_000_010, 5, Double.POSITIVE_INFINITY, 50, 60, 70, 1, 10,
				new Random(1)).windowLoMs());
	}

	@Test
	void lateSameSeedSamePlan() {
		assertEquals(late(1_000_025, 1_000_050.5, 50, new Random(8)), late(1_000_025, 1_000_050.5, 50, new Random(8)));
	}

	@Test
	void lateSingleValueWindow() {
		for (int seed = 0; seed < 50; seed++) {
			Plan p = late(1_000_025, 1_000_050.5, 1, new Random(seed));
			assertEquals(1_000_051, p.pressAtMs());
		}
	}

	@Test
	void lateCustomMinMaxRangeAndSingleValue() {
		int[] counts = new int[21]; // 20..40 inclusive

		for (int i = 0; i < 10_000; i++) {
			Plan p = late(1_000_030, 1_000_050.4, 20, 40, new Random(i));
			assertEquals(Mode.LATE, p.mode());
			assertEquals(1_000_070, p.windowLoMs());
			assertEquals(1_000_090, p.windowHiMs());
			assertTrue(p.pressAtMs() >= 1_000_070 && p.pressAtMs() <= 1_000_090, "press " + p.pressAtMs());
			counts[(int) (p.pressAtMs() - 1_000_070)]++;
		}

		for (int c : counts) {
			assertTrue(c > 250 && c < 750, "count " + c);
		}

		// Single exact lateness (min == max)
		for (int seed = 0; seed < 50; seed++) {
			Plan p = late(1_000_030, 1_000_050.4, 25, 25, new Random(seed));
			assertEquals(1_000_075, p.windowLoMs());
			assertEquals(1_000_075, p.windowHiMs());
			assertEquals(1_000_075, p.pressAtMs());
		}

		// Non-finite boundary respects lateMinMs..lateMaxMs
		Plan nf = late(1_000_030, Double.NaN, 15, 35, new Random(3));
		assertEquals(1_000_045, nf.windowLoMs());
		assertEquals(1_000_065, nf.windowHiMs());
	}

	@Test
	void settingsSanitizesAndSwapsReversedLateness() {
		JumpResetSettings reversed = new JumpResetSettings(true, 0.9, 0.6, 40, 15, 60, 70, 0, 20, 3.0, true, 1.78, false,
				false, 2.85, true, false, true, true, 0.92, 0.20, 30, 5, 130, 85, 0.08, 0.25).sanitized();
		assertEquals(15, reversed.lateMinMs());
		assertEquals(40, reversed.lateMaxMs());
		assertEquals(5, reversed.beelineLateMinMs());
		assertEquals(30, reversed.beelineLateMaxMs());
		assertEquals(85, reversed.surprisedLateMinMs());
		assertEquals(130, reversed.surprisedLateMaxMs());

		JumpResetSettings outOfBounds = new JumpResetSettings(true, 0.9, 0.6, -5, 500, 60, 70, 0, 20, 3.0, true, 1.78,
				false, false, 2.85, true, false, true, true, Double.NaN, 2.0, 0, 300, -10, 999, Double.NaN, 1.8)
				.sanitized();
		assertEquals(1, outOfBounds.lateMinMs());
		assertEquals(250, outOfBounds.lateMaxMs());
		assertEquals(0.92, outOfBounds.beelineSuccessChance(), 1e-9);
		assertEquals(1.0, outOfBounds.surprisedSuccessChance(), 1e-9);
		assertEquals(1, outOfBounds.beelineLateMinMs());
		assertEquals(250, outOfBounds.beelineLateMaxMs());
		assertEquals(1, outOfBounds.surprisedLateMinMs());
		assertEquals(250, outOfBounds.surprisedLateMaxMs());
		assertEquals(0.08, outOfBounds.delayBaitSuccessChance(), 1e-9);
		assertEquals(1.0, outOfBounds.baitJumpChance(), 1e-9);
	}
}
