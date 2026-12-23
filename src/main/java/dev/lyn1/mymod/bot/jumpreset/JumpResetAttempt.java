package dev.lyn1.mymod.bot.jumpreset;

import org.jspecify.annotations.Nullable;

/**
 * Everything recorded about one hit, for the log. Game thread only. Filled in by the controller as the hit goes
 * through detection, checks, the press, the jump and the release; formatted by {@link JumpResetLog}.
 * <p>
 * Times ending in {@code Ms} of type {@code double} are absolute game-clock times with sub-millisecond precision
 * ({@code Util.getNanos() / 1e6}, the same clock as {@code Util.getMillis()}); NaN = didn't happen. Times of type
 * {@code long} are the virtual keyboard's whole-millisecond times; {@link #NONE} = didn't happen.
 */
public final class JumpResetAttempt {
	public static final long NONE = Long.MIN_VALUE;

	public enum Result {
		/** Still running. */
		PENDING,
		/** On-time attempt: the bot jumped on the target tick (a jump reset). */
		OK,
		/** Late attempt, as planned: the target tick did not see the press (a failed jump reset). */
		LATE,
		/** On-time attempt, but the target tick ran without a jump. */
		MISS,
		/** On-time attempt, but the bot jumped on a later tick than the target. */
		WRONG_TICK,
		/** Late attempt, but the target tick saw the press or jumped anyway. */
		NOT_LATE,
		/** A check failed or the attempt roll said no: no press was made. */
		SKIPPED,
		/** Cancelled before the end (disconnect, respawn, timeout). */
		ABORTED
	}

	public final long id;
	public Result result = Result.PENDING;
	/** Why SKIPPED, MISS, WRONG_TICK, NOT_LATE or ABORTED, in plain words; "" for OK and LATE. */
	public String reason = "";

	// Detection, from the HitStamp (network thread).
	public HitStamp.@Nullable Reason hitReason;
	public int attackerId = -1;
	public String attackerName = "?";
	public double soundX = Double.NaN;
	public double soundY = Double.NaN;
	public double soundZ = Double.NaN;
	public double soundMs = Double.NaN;
	public double damageMs = Double.NaN;
	public double hurtMs = Double.NaN;
	/** When the velocity packet arrived: t0 for every relative time in the log. */
	public double velocityMs = Double.NaN;

	// Applied on the game thread (TAIL of handleSetEntityMotion, during the frame's packet processing).
	public double appliedMs = Double.NaN;
	/** {@code TickClock.currentTick()} at the decision: the last tick that started. */
	public long tickAtApply = -1;
	/** {@code TickClock.pendingTicks()} at the decision: ticks this frame still runs after its packets. */
	public int pendingTicksAtApply = -1;
	public double msPerTick = Double.NaN;

	// Checks.
	public boolean onGround;
	public double vx = Double.NaN;
	public double vy = Double.NaN;
	public double vz = Double.NaN;
	public boolean sprinting;
	/** True when {@code sprinting} was false at arrival (e.g. just attacked) but predicted to resume on the target tick. */
	public boolean sprintingResuming;
	public double soundToAttacker = Double.NaN;
	public boolean fovChecked;
	public boolean fovVisible;
	public String fovPlane = "";
	public double fovAngleDeg = Double.NaN;
	public double fovYawOffsetDeg = Double.NaN;
	public double fovDeg = Double.NaN;
	public double aspect = Double.NaN;
	public boolean losChecked;
	public boolean losClear;
	/**
	 * Stun-hit check ({@link ReachCheck}): could the bot hit the attacker back with perfect aim, from where both stand when
	 * the knockback arrives? Measured for every hit from a living player, whether or not skipStunHits is on.
	 */
	public boolean reachChecked;
	/** How the reach check decided; null when not checked. */
	public ReachCheck.@Nullable Verdict reachVerdict;
	/** Eye to the nearest point of the attacker's hitbox, in blocks. */
	public double reachDistance = Double.NaN;
	/** The reach tested: the stun-hit distance setting, capped at the bot's real reach. */
	public double reach = Double.NaN;
	/** Eye to where the reaching aim line enters the attacker's hitbox; NaN when no aim line reaches it. */
	public double reachAimDistance = Double.NaN;
	/** Block raycasts the reach check made. */
	public int reachRays = -1;
	/** True when the stun-hit check skipped the hit (skipStunHits on and the attacker out of reach). */
	public boolean stunSkipped;
	/** Predictability evaluation ({@link ApproachTracker} + {@link PredictiveModifier}). */
	public boolean predictChecked;
	public boolean predictiveApplied;
	public double predictability = Double.NaN;
	public String predictLabel = "";
	public double predictLatDegPerTick = Double.NaN;
	public double predictOscDegPerTick = Double.NaN;
	public int predictReversals = -1;
	public int predictVisibleTicks = -1;
	public double baseSuccessChance = Double.NaN;
	/** Rhythm / delay-bait evaluation ({@link RhythmTracker}). */
	public boolean rhythmChecked;
	public String rhythmLabel = "";
	public double rhythmIntervalMs = Double.NaN;
	public double rhythmExpectedMs = Double.NaN;
	public double rhythmHesitationMs = Double.NaN;
	public double rhythmBaitSeverity = Double.NaN;
	/** Roll for "attempt at all": attempted iff attemptRoll &lt; attemptChance. */
	public double attemptRoll = Double.NaN;
	public double attemptChance = Double.NaN;
	/** Roll for "on time": the press is planned late iff successRoll &gt;= successChance. */
	public double successRoll = Double.NaN;
	public double successChance = Double.NaN;
	/** True when the press was planned lateMinMs..lateMaxMs ms too late for the target tick (a failed jump reset). */
	public boolean plannedLate;
	public int lateMinMs = -1;
	public int lateMaxMs = -1;

