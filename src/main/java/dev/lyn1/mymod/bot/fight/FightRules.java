package dev.lyn1.mymod.bot.fight;

import java.util.function.DoubleSupplier;

import org.jspecify.annotations.Nullable;

/**
 * Pure fight-back rules: which hit the bot may throw right now, how long it takes to react, and the reach-sense
 * near-miss band. No Minecraft classes, so it is unit tested.
 *
 * <p>Timing: the bot looks at the world at the end of a client tick. A click is read at the start of a later tick,
 * before the bot moves, so the state seen here (charge, sprint, velocity, fall distance, the target's position) is the
 * state the attack is made with, as long as the click lands on the very next tick.
 */
public final class FightRules {
	/** Vanilla's full-strength threshold: {@code getAttackStrengthScale(0.5F) > 0.9F}. */
	public static final float FULL_CHARGE = 0.9F;

	/** ApproachTracker predictability at or above which a target counts as coming in steadily ("beeline"). */
	public static final double STEADY_PREDICTABILITY = 0.75;

	public enum HitType {
		SPRINT("sprint hit"),
		CRIT("crit");

		private final String label;

		HitType(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}
	}

	/**
	 * The bot's own state as the server will judge the attack.
	 *
	 * @param serverSprinting whether the server thinks the bot is sprinting (a desynced sprint counts as false)
	 * @param charge          {@code getAttackStrengthScale(0.5F)}, the value vanilla's attack uses
	 * @param onGround        on the ground
	 * @param vy              vertical velocity (blocks/tick)
	 * @param fallDistance    blocks fallen since leaving the ground
	 * @param critBlocked     climbing, in water, mobility restricted (blindness) or riding: vanilla forbids crits
	 * @param firstHit        the next hit is the first on this target (no target, a new one, or it was far away)
	 */
	public record BotState(boolean serverSprinting, float charge, boolean onGround, double vy, double fallDistance,
			boolean critBlocked, boolean firstHit) {
		/** Not a first hit. */
		public BotState(boolean serverSprinting, float charge, boolean onGround, double vy, double fallDistance,
				boolean critBlocked) {
			this(serverSprinting, charge, onGround, vy, fallDistance, critBlocked, false);
		}
	}

	private FightRules() {
	}

	public static boolean fullyCharged(float charge) {
		return charge > FULL_CHARGE;
	}

	/**
	 * The hit the bot may throw now, or null.
	 *
	 * <ul>
	 * <li>Sprint hit: the server sees the bot sprinting, full charge, and the bot is not falling (on the ground, or
	 * vertical velocity at least 0). On the ground vanilla gravity leaves a small negative velocity, so "on the
	 * ground" counts as not falling. For the first hit on a target (with {@code firstHitGroundOnly}), the bot must
	 * also be on the ground: a mid-air sprint hit on the way up is a bad opener; the bot should land a crit
	 * instead.</li>
	 * <li>Crit: exactly vanilla's {@code Player.canCriticalAttack}: the server does not see the bot sprinting, full
	 * charge, in the air, fallen more than 0 blocks, and nothing that forbids crits. Velocity is not checked: fall
	 * distance grows only on ticks that move the bot down (the first tick after the apex), and it stays above 0 until
	 * landing, so a bot knocked upward mid-fall still crits.</li>
	 * </ul>
	 */
	public static @Nullable HitType hitType(BotState s, FightSettings cfg) {
		if (!fullyCharged(s.charge())) {
			return null;
		}

		if (s.serverSprinting()) {
			boolean notFalling = s.onGround() || s.vy() >= 0.0;
			boolean groundRule = !firstHitGroundOnly(s, cfg) || s.onGround();
			return cfg.sprintHits() && notFalling && groundRule ? HitType.SPRINT : null;
		}

		if (cfg.critHits() && !s.onGround() && s.fallDistance() > 0.0 && !s.critBlocked()) {
			return HitType.CRIT;
		}

		return null;
	}

	/** Why no hit is possible, for logs. Null when {@link #hitType} returns a hit. */
	public static @Nullable String noHitReason(BotState s, FightSettings cfg) {
		if (hitType(s, cfg) != null) {
			return null;
		}

		if (!fullyCharged(s.charge())) {
			return String.format(java.util.Locale.ROOT, "charging (%.0f%%)", s.charge() * 100.0);
		}

		if (s.serverSprinting()) {
			if (!cfg.sprintHits()) {
				return "sprint hits are off";
			}

			return s.onGround() || s.vy() >= 0.0 ? "first hit: no sprint hit in the air" : "sprinting but falling";
		}

		if (!cfg.critHits()) {
			return "not sprinting to the server and crits are off";
		}

		if (s.onGround()) {
			return "not sprinting to the server (or desynced) and on the ground";
		}

		if (s.critBlocked()) {
			return "in the air but crits are not possible (climbing, water, blindness or riding)";
		}

		return "in the air but has not fallen yet (fall distance 0)";
	}

