package dev.lyn1.mymod.bot.jumpreset;

/**
 * Maps a combined {@code predictability} score in {@code [0, 1]} and the bot's {@link JumpResetSettings} to the
 * effective success chance and late-press window for one hit, using a 3-anchor curve:
 * <ul>
 * <li>{@code predictability == 1.0} (steady straight-on): {@code beelineSuccessChance} and
 * {@code beelineLateMinMs..beelineLateMaxMs}</li>
 * <li>{@code predictability == 0.5} (neutral fight): base {@code successChance} and {@code lateMinMs..lateMaxMs}</li>
 * <li>{@code predictability == 0.0} (erratic / surprised): {@code surprisedSuccessChance} and
 * {@code surprisedLateMinMs..surprisedLateMaxMs}</li>
 * </ul>
 * When {@code predictiveEnabled} is false, returns the base settings unchanged. When base {@code successChance} is
 * explicitly {@code 0.0} or {@code 1.0}, effective success stays {@code 0.0} or {@code 1.0} (so deterministic 0%/100%
 * test modes remain exact) while the late window still interpolates.
 */
public final class PredictiveModifier {
	public record Effective(
			boolean applied,
			double predictability,
			double baseSuccessChance,
			double effectiveSuccessChance,
			int effectiveLateMinMs,
			int effectiveLateMaxMs) {
	}

	private PredictiveModifier() {
	}

	public static Effective compute(JumpResetSettings cfg, double predictability) {
		return compute(cfg, predictability, 1.0, RhythmTracker.Score.NONE);
	}

	/**
	 * Combines Signal #1 (lateral FOV predictability, gated by visual warning) with Signal #2 (rhythm lock boost,
	 * chaotic/speedup penalties, and deliberate delay-bait throw-off) before mapping through the 3-anchor curve.
	 * Deliberate delay baits crash effective success toward {@code delayBaitSuccessChance} and pull {@code p -> 0.0}
	 * so the shared {@code surprisedLateMinMs..surprisedLateMaxMs} window is used.
	 */
	public static Effective compute(JumpResetSettings cfg, double lateralPredictability, double visFactor,
			RhythmTracker.Score rhythm) {
		JumpResetSettings s = cfg.sanitized();
		double p = clamp01(Double.isNaN(lateralPredictability) ? 0.5 : lateralPredictability);
		double vis = clamp01(Double.isNaN(visFactor) ? 0.0 : visFactor);
		RhythmTracker.Score r = rhythm == null ? RhythmTracker.Score.NONE : rhythm;

		double chaos = Double.isNaN(r.chaosFactor()) ? 1.0 : clamp01(r.chaosFactor());
		p = clamp01(p * chaos);
		p = clamp01(p + RhythmTracker.MAX_RHYTHM_BOOST * clamp01(r.rhythmBoost()) * vis);
		double bait = clamp01(r.baitSeverity());
		p = clamp01(p * (1.0 - bait));

		if (!s.predictiveEnabled()) {
			return new Effective(false, p, s.successChance(), s.successChance(), s.lateMinMs(), s.lateMaxMs());
		}

		double baseSuccess = s.successChance();
		double effSuccess;

		if (baseSuccess <= 0.0) {
			effSuccess = 0.0;
		} else if (baseSuccess >= 1.0) {
			effSuccess = 1.0;
		} else {
			double beelineAnchor = Math.max(baseSuccess, s.beelineSuccessChance());
			double surprisedAnchor = Math.min(baseSuccess, s.surprisedSuccessChance());

			if (p >= 0.5) {
				effSuccess = lerp(baseSuccess, beelineAnchor, (p - 0.5) * 2.0);
			} else {
				effSuccess = lerp(surprisedAnchor, baseSuccess, p * 2.0);
			}

			effSuccess = clamp01(effSuccess);

			if (bait > 0.0) {
				double baitFloor = Math.min(effSuccess, s.delayBaitSuccessChance());
				effSuccess = clamp01(lerp(effSuccess, baitFloor, bait));
			}
		}

		double lateMin;
		double lateMax;

		if (p >= 0.5) {
			double t = (p - 0.5) * 2.0;
			lateMin = lerp(s.lateMinMs(), s.beelineLateMinMs(), t);
			lateMax = lerp(s.lateMaxMs(), s.beelineLateMaxMs(), t);
		} else {
			double t = p * 2.0;
			lateMin = lerp(s.surprisedLateMinMs(), s.lateMinMs(), t);
			lateMax = lerp(s.surprisedLateMaxMs(), s.lateMaxMs(), t);
		}

		int effLateMin = clampInt((int) Math.round(lateMin), 1, JumpResetSettings.MAX_LATE_MS);
		int effLateMax = clampInt((int) Math.round(lateMax), 1, JumpResetSettings.MAX_LATE_MS);

		if (effLateMax < effLateMin) {
			int swap = effLateMin;
			effLateMin = effLateMax;
			effLateMax = swap;
		}

		return new Effective(true, p, baseSuccess, effSuccess, effLateMin, effLateMax);
	}

	private static double clamp01(double value) {
		return Double.isNaN(value) ? 0.0 : Math.max(0.0, Math.min(1.0, value));
	}

	private static double lerp(double a, double b, double t) {
		return a + (b - a) * t;
	}

	private static int clampInt(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}
}
