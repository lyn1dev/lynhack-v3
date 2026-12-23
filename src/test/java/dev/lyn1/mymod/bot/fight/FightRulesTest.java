package dev.lyn1.mymod.bot.fight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.lyn1.mymod.bot.fight.FightRules.BotState;
import dev.lyn1.mymod.bot.fight.FightRules.HitType;

class FightRulesTest {
	private static final FightSettings DEFAULTS = FightSettings.DEFAULTS;

	@Test
	void fullyChargedThreshold() {
		assertFalse(FightRules.fullyCharged(0.0F));
		assertFalse(FightRules.fullyCharged(0.9F));
		assertTrue(FightRules.fullyCharged(0.92F));
		assertTrue(FightRules.fullyCharged(Math.nextUp(0.9F)));
		assertTrue(FightRules.fullyCharged(1.0F));
	}

	@Test
	void sprintHitRules() {
		// On ground with vanilla gravity vy = -0.0784 counts as not falling.
		assertEquals(HitType.SPRINT,
				FightRules.hitType(new BotState(true, 1.0F, true, -0.0784, 0.0, false), DEFAULTS));
		// Airborne with vy >= 0.
		assertEquals(HitType.SPRINT,
				FightRules.hitType(new BotState(true, 1.0F, false, 0.0, 0.0, false), DEFAULTS));
		assertEquals(HitType.SPRINT,
				FightRules.hitType(new BotState(true, 1.0F, false, 0.25, 0.0, false), DEFAULTS));
		// Airborne and falling: cannot sprint hit, and serverSprinting never yields CRIT.
		assertNull(FightRules.hitType(new BotState(true, 1.0F, false, -0.05, 0.2, false), DEFAULTS));
		// Disabled by config.
		FightSettings noSprint = new FightSettings(true, false, true, 0, 5, 15, 55, 1, 10, 0.08, 0.2, 60, 70, true, false);
		assertNull(FightRules.hitType(new BotState(true, 1.0F, true, -0.0784, 0.0, false), noSprint));
		// Not charged.
		assertNull(FightRules.hitType(new BotState(true, 0.9F, true, -0.0784, 0.0, false), DEFAULTS));
	}

	@Test
	void critRulesEachFailureAlone() {
		BotState validCrit = new BotState(false, 1.0F, false, -0.08, 0.1, false);
		assertEquals(HitType.CRIT, FightRules.hitType(validCrit, DEFAULTS));

		// Server sprinting never yields CRIT.
		assertNull(FightRules.hitType(new BotState(true, 1.0F, false, -0.08, 0.1, false), DEFAULTS));
		// On ground.
		assertNull(FightRules.hitType(new BotState(false, 1.0F, true, -0.08, 0.1, false), DEFAULTS));
		// Vanilla ignores velocity: fallen > 0 but knocked upward mid-fall still crits.
		assertEquals(HitType.CRIT, FightRules.hitType(new BotState(false, 1.0F, false, 0.0, 0.1, false), DEFAULTS));
		assertEquals(HitType.CRIT, FightRules.hitType(new BotState(false, 1.0F, false, 0.3, 0.1, false), DEFAULTS));
		// Fall distance 0.
		assertNull(FightRules.hitType(new BotState(false, 1.0F, false, -0.08, 0.0, false), DEFAULTS));
		// Crit blocked (climbing, water, blindness, riding).
		assertNull(FightRules.hitType(new BotState(false, 1.0F, false, -0.08, 0.1, true), DEFAULTS));
		// Not fully charged.
		assertNull(FightRules.hitType(new BotState(false, 0.9F, false, -0.08, 0.1, false), DEFAULTS));
		// Crits disabled in config.
		FightSettings noCrit = new FightSettings(true, true, false, 0, 5, 15, 55, 1, 10, 0.08, 0.2, 60, 70, true, false);
		assertNull(FightRules.hitType(validCrit, noCrit));
	}

