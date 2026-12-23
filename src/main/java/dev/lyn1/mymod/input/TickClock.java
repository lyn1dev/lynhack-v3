package dev.lyn1.mymod.input;

import java.util.ArrayDeque;

/**
 * Tracks when each client tick was due on the game clock (its "boundary"), using the same numbers the game's frame
 * timer ({@code DeltaTracker.Timer}) uses to decide how many ticks a frame runs.
 * <p>
 * The timer keeps a fractional tick count ("residual"). After a frame at time {@code lastMs} the newest tick that became
 * due crossed its whole number at {@code lastMs - residual * msPerTick}; the ticks before it in the same frame are
 * {@code msPerTick} apart, and the next tick is due {@code msPerTick} after the newest one.
 * <p>
 * {@link #onFrame} and {@link #onTickStart} must be called on the game thread. Other threads read {@link #snapshot()}.
 * <p>
 * Boundaries are the game's own: its float residual drifts a little off an ideal 50 ms grid over a session (about
 * 0.1 ms per 5 minutes at 1000 fps), and this clock follows the drift. Frame-start delivery without a due tick never
 * passes the frame time, and the next boundary is always after it (the residual is below one tick), so the rule holds
 * even when unpausing a singleplayer game restores an older residual or the tick rate changes.
 */
public final class TickClock {
	/** The game never runs more than this many ticks in one frame. */
	public static final int MAX_TICKS_PER_FRAME = 10;

	/**
	 * How far below the predicted next boundary frame-start delivery stops. The prediction comes from this frame's
	 * residual and the real boundary from the next frame's, which differ by float rounding (about 1e-5 ms); the margin
	 * keeps frame-start delivery from handing a tick an event that turns out to be after its boundary.
	 */
	static final double PREDICTION_MARGIN_MS = 1e-3;

	/**
	 * What other threads can read.
	 *
	 * @param currentTick       index of the last tick that started (0 before the first)
	 * @param currentBoundaryMs boundary of that tick
	 * @param nextTickIndex     index of the next tick to start
	 * @param nextBoundaryMs    boundary of the next tick to start ({@code NaN} before the first frame)
	 * @param msPerTick         current tick length
	 * @param tickInputPending  the current tick has started but not read its input yet: presses can still reach it
	 */
	public record Snapshot(long currentTick, double currentBoundaryMs, long nextTickIndex, double nextBoundaryMs, double msPerTick,
			boolean tickInputPending) {
	}

	private final ArrayDeque<Double> pendingBoundaries = new ArrayDeque<>();
	private long currentTick;
	private double currentBoundary = Double.NEGATIVE_INFINITY;
	private double previousBoundary = Double.NEGATIVE_INFINITY;
	private boolean currentTickScheduled;
	private double boundaryAfterFrame = Double.NaN;
	private double frameHorizon = Double.NEGATIVE_INFINITY;
	private double msPerTick = 50.0;
	private long frames;
	private boolean tickInputPending;
	private volatile Snapshot snapshot = new Snapshot(0, Double.NEGATIVE_INFINITY, 1, Double.NaN, 50.0, false);

	/**
	 * Call right after the frame timer advanced.
	 *
	 * @param frameMs     the time passed to {@code advanceTime}
	 * @param dueTicks    what {@code advanceTime} returned
	 * @param timerLastMs the timer's {@code lastMs} after the call (equals {@code frameMs} when game time advanced)
	 * @param residual    the timer's {@code deltaTickResidual} after the call
	 * @param msPerTick   the tick length the timer used
	 */
	public void onFrame(long frameMs, int dueTicks, long timerLastMs, float residual, float msPerTick) {
		this.msPerTick = msPerTick;
		double newest = timerLastMs - (double) residual * msPerTick;
		pendingBoundaries.clear();
		int willRun = Math.min(Math.max(dueTicks, 0), MAX_TICKS_PER_FRAME);

		for (int i = willRun - 1; i >= 0; i--) {
			pendingBoundaries.addLast(newest - i * (double) msPerTick);
		}

		boundaryAfterFrame = newest + msPerTick;
		// Nothing past this time may be delivered at frame start: it could belong to a tick that hasn't run yet.
		frameHorizon = willRun > 0 ? pendingBoundaries.peekFirst() : Math.min(frameMs, boundaryAfterFrame - PREDICTION_MARGIN_MS);
		frames++;
		publish();
	}

	/** Call at the very start of each client tick. */
	public void onTickStart(long nowMs) {
		currentTick++;
		previousBoundary = currentBoundary;
		Double boundary = pendingBoundaries.pollFirst();

		if (boundary != null) {
			// Never before the previous tick (unpausing restores an older residual, which can move the grid back).
			currentBoundary = Math.max(boundary, previousBoundary);
			currentTickScheduled = true;
		} else {
			// A tick the frame hook didn't announce (not expected in vanilla): treat "now" as its boundary.
			currentBoundary = Math.max(nowMs, previousBoundary);
			currentTickScheduled = false;
		}

		tickInputPending = true;
		publish();
	}

	/** Call right before the current tick's input is delivered: from then on presses can only reach later ticks. */
	public void onTickDelivery() {
		tickInputPending = false;
		publish();
	}

	private void publish() {
		snapshot = new Snapshot(currentTick, currentBoundary, currentTick + 1, nextTickBoundary(), msPerTick, tickInputPending);
	}

	public Snapshot snapshot() {
		return snapshot;
	}

	/** Index of the last tick that started (0 before the first). Game thread. */
	public long currentTick() {
		return currentTick;
	}

	/** Boundary of the last tick that started. Game thread. */
	public double currentBoundary() {
		return currentBoundary;
	}

	/** Boundary of the tick before the current one. Game thread. */
	public double previousBoundary() {
		return previousBoundary;
	}

	/** False if the current tick's boundary is a fallback rather than computed from the frame timer. Game thread. */
	public boolean currentTickScheduled() {
		return currentTickScheduled;
	}

	public long nextTickIndex() {
		return currentTick + 1;
	}

	/** Boundary of the next tick to start ({@code NaN} before the first frame). Game thread. */
	public double nextTickBoundary() {
		Double pending = pendingBoundaries.peekFirst();
		return pending != null ? pending : boundaryAfterFrame;
	}

	/** Latest event time that may be delivered at the start of the current frame. Game thread. */
	public double frameHorizon() {
		return frameHorizon;
	}

	public double msPerTick() {
		return msPerTick;
	}

	/** How many ticks of the current frame haven't started yet. Game thread. */
	public int pendingTicks() {
		return pendingBoundaries.size();
	}

	public long frames() {
		return frames;
	}
}
