package dev.lyn1.mymod.bot.jumpreset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;

import org.junit.jupiter.api.Test;

class RhythmTrackerTest {
	private static void advanceClickable(RhythmTracker rt, int id, double startMs, double endMs,
			boolean inReach, boolean facing, boolean usingItem, boolean visible) {
		for (double t = startMs + 50.0; t <= endMs + 1e-6; t += 50.0) {
			rt.tickPlayer(id, t, inReach, facing, usingItem, visible, false, 0);
		}
	}

	@Test
	void humanJitterWithin200msStaysConsistentAndBoosts() {
		RhythmTracker rt = new RhythmTracker();
		double[] hitTimes = {1000.0, 1650.0, 2460.0, 3130.0, 3920.0}; // 650, 810, 670, 790 ms
		RhythmTracker.Score last = RhythmTracker.Score.NONE;

		for (int i = 0; i < hitTimes.length; i++) {
			if (i > 0) {
				advanceClickable(rt, 1, hitTimes[i - 1], hitTimes[i] - 50.0, true, true, false, true);
			}

			last = rt.recordHit(1, hitTimes[i]);
		}

		assertEquals(1.0, last.rhythmLock(), 1e-6);
		assertEquals(0.0, last.baitSeverity(), 1e-9);
		assertTrue(last.rhythmBoost() > 0.0, "expected boost: " + last);
		assertEquals("locked", last.label());
	}

	@Test
	void deliberate300msPlusDelayCrashesRhythm() {
		RhythmTracker rt = new RhythmTracker();
		double t = 1000.0;
		rt.recordHit(1, t);

		for (int i = 0; i < 3; i++) {
			double next = t + 700.0;
			advanceClickable(rt, 1, t, next - 50.0, true, true, false, true);
			rt.recordHit(1, next);
			t = next;
		}

		// Deliberate delay: stays clickable in reach until 1100 ms later (~500 ms hesitation, ~400 ms excess).
		double delayed = t + 1100.0;
		advanceClickable(rt, 1, t, delayed - 50.0, true, true, false, true);
		RhythmTracker.Score bait = rt.recordHit(1, delayed);
		assertEquals("delay-bait", bait.label());
		assertEquals(1.0, bait.baitSeverity(), 1e-6);
		assertEquals(0.0, bait.rhythmBoost(), 1e-9);
	}

	@Test
	void outOfReachSpacingGapDoesNotFalseTriggerDelay() {
		RhythmTracker rt = new RhythmTracker();
		double t = 1000.0;
		rt.recordHit(1, t);

		for (int i = 0; i < 3; i++) {
			double next = t + 700.0;
			advanceClickable(rt, 1, t, next - 50.0, true, true, false, true);
			rt.recordHit(1, next);
			t = next;
		}

		// Knocked back out of reach for 1100 ms, then re-enters reach and immediately hits.
		advanceClickable(rt, 1, t, t + 1050.0, false, true, false, true);
		rt.tickPlayer(1, t + 1100.0, true, true, false, true, false, 0);
		RhythmTracker.Score spacing = rt.recordHit(1, t + 1150.0);
		assertTrue(spacing.hesitationMs() <= 105.0, "hes=" + spacing.hesitationMs());
		assertEquals(0.0, spacing.baitSeverity(), 1e-9);
	}

