package dev.lyn1.mymod.bot.jumpreset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PredictiveModifierTest {
	@Test
	void disabledReturnsBaseValuesUnchanged() {
		JumpResetSettings cfg = JumpResetSettings.DEFAULTS.withPredictive(false, 0.95, 0.15, 1, 20, 90, 140);
		PredictiveModifier.Effective e = PredictiveModifier.compute(cfg, 0.0);
		assertFalse(e.applied());
		assertEquals(cfg.successChance(), e.effectiveSuccessChance(), 1e-9);
		assertEquals(cfg.lateMinMs(), e.effectiveLateMinMs());
		assertEquals(cfg.lateMaxMs(), e.effectiveLateMaxMs());
	}

	@Test
	void threeAnchorsAndMidpointsInterpolateSmoothly() {
		JumpResetSettings cfg = JumpResetSettings.DEFAULTS;

		PredictiveModifier.Effective bee = PredictiveModifier.compute(cfg, 1.0);
		assertTrue(bee.applied());
		assertEquals(0.92, bee.effectiveSuccessChance(), 1e-9);
		assertEquals(1, bee.effectiveLateMinMs());
		assertEquals(35, bee.effectiveLateMaxMs());

		PredictiveModifier.Effective neutral = PredictiveModifier.compute(cfg, 0.5);
		assertEquals(0.60, neutral.effectiveSuccessChance(), 1e-9);
		assertEquals(1, neutral.effectiveLateMinMs());
		assertEquals(50, neutral.effectiveLateMaxMs());

		PredictiveModifier.Effective sur = PredictiveModifier.compute(cfg, 0.0);
		assertEquals(0.20, sur.effectiveSuccessChance(), 1e-9);
		assertEquals(80, sur.effectiveLateMinMs());
		assertEquals(120, sur.effectiveLateMaxMs());

		PredictiveModifier.Effective hiMid = PredictiveModifier.compute(cfg, 0.75);
		assertEquals(0.76, hiMid.effectiveSuccessChance(), 1e-9);
		assertEquals(1, hiMid.effectiveLateMinMs());
		assertEquals(43, hiMid.effectiveLateMaxMs());

		PredictiveModifier.Effective loMid = PredictiveModifier.compute(cfg, 0.25);
		assertEquals(0.40, loMid.effectiveSuccessChance(), 1e-9);
		assertEquals(41, loMid.effectiveLateMinMs());
		assertEquals(85, loMid.effectiveLateMaxMs());
	}

	@Test
	void deterministicZeroAndOneBaseSuccessStayExactWhileLateWindowInterpolates() {
		JumpResetSettings zero = JumpResetSettings.DEFAULTS.withChances(1.0, 0.0);
		PredictiveModifier.Effective zSur = PredictiveModifier.compute(zero, 0.0);
		assertEquals(0.0, zSur.effectiveSuccessChance(), 1e-9);
		assertEquals(80, zSur.effectiveLateMinMs());
		assertEquals(120, zSur.effectiveLateMaxMs());

		PredictiveModifier.Effective zBee = PredictiveModifier.compute(zero, 1.0);
		assertEquals(0.0, zBee.effectiveSuccessChance(), 1e-9);
		assertEquals(1, zBee.effectiveLateMinMs());
		assertEquals(35, zBee.effectiveLateMaxMs());

		JumpResetSettings one = JumpResetSettings.DEFAULTS.withChances(1.0, 1.0);
		assertEquals(1.0, PredictiveModifier.compute(one, 0.0).effectiveSuccessChance(), 1e-9);
		assertEquals(1.0, PredictiveModifier.compute(one, 1.0).effectiveSuccessChance(), 1e-9);
	}

	@Test
	void baseDoesNotInvertAnchorsAndClampsSafely() {
		JumpResetSettings highBase = JumpResetSettings.DEFAULTS.withChances(0.9, 0.95);
		assertEquals(0.95, PredictiveModifier.compute(highBase, 1.0).effectiveSuccessChance(), 1e-9);

		JumpResetSettings lowBase = JumpResetSettings.DEFAULTS.withChances(0.9, 0.15);
		assertEquals(0.15, PredictiveModifier.compute(lowBase, 0.0).effectiveSuccessChance(), 1e-9);

		// NaN treated as 0.5 neutral.
		PredictiveModifier.Effective nan = PredictiveModifier.compute(JumpResetSettings.DEFAULTS, Double.NaN);
		assertEquals(0.5, nan.predictability(), 1e-9);
		assertEquals(0.60, nan.effectiveSuccessChance(), 1e-9);

		// Reversed and > 250 ms late anchors sanitized and clamped.
		JumpResetSettings wild = JumpResetSettings.DEFAULTS.withPredictive(true, 1.5, -0.5, 40, 10, 400, 90);
		PredictiveModifier.Effective wBee = PredictiveModifier.compute(wild, 1.0);
		assertEquals(1.0, wBee.effectiveSuccessChance(), 1e-9);
		assertEquals(10, wBee.effectiveLateMinMs());
		assertEquals(40, wBee.effectiveLateMaxMs());

		PredictiveModifier.Effective wSur = PredictiveModifier.compute(wild, 0.0);
		assertEquals(0.0, wSur.effectiveSuccessChance(), 1e-9);
		assertEquals(90, wSur.effectiveLateMinMs());
		assertEquals(250, wSur.effectiveLateMaxMs());
	}

	@Test
	void rhythmBoostChaosAndDelayBaitCombineWithSignalOne() {
		JumpResetSettings cfg = JumpResetSettings.DEFAULTS;

		// Good rhythm boosts a peripheral approach up toward the beeline anchor (gated by visFactor).
		RhythmTracker.Score locked = new RhythmTracker.Score("locked", 3, 750, 750, 10, 150, 150, 1.0, 1.0, 1.0, 0.0);
		PredictiveModifier.Effective boosted = PredictiveModifier.compute(cfg, 0.78, 1.0, locked);
		PredictiveModifier.Effective unboosted = PredictiveModifier.compute(cfg, 0.78, 1.0, RhythmTracker.Score.NONE);
		PredictiveModifier.Effective blind = PredictiveModifier.compute(cfg, 0.78, 0.0, locked);
		assertTrue(boosted.effectiveSuccessChance() > unboosted.effectiveSuccessChance() + 0.08);
		assertEquals(unboosted.effectiveSuccessChance(), blind.effectiveSuccessChance(), 1e-9);

		// Chaotic cadence reduces predictability.
		RhythmTracker.Score chaotic = new RhythmTracker.Score("chaotic", 3, 1150, 700, 250, 50, 50, 0.0, 0.0, 0.65, 0.0);
		PredictiveModifier.Effective ch = PredictiveModifier.compute(cfg, 1.0, 1.0, chaotic);
		assertTrue(ch.effectiveSuccessChance() < 0.75, "chaotic=" + ch.effectiveSuccessChance());

		// Full delay bait crashes a straight-on 0.92 approach straight to 0.08 and shares surprised 80..120 ms window.
		RhythmTracker.Score bait = new RhythmTracker.Score("delay-bait", 3, 1150, 700, 15, 550, 100, 1.0, 0.0, 1.0, 1.0);
		PredictiveModifier.Effective b = PredictiveModifier.compute(cfg, 1.0, 1.0, bait);
		assertEquals(0.0, b.predictability(), 1e-9);
		assertEquals(0.08, b.effectiveSuccessChance(), 1e-9);
		assertEquals(80, b.effectiveLateMinMs());
		assertEquals(120, b.effectiveLateMaxMs());

		// Deterministic 0% and 100% remain exact under delay bait.
		assertEquals(0.0, PredictiveModifier.compute(cfg.withChances(1.0, 0.0), 1.0, 1.0, bait).effectiveSuccessChance(), 1e-9);
		assertEquals(1.0, PredictiveModifier.compute(cfg.withChances(1.0, 1.0), 1.0, 1.0, bait).effectiveSuccessChance(), 1e-9);
	}
}