	/** Whether the first-hit rule (sprint hits only from the ground) applies to this state. */
	public static boolean firstHitGroundOnly(BotState s, FightSettings cfg) {
		return s.firstHit() && cfg.firstHitGroundOnly();
	}

	/**
	 * Whether the target just came into reach from outside while moving steadily across the bot's view: the case
	 * where a top player reacts almost instantly.
	 */
	public static boolean steadyEntry(boolean hittableNow, boolean hittableLastTick, double predictability) {
		return hittableNow && !hittableLastTick && predictability >= STEADY_PREDICTABILITY;
	}

	/**
	 * Reaction time in ms.
	 *
	 * <ul>
	 * <li>Crit: uniform in the crit range.</li>
	 * <li>Sprint hit, steady entry: uniform in the approach range.</li>
	 * <li>Sprint hit otherwise: the erraticness ({@code 1 - predictability}) places the reaction in the sprint range,
	 * with a random spread of 15% of the range either side, clamped to the range.</li>
	 * </ul>
	 */
	public static long reactionMs(HitType type, boolean steadyEntry, double predictability, FightSettings cfg,
			DoubleSupplier random) {
		if (type == HitType.CRIT) {
			return uniform(cfg.critReactionMinMs(), cfg.critReactionMaxMs(), random);
		}

		if (steadyEntry) {
			return uniform(cfg.approachReactionMinMs(), cfg.approachReactionMaxMs(), random);
		}

		double p = Double.isFinite(predictability) ? Math.max(0.0, Math.min(1.0, predictability)) : 0.0;
		int lo = cfg.sprintReactionMinMs();
		int hi = cfg.sprintReactionMaxMs();
		double span = hi - lo;
		double center = lo + span * (1.0 - p);
		double value = center + (random.getAsDouble() * 2.0 - 1.0) * 0.15 * span;
		return Math.round(Math.max(lo, Math.min(hi, value)));
	}

	/**
	 * When to send a click, on the game clock (ms).
	 *
	 * @param trueAtMs   when every condition first held true
	 * @param readyMs    {@code trueAtMs} plus the reaction time
	 * @param commitMs   when the click is sent: the conditions must hold from {@code trueAtMs} until then
	 * @param boundaryMs boundary of the tick that reads the click ({@code commitMs <= boundaryMs - 1})
	 */
	public record CommitPlan(long trueAtMs, long readyMs, long commitMs, double boundaryMs) {
	}

	/** Exponent of the commit-time weighting: higher pulls the send time closer to the end of the tick. */
	public static final double COMMIT_BIAS_EXPONENT = 2.0;

	/**
	 * Plans a click. The send time is at least 1 ms after {@code trueAtMs + reaction} and at most 1 ms before the
	 * boundary of the tick that reads it ("the 49th ms"), picked as {@code latest - (latest - earliest) * u^2} so it
	 * falls near the end of the tick more often. If the reaction leaves no room in the next tick, the click moves to
	 * the tick after (as many as needed).
	 *
	 * @param nextBoundaryMs boundary of the next tick to read input; null result if not finite
	 * @param u              uniform random number in [0, 1)
	 */
	public static @Nullable CommitPlan planCommit(long trueAtMs, long reactionMs, double nextBoundaryMs,
			double msPerTick, double u) {
		if (!Double.isFinite(nextBoundaryMs) || !(msPerTick > 0.0)) {
			return null;
		}

		long ready = trueAtMs + Math.max(0L, reactionMs);
		long earliest = ready + 1;
		double boundary = nextBoundaryMs;
		long latest = (long) Math.floor(boundary) - 1;

		while (earliest > latest) {
			boundary += msPerTick;
			latest = (long) Math.floor(boundary) - 1;
		}

		long span = latest - earliest;
		double r = Math.max(0.0, Math.min(1.0, u));
		long back = Math.min(span, (long) Math.floor((span + 1) * Math.pow(r, COMMIT_BIAS_EXPONENT)));
		return new CommitPlan(trueAtMs, ready, latest - back, boundary);
	}

	/** Whether the look ray meets the target just outside reach: {@code reach <= distance < reach + band}. */
	public static boolean inMissBand(double distance, double reach, double band) {
		return Double.isFinite(distance) && distance >= reach && distance < reach + band;
	}

	public static long uniform(int min, int max, DoubleSupplier random) {
		if (max <= min) {
			return min;
		}

		return min + Math.min(max - min, (long) Math.floor(random.getAsDouble() * (max - min + 1)));
	}
}
