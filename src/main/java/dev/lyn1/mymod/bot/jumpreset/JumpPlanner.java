package dev.lyn1.mymod.bot.jumpreset;

import java.util.random.RandomGenerator;

/**
 * Step 4 of the jump reset: when to press jump and for how long.
 * <p>
 * The theory: the hit arrived at {@code a}; the first tick that runs after the knockback was applied is
 * {@code targetTick}, with boundary {@code B}. A press at time t is seen by that tick iff t &lt;= B (the virtual
 * keyboard's rule), so the last usable whole millisecond is floor(B). Pick the press uniformly at random from the
 * millisecond the hit arrived to that deadline, and hold the key 60-70 ms. The press is always submitted with
 * {@code seenByTick(targetTick)}, so the target tick sees it even when the window is empty or already over.
 * <p>
 * <b>Rules</b>:
 * <ul>
 * <li>arrivalMs = floorDiv(arrivalNanos, 1_000_000) (the game clock {@code Util.getMillis()} at the arrival)</li>
 * <li>windowLo = arrivalMs; windowHi = floor(boundaryMs) - extraMarginMs</li>
 * <li>windowLo &lt;= windowHi: pressAt = uniform whole ms in [windowLo, windowHi], both ends included (use
 * {@code random.nextLong(windowHi - windowLo + 1)}); mode = ELAPSED if pressAt &lt; nowMs, else RANDOM</li>
 * <li>windowLo &gt; windowHi (the packet arrived after the boundary, or the margin ate the window): pressAt = windowLo;
 * mode = ASAP</li>
 * <li>boundaryMs not finite (no frame yet): windowHi = windowLo - 1, pressAt = max(windowLo, nowMs), mode = ASAP</li>
 * <li>holdMs = holdMinMs + {@code random.nextInt(holdMaxMs - holdMinMs + 1)} (assumes 1 &lt;= min &lt;= max)</li>
 * <li>msIntoTickAtArrival = arrivalNanos / 1e6 - (boundaryMs - msPerTick); msLeftAtArrival = boundaryMs -
 * arrivalNanos / 1e6 (both NaN if boundaryMs is not finite)</li>
 * </ul>
 * Draw the press time first, then the hold, so results are reproducible for a seeded generator.
 * <p>
 * <b>Late presses</b> ({@link #planLate}, a failed jump reset): the press goes lateMinMs..lateMaxMs whole ms after the
 * last ms the target tick can see, so that tick misses it and a later tick sees it (with 50 ms ticks and
 * lateMaxMs &lt;= 50, always the next one, when the knockback has already lifted the bot off the ground):
 * <ul>
 * <li>windowLo = floor(boundaryMs) + lateMinMs; windowHi = floor(boundaryMs) + lateMaxMs; pressAt = uniform whole ms in
 * [windowLo, windowHi]; mode = LATE</li>
 * <li>boundaryMs not finite: base = max(arrivalMs, nowMs), windowLo = base + lateMinMs, windowHi = base + lateMaxMs</li>
 * <li>planned when the target tick has started but not read its input yet, with that tick's own boundary
 * ({@code TickClock.currentBoundary()}), which is exactly what the keyboard compares against: a predicted boundary can be
 * off by float noise around a whole ms, or by whole ticks after a freeze, and a press 1 ms after the wrong boundary could
 * reach the target tick</li>
 * <li>never submitted with {@code seenByTick}: nothing may pull it back into the target tick</li>
 * <li>hold, msIntoTickAtArrival and msLeftAtArrival as for {@link #plan}</li>
 * </ul>
 */
public final class JumpPlanner {
	public enum Mode {
		/** Picked from the window, still ahead at decision time. */
		RANDOM,
		/** Picked from the window, but that moment passed while the packet waited for a frame: same jump, sent now. */
		ELAPSED,
		/** No window left (the packet came after the boundary): press at the arrival ms, forced into the target tick. */
		ASAP,
		/** A planned late press, lateMinMs..lateMaxMs ms after the last ms the target tick can see: a failed jump reset. */
		LATE
	}