	@Test
	void noHitReasonMatchesHitType() {
		boolean[] bools = {false, true};
		float[] charges = {0.5F, 0.9F, 1.0F};
		double[] vys = {-0.1, 0.0, 0.2};
		double[] falls = {0.0, 0.2};
		FightSettings[] cfgs = {
			DEFAULTS,
			new FightSettings(true, false, true, 0, 5, 15, 55, 1, 10, 0.08, 0.2, 60, 70, true, false),
			new FightSettings(true, true, false, 0, 5, 15, 55, 1, 10, 0.08, 0.2, 60, 70, true, false),
			new FightSettings(true, false, false, 0, 5, 15, 55, 1, 10, 0.08, 0.2, 60, 70, true, false)
		};

		for (FightSettings cfg : cfgs) {
			for (boolean sprint : bools) {
				for (float charge : charges) {
					for (boolean onGround : bools) {
						for (double vy : vys) {
							for (double fall : falls) {
								for (boolean blocked : bools) {
									BotState s = new BotState(sprint, charge, onGround, vy, fall, blocked);
									HitType type = FightRules.hitType(s, cfg);
									String reason = FightRules.noHitReason(s, cfg);

									if (type != null) {
										assertNull(reason, "Expected null reason for " + s);
									} else {
										assertNotNull(reason, "Expected non-null reason for " + s);
									}
								}
							}
						}
					}
				}
			}
		}
	}

	@Test
	void steadyEntryTruthTable() {
		assertFalse(FightRules.steadyEntry(false, false, 1.0));
		assertFalse(FightRules.steadyEntry(false, true, 1.0));
		assertFalse(FightRules.steadyEntry(true, true, 1.0));
		assertFalse(FightRules.steadyEntry(true, false, 0.0));
		assertFalse(FightRules.steadyEntry(true, false, 0.7499));
		assertTrue(FightRules.steadyEntry(true, false, 0.75));
		assertTrue(FightRules.steadyEntry(true, false, 1.0));
	}

	@Test
	void reactionMsRangesAndPredictability() {
		double[] samples = {0.0, 0.5, 0.999};

		// Crit always stays in crit range.
		for (double r : samples) {
			long ms = FightRules.reactionMs(HitType.CRIT, false, 0.0, DEFAULTS, () -> r);
			assertTrue(ms >= DEFAULTS.critReactionMinMs() && ms <= DEFAULTS.critReactionMaxMs(),
					"crit ms=" + ms + " for r=" + r);
		}

		// Steady entry always stays in approach range.
		for (double r : samples) {
			long ms = FightRules.reactionMs(HitType.SPRINT, true, 0.9, DEFAULTS, () -> r);
			assertTrue(ms >= DEFAULTS.approachReactionMinMs() && ms <= DEFAULTS.approachReactionMaxMs(),
					"approach ms=" + ms + " for r=" + r);
		}

		// Non-steady: predictability 1.0 is near min, 0.0 is near max, always clamped to [sprintMin, sprintMax].
		long steadyMid = FightRules.reactionMs(HitType.SPRINT, false, 1.0, DEFAULTS, () -> 0.5);
		long erraticMid = FightRules.reactionMs(HitType.SPRINT, false, 0.0, DEFAULTS, () -> 0.5);
		assertEquals(DEFAULTS.sprintReactionMinMs(), steadyMid);
		assertEquals(DEFAULTS.sprintReactionMaxMs(), erraticMid);

		for (double p : new double[] {Double.NaN, -1.0, 0.0, 0.5, 1.0, 2.0}) {
			for (double r : samples) {
				long ms = FightRules.reactionMs(HitType.SPRINT, false, p, DEFAULTS, () -> r);
				assertTrue(ms >= DEFAULTS.sprintReactionMinMs() && ms <= DEFAULTS.sprintReactionMaxMs(),
						"sprint ms=" + ms + " for p=" + p + " r=" + r);
			}
		}
	}

	@Test
	void inMissBandBoundaries() {
		assertFalse(FightRules.inMissBand(2.999, 3.0, 0.2));
		assertTrue(FightRules.inMissBand(3.0, 3.0, 0.2));
		assertTrue(FightRules.inMissBand(3.199, 3.0, 0.2));
		assertFalse(FightRules.inMissBand(3.2, 3.0, 0.2));
		assertFalse(FightRules.inMissBand(Double.NaN, 3.0, 0.2));
		assertFalse(FightRules.inMissBand(Double.POSITIVE_INFINITY, 3.0, 0.2));
	}

