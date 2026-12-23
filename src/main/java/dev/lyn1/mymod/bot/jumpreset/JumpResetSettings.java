package dev.lyn1.mymod.bot.jumpreset;

/**
 * The jump-reset settings the bot uses, as one immutable snapshot (read from the config screen's values once per tick).
 *
 * @param enabled          jump resets on or off
 * @param attemptChance    chance (0..1) that the bot tries to jump-reset a sprint hit that passed every check
 * @param successChance    chance (0..1) that an attempt is on time; the others press jump a little too late (a failed
 *                         jump reset), see lateMinMs/lateMaxMs
 * @param lateMinMs        how late a failed attempt presses jump, at least: uniformly lateMinMs..lateMaxMs ms after the
 *                         last ms the target tick can still see
 * @param lateMaxMs        how late a failed attempt presses jump, at most: uniformly lateMinMs..lateMaxMs ms after the
 *                         last ms the target tick can still see, so the press lands on a later tick (the bot is in the
 *                         air)
 * @param holdMinMs        shortest time the jump key is held, in ms
 * @param holdMaxMs        longest time the jump key is held, in ms
 * @param extraMarginMs    ms taken off the end of the random press window (0 = the last ms the tick can still see)
 * @param burstWindowMs    longest time from the knockback sound to the velocity packet that still counts as one hit
 * @param soundMaxDistance most blocks between the knockback sound and the attacker's position
 * @param useExactFov      FOV from the game renderer's eased FOV modifier (true) or from the player's modifier (false)
 * @param aspectRatio      width / height used for the FOV check when there is no usable game window
 * @param useLineOfSight   also require a clear line of sight to the attacker
 * @param skipStunHits     do not jump-reset a stun hit: a hit from an attacker the bot could not hit back right now, even
 *                         with perfect aim (see {@link ReachCheck})
 * @param stunHitDistance  the stun-hit check's reach in blocks (capped at the bot's real reach, 3.0): a hit is a stun hit
 *                         when no aim line reaches the attacker's hitbox within this distance of the eye
 * @param logToFile              write logs/mymod-jumpreset.log and logs/mymod-jumpreset.csv
 * @param logToChat              also show a one-line result in the bot's chat
 * @param logRejections          also log hits that were not jump-reset, with the reason
 * @param predictiveEnabled      adjust success chance and late window dynamically from lateral FOV predictability
 * @param beelineSuccessChance   success-chance anchor (0..1) when predictability == 1.0 (steady straight-on)
 * @param surprisedSuccessChance success-chance anchor (0..1) when predictability == 0.0 (erratic / surprised)
 * @param beelineLateMinMs       minimum lateness (ms) anchor when predictability == 1.0
 * @param beelineLateMaxMs       maximum lateness (ms) anchor when predictability == 1.0
 * @param surprisedLateMinMs     minimum lateness (ms) anchor when predictability == 0.0
 * @param surprisedLateMaxMs     maximum lateness (ms) anchor when predictability == 0.0
 * @param delayBaitSuccessChance floor success chance (0..1) when caught by a deliberate delay bait (shares surprised late sliders)
 * @param baitJumpChance         chance (0..1) to pre-jump early when a locked 4+ hit rhythm is deliberately delayed in reach
 */
