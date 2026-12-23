package dev.lyn1.mymod.input;

import java.util.List;

/**
 * The virtual keyboard, from anywhere in the mod. Every method may be called from any thread.
 * <p>
 * Times are on the game clock ({@code Util.getMillis()}), in ms. A key pressed at {@code t} is seen by every tick
 * that starts at or after {@code t} (exactly: tick k sees it iff {@code t <= boundary(k)}), whatever the frame rate.
 *
 * <pre>{@code
 * Keys.press(GameKeys.jump(), 65);                    // jump now, hold 65 ms
 * Keys.pressIn(VKey.W, 120, 400);                     // W in 120 ms, hold 400 ms
 * PressHandle sneak = Keys.hold(GameKeys.sneak());    // until sneak.release()
 * Keys.pressAt(VKey.MOUSE_LEFT, t, 1);                // a 1 ms click at game time t
 * Keys.chord(50, VKey.LEFT_CONTROL, VKey.A);
 * }</pre>
 */
public final class Keys {
	private Keys() {
	}

	private static InputScheduler scheduler() {
		return VirtualKeyboard.scheduler();
	}

	/** The game clock in ms ({@code Util.getMillis()}). */
	public static long now() {
		return scheduler().now();
	}

	public static PressHandle press(VKey key, long holdMs) {
		return scheduler().press(key, holdMs);
	}

	public static PressHandle press(VKey key, long holdMs, PressOpts opts) {
		return scheduler().press(key, holdMs, opts);
	}

	public static PressHandle pressIn(VKey key, long delayMs, long holdMs) {
		return scheduler().pressIn(key, delayMs, holdMs);
	}

	public static PressHandle pressIn(VKey key, long delayMs, long holdMs, PressOpts opts) {
		return scheduler().pressIn(key, delayMs, holdMs, opts);
	}

	public static PressHandle pressAt(VKey key, long downAtMs, long holdMs) {
		return scheduler().pressAt(key, downAtMs, holdMs);
	}

	public static PressHandle pressAt(VKey key, long downAtMs, long holdMs, PressOpts opts) {
		return scheduler().pressAt(key, downAtMs, holdMs, opts);
	}

	/**
	 * Presses now and guarantees the tick that is running (or the next one, outside a tick) sees the key down, even if
	 * the hold is shorter than what's left of the tick. For logic that reacts inside a tick and must act in it.
	 */
	public static PressHandle pressThisTick(VKey key, long holdMs) {
		return pressThisTick(key, holdMs, PressOpts.DEFAULT);
	}

	public static PressHandle pressThisTick(VKey key, long holdMs, PressOpts opts) {
		return scheduler().press(key, holdMs, opts.seenByTick(nextTickToReadInput()));
	}

	public static PressHandle hold(VKey key) {
		return scheduler().hold(key);
	}

	public static PressHandle hold(VKey key, PressOpts opts) {
		return scheduler().hold(key, opts);
	}

	public static List<PressHandle> chord(long holdMs, VKey... keys) {
		return scheduler().chord(holdMs, keys);
	}

	public static List<PressHandle> type(String text, long msPerChar) {
		return scheduler().type(text, msPerChar);
	}

	public static void cancelAll(String owner) {
		scheduler().cancelAll(owner);
	}

	public static void releaseEverything() {
		scheduler().releaseEverything();
	}

	/** Whether the virtual keyboard holds this key down right now (as of the last delivery). */
	public static boolean isHeld(VKey key) {
		return scheduler().isHeld(key);
	}

	public static void setRepeat(long delayMs, long intervalMs) {
		scheduler().setRepeat(delayMs, intervalMs);
	}

	public static void addListener(InputScheduler.Listener listener) {
		scheduler().addListener(listener);
	}

	public static void removeListener(InputScheduler.Listener listener) {
		scheduler().removeListener(listener);
	}

	/** Index of the last tick that started. */
	public static long currentTick() {
		return VirtualKeyboard.clock().snapshot().currentTick();
	}

	/** Index of the next tick to start. */
	public static long nextTickIndex() {
		return VirtualKeyboard.clock().snapshot().nextTickIndex();
	}

	/** When the next tick is due on the game clock ({@code NaN} before the first frame). */
	public static double nextTickBoundaryMs() {
		return VirtualKeyboard.clock().snapshot().nextBoundaryMs();
	}

	/** Milliseconds until the next tick is due; a press later than this lands in a later tick. */
	public static double msUntilNextTick() {
		return nextTickBoundaryMs() - now();
	}

	public static double msPerTick() {
		return VirtualKeyboard.clock().snapshot().msPerTick();
	}

	/**
	 * The tick that will read input next: the current tick while its own input hasn't been read yet (inside the
	 * START_CLIENT_TICK default phase), otherwise the next tick.
	 */
	private static long nextTickToReadInput() {
		TickClock.Snapshot snapshot = VirtualKeyboard.clock().snapshot();
		return snapshot.currentTick() + (snapshot.tickInputPending() ? 0 : 1);
	}
}