	@Test
	void uniformBounds() {
		assertEquals(7L, FightRules.uniform(7, 7, () -> 0.0));
		assertEquals(7L, FightRules.uniform(7, 7, () -> 0.9999));
		assertEquals(10L, FightRules.uniform(10, 5, () -> 0.5));
		assertEquals(10L, FightRules.uniform(10, 20, () -> 0.0));
		assertEquals(15L, FightRules.uniform(10, 20, () -> 0.5));
		assertEquals(20L, FightRules.uniform(10, 20, () -> 0.9999));
	}

	@Test
	void sanitizedSwapsAndClamps() {
		FightSettings raw = new FightSettings(true, false, true, 120, -10, 999, 10, 30, 5, 1.5, -0.5, 2000, 0, true, true);
		FightSettings s = raw.sanitized();

		assertTrue(s.enabled());
		assertFalse(s.sprintHits());
		assertTrue(s.critHits());
		assertEquals(0, s.approachReactionMinMs());
		assertEquals(120, s.approachReactionMaxMs());
		assertEquals(10, s.sprintReactionMinMs());
		assertEquals(500, s.sprintReactionMaxMs());
		assertEquals(5, s.critReactionMinMs());
		assertEquals(30, s.critReactionMaxMs());
		assertEquals(1.0, s.missChance(), 0.0);
		assertEquals(0.0, s.missBand(), 0.0);
		assertEquals(1, s.holdMinMs());
		assertEquals(1000, s.holdMaxMs());
		assertTrue(s.logToFile());
		assertTrue(s.logToChat());

		FightSettings nanRaw = new FightSettings(true, true, true, 0, 5, 15, 55, 1, 10, Double.NaN, 2.5, 60, 70, true,
				false);
		FightSettings nanSanitized = nanRaw.sanitized();
		assertEquals(0.0, nanSanitized.missChance(), 0.0);
		assertEquals(1.0, nanSanitized.missBand(), 0.0);
	}
	@Test
	void firstHitNeedsGroundForSprintHits() {
		// First hit: rising mid-air while server-sprinting -> no sprint hit; on the ground -> sprint hit.
		assertNull(FightRules.hitType(new BotState(true, 1.0F, false, 0.25, 0.0, false, true), DEFAULTS));
		assertEquals(HitType.SPRINT,
				FightRules.hitType(new BotState(true, 1.0F, true, -0.0784, 0.0, false, true), DEFAULTS));
		assertEquals("first hit: no sprint hit in the air",
				FightRules.noHitReason(new BotState(true, 1.0F, false, 0.25, 0.0, false, true), DEFAULTS));
		// Not the first hit: mid-air rising sprint hit allowed again.
		assertEquals(HitType.SPRINT,
				FightRules.hitType(new BotState(true, 1.0F, false, 0.25, 0.0, false, false), DEFAULTS));
		// Crits are unaffected by the first-hit rule.
		assertEquals(HitType.CRIT,
				FightRules.hitType(new BotState(false, 1.0F, false, -0.1, 0.1, false, true), DEFAULTS));
		// Turning the rule off allows the mid-air sprint hit on the first hit.
		FightSettings off = new FightSettings(true, true, true, 0, 5, 15, 55, 1, 10, 0.08, 0.2, 60, 70, true, false,
				false, 4.5);
		assertEquals(HitType.SPRINT,
				FightRules.hitType(new BotState(true, 1.0F, false, 0.25, 0.0, false, true), off));
	}

