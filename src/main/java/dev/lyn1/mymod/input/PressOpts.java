package dev.lyn1.mymod.input;

import java.util.Objects;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;

/**
 * Options for one press. Immutable: every {@code with}-style method returns a copy.
 * <p>
 * Example: {@code PressOpts.owner("jumpReset").seenByTick(target).repeat(false)}.
 */
public final class PressOpts {
	/** Value of {@link #seenByTick()} when no tick is forced. */
	public static final long NO_TICK = -1;

	public static final PressOpts DEFAULT = new PressOpts("default", NO_TICK, true, false, null, null);

	private final String owner;
	private final long seenByTick;
	private final boolean repeat;
	private final boolean retrigger;
	private final @Nullable Consumer<PressHandle> onDown;
	private final @Nullable Consumer<PressHandle> onUp;

	private PressOpts(String owner, long seenByTick, boolean repeat, boolean retrigger,
			@Nullable Consumer<PressHandle> onDown, @Nullable Consumer<PressHandle> onUp) {
		this.owner = owner;
		this.seenByTick = seenByTick;
		this.repeat = repeat;
		this.retrigger = retrigger;
		this.onDown = onDown;
		this.onUp = onUp;
	}

	/** Default options with the given owner tag. */
	public static PressOpts owner(String owner) {
		return DEFAULT.withOwner(owner);
	}

	/** A tag that {@link InputScheduler#cancelAll(String)} uses to cancel a group of presses. */
	public PressOpts withOwner(String owner) {
		return new PressOpts(Objects.requireNonNull(owner, "owner"), seenByTick, repeat, retrigger, onDown, onUp);
	}

	/**
	 * Forces the press into a specific tick. The key goes down at the start of tick {@code tick} even if the press
	 * time is after that tick's boundary, and it is not released before that tick has read its input, even if the
	 * hold is shorter. If that tick has already run when the press goes down, the first tick after it counts instead.
	 * Use {@link #NO_TICK} to turn this off.
	 */
	public PressOpts seenByTick(long tick) {
		return new PressOpts(owner, tick < 0 ? NO_TICK : tick, repeat, retrigger, onDown, onUp);
	}

	/** Whether a held keyboard key auto-repeats like a real keyboard (on by default). */
	public PressOpts repeat(boolean repeat) {
		return new PressOpts(owner, seenByTick, repeat, retrigger, onDown, onUp);
	}

	/**
	 * What to do if another press already holds the same key when this one goes down: {@code false} (default)
	 * merges into that hold with no new click, {@code true} releases the key and presses it again, giving a second
	 * real click.
	 */
	public PressOpts retrigger(boolean retrigger) {
		return new PressOpts(owner, seenByTick, repeat, retrigger, onDown, onUp);
	}

	/** Called on the game thread right after this press goes down. */
	public PressOpts onDown(@Nullable Consumer<PressHandle> callback) {
		return new PressOpts(owner, seenByTick, repeat, retrigger, callback, onUp);
	}

	/** Called on the game thread right after this press is released. */
	public PressOpts onUp(@Nullable Consumer<PressHandle> callback) {
		return new PressOpts(owner, seenByTick, repeat, retrigger, onDown, callback);
	}

	public String owner() {
		return owner;
	}

	public long seenByTick() {
		return seenByTick;
	}

	public boolean hasSeenByTick() {
		return seenByTick != NO_TICK;
	}

	public boolean repeat() {
		return repeat;
	}

	public boolean retrigger() {
		return retrigger;
	}

	public @Nullable Consumer<PressHandle> onDownCallback() {
		return onDown;
	}

	public @Nullable Consumer<PressHandle> onUpCallback() {
		return onUp;
	}
}
