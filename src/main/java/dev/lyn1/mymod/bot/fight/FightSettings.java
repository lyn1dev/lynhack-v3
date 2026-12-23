package dev.lyn1.mymod.bot.fight;

/**
 * Fight-back settings, as {@link dev.lyn1.mymod.config.BotConfig} stores them. Build with {@link #sanitized()} before
 * use: every value is clamped and every min/max pair swapped if reversed.
 *
 * @param enabled               master switch for fighting back
 * @param sprintHits            allow sprint hits
 * @param critHits              allow crit hits
 * @param approachReactionMinMs reaction for a sprint hit when the target enters reach steadily from outside (min)
 * @param approachReactionMaxMs same, max
 * @param sprintReactionMinMs   sprint-hit reaction when the target's movement across the bot's view is steady
 * @param sprintReactionMaxMs   sprint-hit reaction when it is fully erratic
 * @param critReactionMinMs     crit reaction (min)
 * @param critReactionMaxMs     crit reaction (max)
 * @param missChance            chance (0..1) to click anyway when the target is just outside reach (reach sense)
 * @param missBand              how far outside reach, in blocks, still counts as "just outside"
 * @param holdMinMs             shortest attack-key hold (shared with the jump key hold)
 * @param holdMaxMs             longest attack-key hold
 * @param logToFile             write fight lines to logs/mymod-fight.log
 * @param logToChat             also show them in the bot's chat
 * @param firstHitGroundOnly    for the first hit on a target, sprint hits only from the ground (never mid-air)
 * @param firstHitDistance      the first hit is armed again when the target is further than this (bot's eye to the
 *                              target's hitbox), or when there is no target or a new one
 */
public record FightSettings(boolean enabled, boolean sprintHits, boolean critHits, int approachReactionMinMs,
		int approachReactionMaxMs, int sprintReactionMinMs, int sprintReactionMaxMs, int critReactionMinMs,
		int critReactionMaxMs, double missChance, double missBand, int holdMinMs, int holdMaxMs, boolean logToFile,
		boolean logToChat, boolean firstHitGroundOnly, double firstHitDistance) {

	public static final FightSettings DEFAULTS = new FightSettings(true, true, true, 0, 5, 15, 55, 1, 10, 0.08, 0.2,
			60, 70, true, false, true, 4.5);

	/** Without the first-hit settings (defaults: ground only, 4.5 blocks). */
	public FightSettings(boolean enabled, boolean sprintHits, boolean critHits, int approachReactionMinMs,
			int approachReactionMaxMs, int sprintReactionMinMs, int sprintReactionMaxMs, int critReactionMinMs,
			int critReactionMaxMs, double missChance, double missBand, int holdMinMs, int holdMaxMs, boolean logToFile,
			boolean logToChat) {
		this(enabled, sprintHits, critHits, approachReactionMinMs, approachReactionMaxMs, sprintReactionMinMs,
				sprintReactionMaxMs, critReactionMinMs, critReactionMaxMs, missChance, missBand, holdMinMs, holdMaxMs,
				logToFile, logToChat, true, 4.5);
	}

	/**
	 * Reactions 0..500 ms, chances 0..1, band 0..1 block, holds 1..1000 ms, first-hit distance 3..16 blocks; min/max
	 * pairs swapped if reversed.
	 */
	public FightSettings sanitized() {
		int[] approach = range(approachReactionMinMs, approachReactionMaxMs, 0, 500);
		int[] sprint = range(sprintReactionMinMs, sprintReactionMaxMs, 0, 500);
		int[] crit = range(critReactionMinMs, critReactionMaxMs, 0, 500);
		int[] hold = range(holdMinMs, holdMaxMs, 1, 1000);
		return new FightSettings(enabled, sprintHits, critHits, approach[0], approach[1], sprint[0], sprint[1], crit[0],
				crit[1], clamp(missChance, 0.0, 1.0), clamp(missBand, 0.0, 1.0), hold[0], hold[1], logToFile,
				logToChat, firstHitGroundOnly, Double.isFinite(firstHitDistance) ? clamp(firstHitDistance, 3.0, 16.0)
						: 4.5);
	}

	private static int[] range(int a, int b, int lo, int hi) {
		int x = Math.max(lo, Math.min(hi, a));
		int y = Math.max(lo, Math.min(hi, b));
		return x <= y ? new int[] {x, y} : new int[] {y, x};
	}

	private static double clamp(double v, double lo, double hi) {
		return Double.isFinite(v) ? Math.max(lo, Math.min(hi, v)) : lo;
	}
}