	@Test
	void whiffResetsHesitationButHitTickSwingDoesNot() {
		RhythmTracker rt = new RhythmTracker();
		double t = 1000.0;
		rt.recordHit(1, t);

		for (int i = 0; i < 2; i++) {
			double next = t + 700.0;
			advanceClickable(rt, 1, t, next - 50.0, true, true, false, true);
			rt.recordHit(1, next);
			t = next;
		}

		// Whiff at t + 800 ms, wait 150 ms so it commits, then hit at t + 1450 ms (cooldown restarted after whiff).
		advanceClickable(rt, 1, t, t + 750.0, true, true, false, true);
		rt.tickPlayer(1, t + 800.0, true, true, false, true, true, 0);
		rt.tickPlayer(1, t + 850.0, true, true, false, true, true, 1);
		rt.tickPlayer(1, t + 900.0, true, true, false, true, true, 2);
		advanceClickable(rt, 1, t + 900.0, t + 1400.0, true, true, false, true);
		RhythmTracker.Score afterWhiff = rt.recordHit(1, t + 1450.0);
		assertTrue(afterWhiff.hesitationMs() <= 105.0, "hes after whiff=" + afterWhiff.hesitationMs());
		assertEquals(0.0, afterWhiff.baitSeverity(), 1e-9);

		// A swing on the hit tick itself must NOT wipe accumulated hesitation before recordHit.
		RhythmTracker rt2 = new RhythmTracker();
		double t2 = 1000.0;
		rt2.recordHit(1, t2);
		for (int i = 0; i < 2; i++) {
			double next = t2 + 700.0;
			advanceClickable(rt2, 1, t2, next - 50.0, true, true, false, true);
			rt2.recordHit(1, next);
			t2 = next;
		}
		advanceClickable(rt2, 1, t2, t2 + 1000.0, true, true, false, true);
		rt2.tickPlayer(1, t2 + 1050.0, true, true, false, true, true, 0);
		RhythmTracker.Score hitSwing = rt2.recordHit(1, t2 + 1070.0);
		assertTrue(hitSwing.hesitationMs() >= 400.0, "hit swing wiped hes: " + hitSwing.hesitationMs());
		assertEquals("delay-bait", hitSwing.label());
	}

	@Test
	void usingItemOrFacingAwayDoesNotAccumulateHesitation() {
		RhythmTracker rt = new RhythmTracker();
		double t = 1000.0;
		rt.recordHit(1, t);
		advanceClickable(rt, 1, t, t + 650.0, true, true, false, true);
		rt.recordHit(1, t + 700.0);
		t += 700.0;
		advanceClickable(rt, 1, t, t + 650.0, true, true, false, true);
		rt.recordHit(1, t + 700.0);
		t += 700.0;

		advanceClickable(rt, 1, t, t + 1050.0, true, true, true, true);
		RhythmTracker.Score eat = rt.recordHit(1, t + 1100.0);
		assertEquals(0.0, eat.hesitationMs(), 1e-6);

		t += 1100.0;
		advanceClickable(rt, 1, t, t + 1050.0, true, false, false, true);
		RhythmTracker.Score away = rt.recordHit(1, t + 1100.0);
		assertEquals(0.0, away.hesitationMs(), 1e-6);
	}

	@Test
	void chaoticCadenceAndSuddenSpeedupPenalizePredictability() {
		RhythmTracker chaotic = new RhythmTracker();
		double[] cTimes = {1000.0, 1630.0, 2810.0, 3460.0, 4680.0}; // 630, 1180, 650, 1220
		RhythmTracker.Score cScore = RhythmTracker.Score.NONE;

		for (int i = 0; i < cTimes.length; i++) {
			if (i > 0) {
				advanceClickable(chaotic, 1, cTimes[i - 1], cTimes[i] - 50.0, true, true, false, true);
			}

			cScore = chaotic.recordHit(1, cTimes[i]);
		}

		assertEquals("chaotic", cScore.label());
		assertTrue(cScore.chaosFactor() < 0.75, "chaos=" + cScore);

		RhythmTracker fast = new RhythmTracker();
		double t = 1000.0;
		fast.recordHit(1, t);

		for (int i = 0; i < 3; i++) {
			double next = t + 950.0;
			advanceClickable(fast, 1, t, next - 50.0, true, true, false, true);
			fast.recordHit(1, next);
			t = next;
		}

		advanceClickable(fast, 1, t, t + 580.0, true, true, false, true);
		RhythmTracker.Score speedup = fast.recordHit(1, t + 630.0);
		assertEquals("speedup", speedup.label());
		assertEquals(0.65, speedup.chaosFactor(), 1e-9);
	}

