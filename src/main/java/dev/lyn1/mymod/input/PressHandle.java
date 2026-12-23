package dev.lyn1.mymod.input;

import org.jspecify.annotations.Nullable;

/**
 * One scheduled press. Returned by every press method of {@link InputScheduler} / {@link Keys}.
 * <p>
 * The getters are safe to call from any thread. The state changes on the game thread when the press is delivered.
 */
public final class PressHandle {
	public enum State {
		/** Waiting for its press time. */
		SCHEDULED,
		/** The key is down for this press. */
		DOWN,
		/** Released after going down. */
		RELEASED,
		/** Cancelled before it went down. */
		CANCELLED,
		/** A {@link VKey#bound bound} key whose binding is unbound or invalid. */
		REJECTED;

		public boolean isFinished() {
			return this == RELEASED || this == CANCELLED || this == REJECTED;
		}
	}

	/** {@link #upMs()} of a {@link InputScheduler#hold hold} that has no release time yet (a hold ending at this time is open). */
	public static final long OPEN = Long.MAX_VALUE;

	private final InputScheduler scheduler;
	private final long id;
	private final VKey key;
	private final PressOpts opts;

	private volatile long downMs;
	private volatile long upMs;
	private volatile State state = State.SCHEDULED;
	private volatile long downTick = -1;
	private volatile long upTick = -1;
	private volatile boolean late;
	private volatile @Nullable PhysKey physKey;

	// Owned by the game thread.
	InputScheduler.@Nullable Event downEvent;
	InputScheduler.@Nullable Event upEvent;

	PressHandle(InputScheduler scheduler, long id, VKey key, PressOpts opts, long downMs, long upMs) {
		this.scheduler = scheduler;
		this.id = id;
		this.key = key;
		this.opts = opts;
		this.downMs = downMs;
		this.upMs = upMs;
	}

	/** Releases the key now. A press that hasn't gone down yet is cancelled instead. */
	public void release() {
		scheduler.releaseAt(this, scheduler.now());
	}

	/** Moves the release to an exact time on the game clock. A time at or before {@link #downMs()} cancels a press that hasn't gone down. */
	public void releaseAt(long ms) {
		scheduler.releaseAt(this, ms);
	}

	public void releaseIn(long delayMs) {
		scheduler.releaseAt(this, scheduler.now() + delayMs);
	}

	/** Cancels a press that hasn't gone down; releases one that has (it then ends {@link State#RELEASED}). */
	public void cancel() {
		scheduler.cancel(this);
	}

	public VKey key() {
		return key;
	}

	public PressOpts opts() {
		return opts;
	}

	public String owner() {
		return opts.owner();
	}

	/** Press time (game clock ms). A press that {@link PressOpts#seenByTick} moved into its tick reports the new time. */
	public long downMs() {
		return downMs;
	}

	/** Scheduled release time (game clock ms), or {@link #OPEN}. */
	public long upMs() {
		return upMs;
	}

	public State state() {
		return state;
	}

	public boolean isDown() {
		return state == State.DOWN;
	}

	public boolean isFinished() {
		return state.isFinished();
	}

	/** The first tick that saw this press down, or -1. */
	public long downTick() {
		return downTick;
	}

	/** The first tick that saw this press released, or -1. */
	public long upTick() {
		return upTick;
	}

	/** How many ticks saw this press held: {@code upTick - downTick}, or -1 while it isn't released. */
	public long ticksHeld() {
		long down = downTick;
		long up = upTick;
		return down >= 0 && up >= 0 ? up - down : -1;
	}

	/**
	 * True if the press reached the game later than its time allowed: it was submitted after the tick it belonged to
	 * had already started (or after its {@link PressOpts#seenByTick} tick), so it landed in a later tick.
	 */
	public boolean wasLate() {
		return late;
	}

	/** The physical key this press went down on, or null before it went down. */
	public @Nullable PhysKey physicalKey() {
		return physKey;
	}

	long id() {
		return id;
	}

	void markDown(PhysKey key, long tick, boolean late) {
		this.physKey = key;
		this.downTick = tick;
		this.late = late;
		this.state = State.DOWN;
	}

	void markReleased(long tick) {
		this.upTick = tick;
		this.state = State.RELEASED;
	}

	void markCancelled() {
		this.state = State.CANCELLED;
	}

	void markRejected() {
		this.state = State.REJECTED;
	}

	void moveDown(long downMs) {
		this.downMs = downMs;
	}

	void setUpMs(long upMs) {
		this.upMs = upMs;
	}

	@Override
	public String toString() {
		return "Press[" + key + " " + downMs + "->" + (upMs == OPEN ? "open" : String.valueOf(upMs)) + " " + state + "]";
	}
}
