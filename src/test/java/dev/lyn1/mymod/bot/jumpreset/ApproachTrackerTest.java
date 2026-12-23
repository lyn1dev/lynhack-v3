package dev.lyn1.mymod.bot.jumpreset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ApproachTrackerTest {
	@Test
	void steadyStraightApproachScoresBeelineAtFarAndCloseRange() {
		// Far/mid approach: 4.5 -> 2.3 blocks straight ahead along +Z
		ApproachTracker far = new ApproachTracker();

		for (int t = 0; t < 10; t++) {
			double oz = 4.5 - t * 0.22;
			far.beginTick(t, 0.0, 0.0);
			far.recordPlayer(1, t, 0.0, oz, 0.0, 0.0, true);
		}

		ApproachTracker.Score sFar = far.evaluate(1, 10, 0.0, 2.3, 0.0, 0.0, true, 0.0);
		assertTrue(sFar.predictability() >= 0.90, "far beeline: " + sFar);
		assertEquals("beeline", sFar.label());
		assertEquals(0.0, sFar.lateralDegPerTick(), 1e-6);
		assertEquals(0, sFar.reversals());

		// Short close straight-on approach: 2.3 -> 1.7 blocks (distance itself is not penalized)
		ApproachTracker close = new ApproachTracker();

		for (int t = 0; t < 10; t++) {
			double oz = 2.3 - t * 0.06;
			close.beginTick(t, 0.0, 0.0);
			close.recordPlayer(2, t, 0.0, oz, 0.0, 0.0, true);
		}

		ApproachTracker.Score sClose = close.evaluate(2, 10, 0.0, 1.7, 0.0, 0.0, true, 0.0);
		assertTrue(sClose.predictability() >= 0.90, "close beeline: " + sClose);
		assertEquals("beeline", sClose.label());
	}

	@Test
	void packetJitterDoesNotCauseFalseOscillation() {
		// Packet-bunched beeline: 0.0, 0.56, 0.0, 0.56 along Z
		ApproachTracker bee = new ApproachTracker();
		double z = 5.0;

		for (int t = 0; t < 10; t++) {
			if (t % 2 == 1) {
				z -= 0.56;
			}

			bee.beginTick(t, 0.0, 0.0);
			bee.recordPlayer(1, t, 0.0, z, 0.0, 0.0, true);
		}

		ApproachTracker.Score sBee = bee.evaluate(1, 10, 0.0, z, 0.0, 0.0, true, 0.0);
		assertEquals(0.0, sBee.oscillationDegPerTick(), 1e-9);
		assertTrue(sBee.predictability() >= 0.90, "jittered beeline: " + sBee);
		assertEquals("beeline", sBee.label());

		// Packet-bunched smooth one-way strafe: 0.0, 0.44, 0.0, 0.44 along X
		ApproachTracker strafe = new ApproachTracker();
		double x = -1.0;

		for (int t = 0; t < 10; t++) {
			if (t % 2 == 1) {
				x += 0.44;
			}

			strafe.beginTick(t, 0.0, 0.0);
			strafe.recordPlayer(1, t, x, 2.8, 0.0, 0.0, true);
		}

		ApproachTracker.Score sStrafe = strafe.evaluate(1, 10, x, 2.8, 0.0, 0.0, true, 0.0);
		assertEquals(0.0, sStrafe.oscillationDegPerTick(), 1e-6);
		assertEquals(0, sStrafe.reversals());
	}

	@Test
	void botStrafingDoesNotPenalizeStraightOpponent() {
		ApproachTracker tracker = new ApproachTracker();
		double[] botXs = {0.0, 0.25, 0.0, -0.25, 0.0, 0.25, 0.0, -0.25, 0.0, 0.25};

		for (int t = 0; t < 10; t++) {
			double bx = botXs[t];
			double oz = 4.6 - t * 0.20;
			tracker.beginTick(t, bx, 0.0);
			tracker.recordPlayer(1, t, 0.0, oz, bx, 0.0, true);
		}

		ApproachTracker.Score s = tracker.evaluate(1, 10, 0.0, 2.6, 0.0, 0.0, true, 0.0);
		assertTrue(s.lateralDegPerTick() < 0.8, "lat=" + s.lateralDegPerTick());
		assertEquals(0, s.reversals());
		assertTrue(s.predictability() >= 0.90, "score=" + s);
		assertEquals("beeline", s.label());
	}

	@Test
	void smoothOneWayCircleStrafeScoresNeutral() {
		ApproachTracker tracker = new ApproachTracker();
		double r = 2.6;
		double dTheta = 0.22 / r;

		for (int t = 0; t < 10; t++) {
			double theta = -0.4 + t * dTheta;
			tracker.beginTick(t, 0.0, 0.0);
			tracker.recordPlayer(1, t, Math.sin(theta) * r, Math.cos(theta) * r, 0.0, 0.0, true);
		}

		ApproachTracker.Score s = tracker.evaluate(1, 10, Math.sin(-0.4 + 10 * dTheta) * r,
				Math.cos(-0.4 + 10 * dTheta) * r, 0.0, 0.0, true, 0.0);
		assertEquals(0, s.reversals());
		assertEquals("neutral", s.label());
		assertTrue(s.predictability() >= 0.40 && s.predictability() <= 0.72, "circle strafe: " + s);
	}

	@Test
	void erraticADStrafingScoresErraticAndScalesCloserHarder() {
		ApproachTracker mid = new ApproachTracker();
		ApproachTracker close = new ApproachTracker();
		double[] offsets = {0.0, 0.28, 0.56, 0.28, 0.0, -0.28, -0.56, -0.28, 0.0, 0.28};

		for (int t = 0; t < offsets.length; t++) {
			mid.beginTick(t, 0.0, 0.0);
			mid.recordPlayer(1, t, offsets[t], 2.4, 0.0, 0.0, true);
			close.beginTick(t, 0.0, 0.0);
			close.recordPlayer(1, t, offsets[t], 1.7, 0.0, 0.0, true);
		}

		ApproachTracker.Score sMid = mid.evaluate(1, 10, 0.56, 2.4, 0.0, 0.0, true, 0.0);
		ApproachTracker.Score sClose = close.evaluate(1, 10, 0.56, 1.7, 0.0, 0.0, true, 0.0);
		assertEquals("erratic", sMid.label());
		assertEquals("erratic", sClose.label());
		assertTrue(sMid.reversals() >= 2, "mid reversals=" + sMid.reversals());
		assertTrue(sClose.reversals() >= 2, "close reversals=" + sClose.reversals());
		assertTrue(sMid.predictability() <= 0.20, "mid: " + sMid);
		assertTrue(sClose.predictability() <= 0.20, "close: " + sClose);
		assertTrue(sClose.lateralDegPerTick() > sMid.lateralDegPerTick(),
				"close lat " + sClose.lateralDegPerTick() + " should exceed mid " + sMid.lateralDegPerTick());
	}

	@Test
	void blindsidePopInScoresSurprised() {
		ApproachTracker tracker = new ApproachTracker();

		for (int t = 0; t < 10; t++) {
			tracker.beginTick(t, 0.0, 0.0);
			tracker.recordPlayer(1, t, 0.0, 4.0 - t * 0.15, 0.0, 0.0, t == 9);
		}

		ApproachTracker.Score sOneVis = tracker.evaluate(1, 10, 0.0, 2.5, 0.0, 0.0, true, 0.0);
		assertEquals("surprised", sOneVis.label());
		assertEquals(1, sOneVis.visibleTicks());
		assertTrue(sOneVis.predictability() <= 0.20, "one vis tick: " + sOneVis);

		ApproachTracker zeroVis = new ApproachTracker();

		for (int t = 0; t < 10; t++) {
			zeroVis.beginTick(t, 0.0, 0.0);
			zeroVis.recordPlayer(1, t, 0.0, 4.0 - t * 0.15, 0.0, 0.0, false);
		}

		ApproachTracker.Score sZero = zeroVis.evaluate(1, 10, 0.0, 2.5, 0.0, 0.0, true, 0.0);
		assertEquals("surprised", sZero.label());
		assertEquals(0.0, sZero.predictability(), 1e-9);
	}

	@Test
	void peripheralYawOffsetReducesPredictability() {
		ApproachTracker tracker = new ApproachTracker();

		for (int t = 0; t < 10; t++) {
			tracker.beginTick(t, 0.0, 0.0);
			tracker.recordPlayer(1, t, 0.0, 4.0 - t * 0.15, 0.0, 0.0, true);
		}

		ApproachTracker.Score center = tracker.evaluate(1, 10, 0.0, 2.5, 0.0, 0.0, true, 0.0);
		ApproachTracker.Score wide = tracker.evaluate(1, 10, 0.0, 2.5, 0.0, 0.0, true, 45.0);
		assertTrue(wide.predictability() < center.predictability() - 0.25,
				"wide " + wide.predictability() + " vs center " + center.predictability());
	}

	@Test
	void teleportPruningMultiPlayerAndClear() {
		ApproachTracker tracker = new ApproachTracker();

		for (int t = 0; t < 10; t++) {
			tracker.beginTick(t, 0.0, 0.0);
			tracker.recordPlayer(1, t, 0.0, 4.0 - t * 0.15, 0.0, 0.0, true);
			tracker.recordPlayer(2, t, 1.0, 4.0 - t * 0.15, 0.0, 0.0, true);
		}

		assertEquals(2, tracker.trackedCount());

		// Attacker teleport on live evaluation returns empty surprised score.
		ApproachTracker.Score tp = tracker.evaluate(1, 10, 0.0, 9.0, 0.0, 0.0, true, 0.0);
		assertEquals(0.0, tp.predictability(), 1e-9);
		assertEquals("surprised", tp.label());

		// Stale player pruned after > 40 ticks.
		tracker.beginTick(55, 0.0, 0.0);
		tracker.recordPlayer(2, 55, 1.0, 2.5, 0.0, 0.0, true);
		tracker.pruneStale(55);
		assertEquals(1, tracker.trackedCount());

		// Bot teleport clears all tracks.
		tracker.beginTick(56, 10.0, 0.0);
		assertEquals(0, tracker.trackedCount());

		tracker.recordPlayer(3, 56, 10.0, 2.5, 10.0, 0.0, true);
		assertEquals(1, tracker.trackedCount());
		tracker.clear();
		assertEquals(0, tracker.trackedCount());
	}
}