	/**
	 * @param targetTick          the tick that must see the press
	 * @param boundaryMs          that tick's boundary on the game clock
	 * @param windowLoMs          first ms of the random window
	 * @param windowHiMs          last ms of the random window (less than windowLoMs when the window is empty)
	 * @param pressAtMs           the chosen press time
	 * @param holdMs              the chosen hold
	 * @param mode                see {@link Mode}
	 * @param msIntoTickAtArrival how far into its tick the hit arrived
	 * @param msLeftAtArrival     ms from the arrival to the boundary (negative if it arrived after it)
	 */
	public record Plan(long targetTick, double boundaryMs, long windowLoMs, long windowHiMs, long pressAtMs, long holdMs,
			Mode mode, double msIntoTickAtArrival, double msLeftAtArrival) {
	}

	private JumpPlanner() {
	}

	/**
	 * @param arrivalNanos  {@code Util.getNanos()} when the velocity packet arrived on the network thread
	 * @param nowMs         {@code Util.getMillis()} at the decision (game thread)
	 * @param targetTick    {@code TickClock.nextTickIndex()} at the decision
	 * @param boundaryMs    {@code TickClock.nextTickBoundary()} at the decision
	 * @param msPerTick     {@code TickClock.msPerTick()}
	 * @param holdMinMs     shortest hold, &gt;= 1
	 * @param holdMaxMs     longest hold, &gt;= holdMinMs
	 * @param extraMarginMs ms taken off the end of the window, &gt;= 0
	 */
	public static Plan plan(long arrivalNanos, long nowMs, long targetTick, double boundaryMs, double msPerTick,
			int holdMinMs, int holdMaxMs, int extraMarginMs, RandomGenerator random) {
		long arrivalMs = Math.floorDiv(arrivalNanos, 1_000_000L);
		long lo = arrivalMs;
		boolean finite = Double.isFinite(boundaryMs);
		long hi = finite ? (long) Math.floor(boundaryMs) - extraMarginMs : lo - 1;
		long pressAt;
		Mode mode;

		if (!finite) {
			pressAt = Math.max(lo, nowMs);
			mode = Mode.ASAP;
		} else if (lo <= hi) {
			pressAt = lo + random.nextLong(hi - lo + 1);
			mode = pressAt < nowMs ? Mode.ELAPSED : Mode.RANDOM;
		} else {
			pressAt = lo;
			mode = Mode.ASAP;
		}

		return finish(arrivalNanos, targetTick, boundaryMs, msPerTick, lo, hi, pressAt, mode, holdMinMs, holdMaxMs, random);
	}

	/**
	 * A late press for a failed jump reset; see the class comment. Same parameters as {@link #plan}, with
	 * lateMinMs..lateMaxMs (1 &lt;= lateMinMs &lt;= lateMaxMs) in place of extraMarginMs, except that boundaryMs must be
	 * the target tick's own boundary, read when that tick has started ({@code TickClock.currentBoundary()}).
	 */
	public static Plan planLate(long arrivalNanos, long nowMs, long targetTick, double boundaryMs, double msPerTick,
			int holdMinMs, int holdMaxMs, int lateMinMs, int lateMaxMs, RandomGenerator random) {
		long base = Double.isFinite(boundaryMs)
				? (long) Math.floor(boundaryMs)
				: Math.max(Math.floorDiv(arrivalNanos, 1_000_000L), nowMs);
		long lo = base + lateMinMs;
		long hi = base + lateMaxMs;
		long pressAt = lo + random.nextLong(hi - lo + 1);
		return finish(arrivalNanos, targetTick, boundaryMs, msPerTick, lo, hi, pressAt, Mode.LATE, holdMinMs, holdMaxMs,
				random);
	}

	private static Plan finish(long arrivalNanos, long targetTick, double boundaryMs, double msPerTick, long lo, long hi,
			long pressAt, Mode mode, int holdMinMs, int holdMaxMs, RandomGenerator random) {
		long hold = holdMinMs + random.nextInt(holdMaxMs - holdMinMs + 1);
		boolean finite = Double.isFinite(boundaryMs);
		double arrivalMsExact = arrivalNanos / 1e6;
		double into = finite ? arrivalMsExact - (boundaryMs - msPerTick) : Double.NaN;
		double left = finite ? boundaryMs - arrivalMsExact : Double.NaN;
		return new Plan(targetTick, boundaryMs, lo, hi, pressAt, hold, mode, into, left);
	}
}