	// Plan (JumpPlanner).
	public long targetTick = -1;
	public double boundaryMs = Double.NaN;
	public long windowLoMs = NONE;
	public long windowHiMs = NONE;
	public long pressAtMs = NONE;
	public long holdMs = -1;
	public JumpPlanner.@Nullable Mode mode;
	public double msIntoTickAtArrival = Double.NaN;
	public double msLeftAtArrival = Double.NaN;

	// The press, from the virtual keyboard's listener.
	/** Virtual down time after any forcing ({@code PressHandle.downMs()}). */
	public long downMs = NONE;
	/** Game clock when the game actually got the press. */
	public double downDeliveredMs = Double.NaN;
	public long downTick = -1;
	public boolean downForced;
	public boolean downAtTickStart;
	public boolean downLate;
	public long upMs = NONE;
	public double upDeliveredMs = Double.NaN;
	public long upTick = -1;

	// The target tick.
	/** Game clock when the target tick started (START_CLIENT_TICK). */
	public double targetTickStartMs = Double.NaN;
	public boolean snapOnGround;
	public boolean snapSprinting;
	public int snapNoJumpDelay = -1;
	public double snapVy = Double.NaN;
	/** What the target tick's movement code read: {@code player.input.keyPresses.jump()} at END_CLIENT_TICK. */
	public boolean inputJumpAtTarget;
	public boolean keyJumpDownAtTarget;

	// The jump (LivingEntity.jumpFromGround on the bot).
	public long jumpTick = -1;
	public double jumpMs = Double.NaN;
	public double jumpVyBefore = Double.NaN;
	public double jumpVyAfter = Double.NaN;
	/** Horizontal speed the jump added: |(vx, vz) after - (vx, vz) before|, 0.2 when the sprint boost applied. */
	public double jumpBoost = Double.NaN;
	public boolean jumpOnGround;
	public boolean jumpSprinting;
	public int jumpNoJumpDelay = -1;

	// Running totals since joining the world, filled in when the attempt finishes (-1 = not filled in).
	/** Sprint hits that passed every check and reached the attempt roll. */
	public int totalEligible = -1;
	/** Hits that passed the attempt roll (including attempts aborted before their press). */
	public int totalAttempts = -1;
	/** Results OK. */
	public int totalOk = -1;
	/** Results LATE. */
	public int totalLate = -1;
	/** Every other result of an attempt (MISS, WRONG_TICK, NOT_LATE, ABORTED). */
	public int totalOther = -1;

	public JumpResetAttempt(long id) {
		this.id = id;
	}

	/**
	 * How many ms before the target tick's boundary the press went down. Negative = after it: a forced on-time press, or
	 * how late a planned late press was.
	 */
	public double marginBeforeBoundaryMs() {
		return downMs == NONE ? Double.NaN : boundaryMs - downMs;
	}

	/** True when the reach check ran and found the attacker out of reach (a stun hit), whether or not it was skipped. */
	public boolean stunHit() {
		return reachChecked && reachVerdict != null && !reachVerdict.reachable();
	}
}