	@Test
	void earlyBaitJumpRequiresFourConsistentHitsAndIsOneShot() {
		RhythmTracker rt = new RhythmTracker();
		Random rng = new Random(1);
		double t = 1000.0;
		rt.recordHit(1, t);

		// Hits 2 and 3 (only 3 hits total) must NOT trigger bait-jump.
		for (int i = 0; i < 2; i++) {
			double next = t + 750.0;
			advanceClickable(rt, 1, t, next - 50.0, true, true, false, true);
			rt.recordHit(1, next);
			t = next;
		}

		advanceClickable(rt, 1, t, t + 900.0, true, true, false, true);
		assertNull(rt.checkBaitJump(1, t + 900.0, rng, 1.0));

		// Hit 4 completes 4 consistent hits (3 intervals of 750 ms).
		rt.recordHit(1, t + 750.0);
		t += 750.0;
		advanceClickable(rt, 1, t, t + 850.0, true, true, false, true);
		RhythmTracker.BaitJump bj = rt.checkBaitJump(1, t + 850.0, rng, 1.0);
		assertNotNull(bj);
		assertEquals(4, bj.streakHits());

		// One-shot per exchange: second check before next hit returns null.
		assertNull(rt.checkBaitJump(1, t + 900.0, rng, 1.0));

		// Inconsistent last 3 intervals (range > 200 ms) must NOT trigger bait-jump.
		RhythmTracker uneven = new RhythmTracker();
		double[] uTimes = {1000.0, 1650.0, 2550.0, 3200.0}; // 650, 900, 650 -> range 250 > 200
		for (int i = 0; i < uTimes.length; i++) {
			if (i > 0) {
				advanceClickable(uneven, 1, uTimes[i - 1], uTimes[i] - 50.0, true, true, false, true);
			}
			uneven.recordHit(1, uTimes[i]);
		}
		advanceClickable(uneven, 1, 3200.0, 4100.0, true, true, false, true);
		assertNull(uneven.checkBaitJump(1, 4100.0, rng, 1.0));
	}

	@Test
	void dedupDisengagePruneAndClear() {
		RhythmTracker rt = new RhythmTracker();
		RhythmTracker.Score first = rt.recordHit(1, 1000.0);
		RhythmTracker.Score dup = rt.recordHit(1, 1040.0);
		assertEquals(first, dup);

		// Delayed duplicate across a >100 ms frame hitch (still < MIN_VALID_INTERVAL_MS) still deduplicates.
		RhythmTracker.Score slowDup = rt.recordHit(1, 1250.0);
		assertEquals(first, slowDup);

		rt.recordHit(1, 1750.0);
		// Disengage > 3500 ms resets streak.
		RhythmTracker.Score reset = rt.recordHit(1, 6000.0);
		assertEquals("none", reset.label());
		assertEquals(0, reset.priorHits());

		rt.pruneStale(25_000.0);
		assertEquals(0, rt.trackedCount());

		rt.recordHit(2, 26_000.0);
		assertEquals(1, rt.trackedCount());
		rt.clear();
		assertEquals(0, rt.trackedCount());
	}

	@Test
	void singleHit200msJitterDoesNotTriggerDelayBait() {
		RhythmTracker rt = new RhythmTracker();
		double t = 1000.0;
		rt.recordHit(1, t);

		for (int i = 0; i < 3; i++) {
			double next = t + 700.0;
			advanceClickable(rt, 1, t, next - 50.0, true, true, false, true);
			rt.recordHit(1, next);
			t = next;
		}

		// +200 ms jitter (900 ms interval, ~300 ms hes vs ~100 ms median -> ~200 ms excess) must stay non-bait.
		double jittered = t + 900.0;
		advanceClickable(rt, 1, t, jittered - 50.0, true, true, false, true);
		RhythmTracker.Score s = rt.recordHit(1, jittered);
		assertEquals(0.0, s.baitSeverity(), 1e-9);
		assertTrue(!"delay-bait".equals(s.label()), "unexpected label: " + s);
	}

	@Test
	void varyingHesitationWithSteadyIntervalsStaysConsistent() {
		RhythmTracker rt = new RhythmTracker();
		double t = 1000.0;
		rt.recordHit(1, t);

		// Hit 2: steady 1250 ms interval, but spent 400 ms out of reach (hes = 250 ms).
		advanceClickable(rt, 1, t, t + 950.0, false, true, false, true);
		advanceClickable(rt, 1, t + 950.0, t + 1200.0, true, true, false, true);
		t += 1250.0;
		rt.recordHit(1, t);

		// Hit 3: steady 1250 ms interval, stood in reach the whole time (hes = 650 ms).
		advanceClickable(rt, 1, t, t + 1200.0, true, true, false, true);
		t += 1250.0;
		rt.recordHit(1, t);

		// Hit 4: steady 1250 ms interval -> must stay locked, not chaotic.
		advanceClickable(rt, 1, t, t + 1200.0, true, true, false, true);
		RhythmTracker.Score s = rt.recordHit(1, t + 1250.0);
		assertEquals("locked", s.label());
		assertEquals(1.0, s.rhythmLock(), 1e-6);
		assertEquals(1.0, s.chaosFactor(), 1e-9);
	}
}