	@Test
	void firstHitDistanceDefaultsAndClamp() {
		assertTrue(DEFAULTS.firstHitGroundOnly());
		assertEquals(4.5, DEFAULTS.firstHitDistance(), 0.0);
		FightSettings legacy = new FightSettings(true, true, true, 0, 5, 15, 55, 1, 10, 0.08, 0.2, 60, 70, true, false);
		assertEquals(4.5, legacy.firstHitDistance(), 0.0);
		FightSettings low = new FightSettings(true, true, true, 0, 5, 15, 55, 1, 10, 0.08, 0.2, 60, 70, true, false,
				true, 1.0).sanitized();
		assertEquals(3.0, low.firstHitDistance(), 0.0);
		FightSettings nan = new FightSettings(true, true, true, 0, 5, 15, 55, 1, 10, 0.08, 0.2, 60, 70, true, false,
				true, Double.NaN).sanitized();
		assertEquals(4.5, nan.firstHitDistance(), 0.0);
	}
	@Test
	void commitPlanUserExampleOne() {
		// Tick interval 1000..1050 (read at 1050). True at ms 13, reaction 21 -> ready 34, send in 35..49.
		for (double u : new double[] {0.0, 0.3, 0.5, 0.9, 0.9999}) {
			FightRules.CommitPlan plan = FightRules.planCommit(1013, 21, 1050.0, 50.0, u);
			assertNotNull(plan);
			assertEquals(1034, plan.readyMs());
			assertTrue(plan.commitMs() >= 1035 && plan.commitMs() <= 1049, "commit " + plan.commitMs());
			assertEquals(1050.0, plan.boundaryMs(), 0.0);
		}
		assertEquals(1049, FightRules.planCommit(1013, 21, 1050.0, 50.0, 0.0).commitMs());
		assertEquals(1035, FightRules.planCommit(1013, 21, 1050.0, 50.0, 0.9999).commitMs());
	}

	@Test
	void commitPlanUserExampleTwo() {
		// Reaction 0, true at ms 47: only 48 or 49, at least +1.
		assertEquals(1049, FightRules.planCommit(1047, 0, 1050.0, 50.0, 0.0).commitMs());
		assertEquals(1048, FightRules.planCommit(1047, 0, 1050.0, 50.0, 0.99).commitMs());
		// True at ms 48: only 49.
		assertEquals(1049, FightRules.planCommit(1048, 0, 1050.0, 50.0, 0.99).commitMs());
	}

	@Test
	void commitPlanCarriesIntoLaterTicks() {
		// True at ms 49 with reaction 0: no room (needs +1), so the next tick: 1050..1099, read at 1100.
		FightRules.CommitPlan plan = FightRules.planCommit(1049, 0, 1050.0, 50.0, 0.5);
		assertEquals(1100.0, plan.boundaryMs(), 0.0);
		assertTrue(plan.commitMs() >= 1050 && plan.commitMs() <= 1099);
		// True at ms 40, reaction 21 -> ready 1061 -> send in 1062..1099.
		plan = FightRules.planCommit(1040, 21, 1050.0, 50.0, 0.9999);
		assertEquals(1100.0, plan.boundaryMs(), 0.0);
		assertEquals(1062, plan.commitMs());
		// A reaction longer than a whole tick skips as many ticks as needed.
		plan = FightRules.planCommit(1010, 120, 1050.0, 50.0, 0.0);
		assertEquals(1150.0, plan.boundaryMs(), 0.0);
		assertEquals(1149, plan.commitMs());
		// Fractional boundary: the last ms the tick reads is floor(boundary) - 1.
		assertEquals(1049, FightRules.planCommit(1013, 0, 1050.4, 50.0, 0.0).commitMs());
		// No clock yet.
		assertNull(FightRules.planCommit(1013, 0, Double.NaN, 50.0, 0.5));
		assertNull(FightRules.planCommit(1013, 0, 1050.0, 0.0, 0.5));
	}

	@Test
	void commitPlanIsWeightedTowardTheEnd() {
		// Ready at ms 34 -> span 35..49. With u^2 weighting, half the sends land at ms 45 or later.
		int late = 0;
		int n = 10000;
		for (int i = 0; i < n; i++) {
			long c = FightRules.planCommit(1013, 21, 1050.0, 50.0, (i + 0.5) / n).commitMs();
			assertTrue(c >= 1035 && c <= 1049);
			if (c >= 1045) {
				late++;
			}
		}
		assertTrue(late >= n * 0.5, "late=" + late);
	}
}