public record JumpResetSettings(boolean enabled, double attemptChance, double successChance, int lateMinMs,
		int lateMaxMs, int holdMinMs, int holdMaxMs, int extraMarginMs, int burstWindowMs, double soundMaxDistance,
		boolean useExactFov, double aspectRatio, boolean useLineOfSight, boolean skipStunHits, double stunHitDistance,
		boolean logToFile, boolean logToChat, boolean logRejections, boolean predictiveEnabled,
		double beelineSuccessChance, double surprisedSuccessChance, int beelineLateMinMs, int beelineLateMaxMs,
		int surprisedLateMinMs, int surprisedLateMaxMs, double delayBaitSuccessChance, double baitJumpChance) {
	/** Upper clamp (ms) for all late-press bounds (normal, beeline, and surprised). */
	public static final int MAX_LATE_MS = 250;

	public static final JumpResetSettings DEFAULTS = new JumpResetSettings(true, 0.9, 0.6, 1, 50, 60, 70, 0, 20, 3.0,
			true, 16.0 / 9.0, false, false, 2.85, true, false, true, true, 0.92, 0.20, 1, 35, 80, 120, 0.08, 0.25);

	/**
	 * A copy with every value in a usable range: chances 0..1, late min/max pairs 1..{@link #MAX_LATE_MS} with
	 * min &lt;= max (swapped if reversed), holds 1..1000 ms with min &lt;= max (swapped if reversed), extraMarginMs
	 * 0..50, burstWindowMs 1..1000, soundMaxDistance 0..64, aspectRatio 0.1..10, stunHitDistance 2.5..3. NaN doubles
	 * become the default.
	 */
	public JumpResetSettings sanitized() {
		int lateLo = clamp(lateMinMs, 1, MAX_LATE_MS);
		int lateHi = clamp(lateMaxMs, 1, MAX_LATE_MS);

		if (lateHi < lateLo) {
			int swap = lateLo;
			lateLo = lateHi;
			lateHi = swap;
		}

		int beeLateLo = clamp(beelineLateMinMs, 1, MAX_LATE_MS);
		int beeLateHi = clamp(beelineLateMaxMs, 1, MAX_LATE_MS);

		if (beeLateHi < beeLateLo) {
			int swap = beeLateLo;
			beeLateLo = beeLateHi;
			beeLateHi = swap;
		}

		int surLateLo = clamp(surprisedLateMinMs, 1, MAX_LATE_MS);
		int surLateHi = clamp(surprisedLateMaxMs, 1, MAX_LATE_MS);

		if (surLateHi < surLateLo) {
			int swap = surLateLo;
			surLateLo = surLateHi;
			surLateHi = swap;
		}

		int lo = clamp(holdMinMs, 1, 1000);
		int hi = clamp(holdMaxMs, 1, 1000);

		if (hi < lo) {
			int swap = lo;
			lo = hi;
			hi = swap;
		}

		return new JumpResetSettings(enabled, clamp(attemptChance, 0, 1, DEFAULTS.attemptChance),
				clamp(successChance, 0, 1, DEFAULTS.successChance), lateLo, lateHi, lo, hi,
				clamp(extraMarginMs, 0, 50), clamp(burstWindowMs, 1, 1000),
				clamp(soundMaxDistance, 0, 64, DEFAULTS.soundMaxDistance), useExactFov,
				clamp(aspectRatio, 0.1, 10, DEFAULTS.aspectRatio), useLineOfSight, skipStunHits,
				clamp(stunHitDistance, 2.5, 3, DEFAULTS.stunHitDistance), logToFile, logToChat, logRejections,
				predictiveEnabled, clamp(beelineSuccessChance, 0, 1, DEFAULTS.beelineSuccessChance),
				clamp(surprisedSuccessChance, 0, 1, DEFAULTS.surprisedSuccessChance), beeLateLo, beeLateHi,
				surLateLo, surLateHi, clamp(delayBaitSuccessChance, 0, 1, DEFAULTS.delayBaitSuccessChance),
				clamp(baitJumpChance, 0, 1, DEFAULTS.baitJumpChance));
	}

	/** A copy with other attempt and success chances (the self-test). */
	public JumpResetSettings withChances(double attempt, double success) {
		return new JumpResetSettings(enabled, attempt, success, lateMinMs, lateMaxMs, holdMinMs, holdMaxMs, extraMarginMs,
				burstWindowMs, soundMaxDistance, useExactFov, aspectRatio, useLineOfSight, skipStunHits, stunHitDistance,
				logToFile, logToChat, logRejections, predictiveEnabled, beelineSuccessChance, surprisedSuccessChance,
				beelineLateMinMs, beelineLateMaxMs, surprisedLateMinMs, surprisedLateMaxMs, delayBaitSuccessChance,
				baitJumpChance);
	}

	/** A copy with the stun-hit check set (the self-test). */
	public JumpResetSettings withStunHits(boolean skip, double distance) {
		return new JumpResetSettings(enabled, attemptChance, successChance, lateMinMs, lateMaxMs, holdMinMs, holdMaxMs,
				extraMarginMs, burstWindowMs, soundMaxDistance, useExactFov, aspectRatio, useLineOfSight, skip, distance,
				logToFile, logToChat, logRejections, predictiveEnabled, beelineSuccessChance, surprisedSuccessChance,
				beelineLateMinMs, beelineLateMaxMs, surprisedLateMinMs, surprisedLateMaxMs, delayBaitSuccessChance,
				baitJumpChance);
	}

	/** A copy with the predictive timing anchors set (tests and self-test). */
	public JumpResetSettings withPredictive(boolean predictive, double beelineSuccess, double surprisedSuccess,
			int beelineLateMin, int beelineLateMax, int surprisedLateMin, int surprisedLateMax) {
		return new JumpResetSettings(enabled, attemptChance, successChance, lateMinMs, lateMaxMs, holdMinMs, holdMaxMs,
				extraMarginMs, burstWindowMs, soundMaxDistance, useExactFov, aspectRatio, useLineOfSight, skipStunHits,
				stunHitDistance, logToFile, logToChat, logRejections, predictive, beelineSuccess, surprisedSuccess,
				beelineLateMin, beelineLateMax, surprisedLateMin, surprisedLateMax, delayBaitSuccessChance,
				baitJumpChance);
	}

	/** A copy with the rhythm/delay settings set (tests and self-test). */
	public JumpResetSettings withRhythm(double delayBaitSuccess, double baitJump) {
		return new JumpResetSettings(enabled, attemptChance, successChance, lateMinMs, lateMaxMs, holdMinMs, holdMaxMs,
				extraMarginMs, burstWindowMs, soundMaxDistance, useExactFov, aspectRatio, useLineOfSight, skipStunHits,
				stunHitDistance, logToFile, logToChat, logRejections, predictiveEnabled, beelineSuccessChance,
				surprisedSuccessChance, beelineLateMinMs, beelineLateMaxMs, surprisedLateMinMs, surprisedLateMaxMs,
				delayBaitSuccess, baitJump);
	}

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	private static double clamp(double value, double min, double max, double fallback) {
		return Double.isNaN(value) ? fallback : Math.max(min, Math.min(max, value));
	}
}
