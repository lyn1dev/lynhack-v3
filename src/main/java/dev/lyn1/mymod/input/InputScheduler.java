package dev.lyn1.mymod.input;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A virtual keyboard and mouse buttons that press keys at exact milliseconds and behave like real hardware.
 *
 * <h2>Timing</h2>
 * Every press is two events on a millisecond timeline (game clock): down at {@code downMs}, up at
 * {@code downMs + holdMs}. Events are handed to the game at two points:
 * <ul>
 *     <li>the start of each frame ({@link #deliverFrame()}), up to {@link TickClock#frameHorizon()}, so screens, chat
 *     and the Tab list react at frame rate like they do for real input;</li>
 *     <li>the start of each tick ({@link #deliverTick()}), up to that tick's boundary.</li>
 * </ul>
 * The result: <b>an event at time t is applied before tick k reads input exactly when t &le; B<sub>k</sub></b>
 * (B<sub>k</sub> = the time tick k became due). That's what a physical keyboard would do on an infinitely fast
 * client, and it doesn't depend on the frame rate.
 *
 * <h2>Hardware rules</h2>
 * A key can't go down twice without coming up: presses overlapping on one key merge (or retrigger, see
 * {@link PressOpts#retrigger}). At the same millisecond, releases come first, then presses, then repeats. Held keyboard
 * keys auto-repeat like Windows does (500 ms delay, then every 33 ms; only the most recently pressed key repeats).
 * Printable keys also send a typed character. Modifier bits follow the virtual Shift/Ctrl/Alt/Super keys.
 *
 * <h2>Threads</h2>
 * The press methods, {@link PressHandle} methods, {@link #cancelAll}, {@link #releaseEverything()} and the queries
 * can be called from any thread: they only queue a command. Delivery and everything that touches the game runs on the
 * game thread.
 */
public final class InputScheduler {
	private static final Logger LOGGER = LoggerFactory.getLogger("mymod/keyboard");

	public static final long DEFAULT_REPEAT_DELAY_MS = 500;
	public static final long DEFAULT_REPEAT_INTERVAL_MS = 33;

	/** A physical event sent to the game. */
	public enum Action {
		PRESS,
		RELEASE,
		REPEAT
	}

	/**
	 * One physical event, for listeners (debugging, tests).
	 *
	 * @param timeMs      the event's scheduled time on the game clock
	 * @param tick        the first tick that sees it
	 * @param atTickStart delivered at the start of that tick (otherwise at the start of a frame before it)
	 * @param forced      delivered early because of {@link PressOpts#seenByTick}
	 * @param late        reached the game after a tick it belonged to had already started
	 * @param mods        GLFW modifier bits sent with it
	 * @param handle      the press that caused it (null for repeats)
	 */
	public record DeviceEvent(Action action, PhysKey key, long timeMs, long tick, boolean atTickStart, boolean forced,
			boolean late, int mods, @Nullable PressHandle handle) {
	}

	@FunctionalInterface
	public interface Listener {
		void onDeviceEvent(DeviceEvent event);
	}

	/** Event kinds; the order is the order at the same millisecond. */
	enum Kind {
		UP,
		DOWN,
		REPEAT
	}

	static final class Event {
		static final Comparator<Event> ORDER = Comparator.<Event>comparingLong(e -> e.time)
				.thenComparingInt(e -> e.kind.ordinal())
				.thenComparingLong(e -> e.seq);

		final long time;
		final Kind kind;
		final long seq;
		final @Nullable PressHandle handle;
		final @Nullable PhysKey key;
		final long generation;
		boolean dead;

		Event(long time, Kind kind, long seq, @Nullable PressHandle handle, @Nullable PhysKey key, long generation) {
			this.time = time;
			this.kind = kind;
			this.seq = seq;
			this.handle = handle;
			this.key = key;
			this.generation = generation;
		}
	}

	private record Planned(PressHandle handle, long downSeq, long upSeq) {
	}

	private final TickClock clock;
	private final Device device;
	private final Function<VKey, @Nullable PhysKey> resolver;
	private final LongSupplier clockMs;

	private final ConcurrentLinkedQueue<Runnable> commands = new ConcurrentLinkedQueue<>();
	private final AtomicLong sequence = new AtomicLong();
	private final List<Listener> listeners = new CopyOnWriteArrayList<>();
	private final KeyboardState keyboard = new KeyboardState();
	private volatile long repeatDelayMs = DEFAULT_REPEAT_DELAY_MS;
	private volatile long repeatIntervalMs = DEFAULT_REPEAT_INTERVAL_MS;

	// Game thread only.
	private final PriorityQueue<Event> timeline = new PriorityQueue<>(Event.ORDER);
	private final Map<PhysKey, List<PressHandle>> holders = new LinkedHashMap<>();
	private final List<PressHandle> forced = new ArrayList<>();
	private final Set<PressHandle> live = new LinkedHashSet<>();
	private @Nullable PhysKey repeatKey;
	private long repeatGeneration;
	private long deliveryTick;
	private boolean deliveryAtTickStart;
	private double lateBefore = Double.NEGATIVE_INFINITY;

	/**
	 * @param clock    the tick clock fed by the frame timer
	 * @param device   where events go
	 * @param resolver turns a {@link VKey} into the physical key it presses (null if unbound); called on the game
	 *                 thread when the press goes down
	 * @param clockMs  the game clock in ms ({@code Util.getMillis()} in game)
	 */
	public InputScheduler(TickClock clock, Device device, Function<VKey, @Nullable PhysKey> resolver, LongSupplier clockMs) {
		this.clock = Objects.requireNonNull(clock, "clock");
		this.device = Objects.requireNonNull(device, "device");
		this.resolver = Objects.requireNonNull(resolver, "resolver");
		this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
	}

	/** Resolves keyboard keys and mouse buttons as themselves; bound keys are rejected. For tests. */
	public static @Nullable PhysKey resolveDirect(VKey key) {
		return switch (key.kind()) {
			case KEYBOARD -> PhysKey.keyboard(key.code());
			case MOUSE -> PhysKey.mouseButton(key.code());
			case BOUND -> null;
		};
	}

	// ---------------------------------------------------------------- API

	/** The game clock, in ms. */
	public long now() {
		return clockMs.getAsLong();
	}

	public TickClock clock() {
		return clock;
	}

	/** Presses {@code key} now and releases it {@code holdMs} later. */
	public PressHandle press(VKey key, long holdMs) {
		return pressAt(key, now(), holdMs, PressOpts.DEFAULT);
	}

	public PressHandle press(VKey key, long holdMs, PressOpts opts) {
		return pressAt(key, now(), holdMs, opts);
	}

	/** Presses {@code key} after {@code delayMs} and releases it {@code holdMs} later. */
	public PressHandle pressIn(VKey key, long delayMs, long holdMs) {
		return pressAt(key, Math.addExact(now(), delayMs), holdMs, PressOpts.DEFAULT);
	}

	public PressHandle pressIn(VKey key, long delayMs, long holdMs, PressOpts opts) {
		return pressAt(key, Math.addExact(now(), delayMs), holdMs, opts);
	}

	/** Presses {@code key} at {@code downAtMs} on the game clock and releases it {@code holdMs} later. */
	public PressHandle pressAt(VKey key, long downAtMs, long holdMs) {
		return pressAt(key, downAtMs, holdMs, PressOpts.DEFAULT);
	}

	public PressHandle pressAt(VKey key, long downAtMs, long holdMs, PressOpts opts) {
		checkHold(holdMs);
		return submit(key, downAtMs, Math.addExact(downAtMs, holdMs), opts);
	}

	/** Presses {@code key} now and keeps it down until {@link PressHandle#release()}. */
	public PressHandle hold(VKey key) {
		return hold(key, PressOpts.DEFAULT);
	}

	public PressHandle hold(VKey key, PressOpts opts) {
		return submit(key, now(), PressHandle.OPEN, opts);
	}

	/** Presses all keys in the same millisecond (in the given order) and releases them together (in reverse order). */
	public List<PressHandle> chord(long holdMs, VKey... keys) {
		return chordAt(now(), holdMs, PressOpts.DEFAULT, keys);
	}

	public List<PressHandle> chordAt(long downAtMs, long holdMs, PressOpts opts, VKey... keys) {
		checkHold(holdMs);
		Objects.requireNonNull(opts, "opts");
		int count = keys.length;
		long[] downSeqs = new long[count];
		long[] upSeqs = new long[count];

		for (int i = 0; i < count; i++) {
			downSeqs[i] = sequence.getAndIncrement();
		}

		for (int i = count - 1; i >= 0; i--) {
			upSeqs[i] = sequence.getAndIncrement();
		}

		List<Planned> plan = new ArrayList<>(count);
		List<PressHandle> handles = new ArrayList<>(count);

		for (int i = 0; i < count; i++) {
			PressHandle handle = new PressHandle(this, downSeqs[i], Objects.requireNonNull(keys[i], "key"), opts, downAtMs,
					Math.addExact(downAtMs, holdMs));
			plan.add(new Planned(handle, downSeqs[i], upSeqs[i]));
			handles.add(handle);
		}

		submitGroup(plan);
		return handles;
	}

	/**
	 * Types text as real key presses (US layout), one character every {@code msPerChar}, holding each key for half of
	 * that. Uppercase letters and symbols hold Shift. Characters only reach a screen with a text box (e.g. chat), so open
	 * it first and start typing after the tick that opened it.
	 */
	public List<PressHandle> type(String text, long msPerChar) {
		return typeAt(now(), text, msPerChar, Math.max(1, msPerChar / 2), PressOpts.DEFAULT);
	}

	public List<PressHandle> typeAt(long startMs, String text, long msPerChar, long holdMs, PressOpts opts) {
		Objects.requireNonNull(text, "text");
		Objects.requireNonNull(opts, "opts");

		if (msPerChar < 2) {
			throw new IllegalArgumentException("msPerChar must be at least 2, was " + msPerChar);
		}

		if (holdMs < 1 || holdMs >= msPerChar) {
			throw new IllegalArgumentException("holdMs must be between 1 and msPerChar - 1, was " + holdMs);
		}

		List<Planned> plan = new ArrayList<>();
		List<PressHandle> handles = new ArrayList<>();
		int index = 0;

		for (int offset = 0; offset < text.length(); ) {
			int codepoint = text.codePointAt(offset);
			offset += Character.charCount(codepoint);
			KeyLayout.Stroke stroke = KeyLayout.strokeFor(codepoint);

			if (stroke == null) {
				throw new IllegalArgumentException("Can't type U+%04X with a US keyboard layout".formatted(codepoint));
			}

			long down = Math.addExact(startMs, Math.multiplyExact((long) index++, msPerChar));
			long up = Math.addExact(down, holdMs);

			if (stroke.shift()) {
				long shiftDown = sequence.getAndIncrement();
				long keyDown = sequence.getAndIncrement();
				long keyUp = sequence.getAndIncrement();
				long shiftUp = sequence.getAndIncrement();
				PressHandle shift = new PressHandle(this, shiftDown, VKey.LEFT_SHIFT, opts, down, up);
				PressHandle key = new PressHandle(this, keyDown, VKey.key(stroke.key()), opts, down, up);
				plan.add(new Planned(shift, shiftDown, shiftUp));
				plan.add(new Planned(key, keyDown, keyUp));
				handles.add(shift);
				handles.add(key);
			} else {
				long keyDown = sequence.getAndIncrement();
				long keyUp = sequence.getAndIncrement();
				PressHandle key = new PressHandle(this, keyDown, VKey.key(stroke.key()), opts, down, up);
				plan.add(new Planned(key, keyDown, keyUp));
				handles.add(key);
			}
		}

		submitGroup(plan);
		return handles;
	}

	/** Cancels every press with this owner tag (presses already down are released now). */
	public void cancelAll(String owner) {
		Objects.requireNonNull(owner, "owner");
		long at = now();
		commands.add(() -> {
			for (PressHandle handle : List.copyOf(live)) {
				if (handle.owner().equals(owner)) {
					cancelNow(handle, at);
				}
			}
		});
	}

	/** Cancels everything scheduled and releases every key that is down, at the next delivery. */
	public void releaseEverything() {
		long at = now();
		commands.add(() -> releaseEverythingNow(at));
	}

	/** Whether the virtual keyboard holds this key down right now. */
	public boolean isHeld(VKey key) {
		PhysKey physical = resolve(key);
		return physical != null && keyboard.isDown(physical);
	}

	/** Whether the virtual keyboard holds this GLFW key down. Used by the {@code InputConstants.isKeyDown} hook. */
	public boolean isKeyDown(int glfwKey) {
		return keyboard.isKeyDown(glfwKey);
	}

	/** Key repeat timing. A delay of 0 turns repeat off. */
	public void setRepeat(long delayMs, long intervalMs) {
		if (delayMs < 0 || intervalMs < 1) {
			throw new IllegalArgumentException("delayMs must be >= 0 and intervalMs >= 1");
		}

		repeatDelayMs = delayMs;
		repeatIntervalMs = intervalMs;
	}

	public void addListener(Listener listener) {
		listeners.add(Objects.requireNonNull(listener, "listener"));
	}

	public void removeListener(Listener listener) {
		listeners.remove(listener);
	}

	void releaseAt(PressHandle handle, long ms) {
		commands.add(() -> releaseAtNow(handle, ms));
	}

	void cancel(PressHandle handle) {
		long at = now();
		commands.add(() -> cancelNow(handle, at));
	}

	// ---------------------------------------------------------------- delivery (game thread)

	/** Call at the start of each frame, right after {@link TickClock#onFrame}. */
	public void deliverFrame() {
		deliver(clock.frameHorizon(), false);
	}

	/** Call at the start of each tick, after {@link TickClock#onTickStart}. */
	public void deliverTick() {
		deliver(clock.currentBoundary(), true);
	}

	private void deliver(double horizon, boolean atTickStart) {
		deliveryAtTickStart = atTickStart;
		deliveryTick = atTickStart ? clock.currentTick() : clock.nextTickIndex();
		// Anything at or before this time belonged to a tick that has already started.
		lateBefore = atTickStart ? clock.previousBoundary() : clock.currentBoundary();
		drainCommands();

		List<Event> deferred = null;
		Event event;

		while ((event = timeline.peek()) != null && event.time <= horizon) {
			timeline.poll();

			if (event.dead) {
				continue;
			}

			switch (event.kind) {
				case DOWN -> applyDown(Objects.requireNonNull(event.handle), event.time, false);
				case UP -> {
					PressHandle handle = Objects.requireNonNull(event.handle);

					if (handle.state() == PressHandle.State.SCHEDULED || !releaseAllowed(handle)) {
						if (deferred == null) {
							deferred = new ArrayList<>();
						}

						deferred.add(event);
					} else {
						applyUp(handle, event.time);
					}
				}
				case REPEAT -> applyRepeat(event);
			}
		}

		if (atTickStart && !forced.isEmpty()) {
			applyForcedPresses();
		}

		if (deferred != null) {
			timeline.addAll(deferred);
		}
	}

	private void drainCommands() {
		Runnable command;

		while ((command = commands.poll()) != null) {
			command.run();
		}
	}

	/** A press with {@code seenByTick} stays down until its target tick (or its down tick, if later) has read input. */
	private boolean releaseAllowed(PressHandle handle) {
		if (!handle.opts().hasSeenByTick()) {
			return true;
		}

		long target = Math.max(handle.opts().seenByTick(), handle.downTick());
		long current = clock.currentTick();
		return current > target || current == target && !deliveryAtTickStart;
	}

	private void applyForcedPresses() {
		long tick = clock.currentTick();
		List<PressHandle> due = null;

		for (Iterator<PressHandle> it = forced.iterator(); it.hasNext(); ) {
			PressHandle handle = it.next();

			if (handle.state() != PressHandle.State.SCHEDULED) {
				it.remove();
			} else if (handle.opts().seenByTick() <= tick) {
				if (due == null) {
					due = new ArrayList<>();
				}

				due.add(handle);
				it.remove();
			}
		}

		if (due == null) {
			return;
		}

		due.sort(Comparator.comparingLong(PressHandle::downMs).thenComparingLong(PressHandle::id));

		// A forced press moves to the last millisecond this tick can see, and keeps its hold from there; otherwise a
		// short press made late in a catch-up frame would also be held through the following ticks of that frame.
		double boundary = clock.currentBoundary();
		long movedDown = Double.isFinite(boundary) ? (long) Math.floor(boundary) : now();

		for (PressHandle handle : due) {
			kill(handle.downEvent);
			long hold = handle.upMs() == PressHandle.OPEN ? -1 : handle.upMs() - handle.downMs();
			handle.moveDown(movedDown);
			applyDown(handle, movedDown, true);

			if (handle.state() == PressHandle.State.DOWN && hold > 0) {
				replaceUp(handle, movedDown + hold);
			}
		}
	}

	private void applyDown(PressHandle handle, long time, boolean forcedNow) {
		if (handle.state() != PressHandle.State.SCHEDULED) {
			return;
		}

		PhysKey key = resolve(handle.key());

		if (key == null) {
			kill(handle.upEvent);
			handle.markRejected();
			live.remove(handle);
			LOGGER.warn("Rejected {}: the key is unbound or invalid", handle);
			return;
		}

		// With seenByTick the press is late only if it missed that tick; otherwise if its time had already passed.
		boolean late = handle.opts().hasSeenByTick() ? deliveryTick > handle.opts().seenByTick() : time <= lateBefore;
		List<PressHandle> holding = holders.computeIfAbsent(key, k -> new ArrayList<>(2));

		if (holding.isEmpty()) {
			physicalPress(key, time, handle, forcedNow, late);
		} else if (handle.opts().retrigger()) {
			physicalRelease(key, time, handle, forcedNow, late);
			physicalPress(key, time, handle, forcedNow, late);
		}

		holding.add(handle);
		handle.markDown(key, deliveryTick, late);
		runCallback(handle.opts().onDownCallback(), handle);
	}

	private void applyUp(PressHandle handle, long time) {
		if (handle.state() != PressHandle.State.DOWN) {
			return;
		}

		PhysKey key = Objects.requireNonNull(handle.physicalKey());
		List<PressHandle> holding = holders.get(key);

		if (holding != null) {
			holding.remove(handle);

			if (holding.isEmpty()) {
				holders.remove(key);
				physicalRelease(key, time, handle, false, time <= lateBefore && !handle.opts().hasSeenByTick());
			}
		}

		live.remove(handle);
		handle.markReleased(deliveryTick);
		runCallback(handle.opts().onUpCallback(), handle);
	}

	private void applyRepeat(Event event) {
		PhysKey key = Objects.requireNonNull(event.key);

		if (event.generation != repeatGeneration || !key.equals(repeatKey) || !keyboard.isDown(key)) {
			return;
		}

		int mods = keyboard.mods();
		device.key(GLFW.GLFW_REPEAT, key.code(), key.scancode(), mods);
		typeCharacter(key, mods);
		timeline.add(new Event(event.time + repeatIntervalMs, Kind.REPEAT, sequence.getAndIncrement(), null, key, event.generation));
		emit(Action.REPEAT, key, event.time, false, event.time <= lateBefore, mods, null);
	}

	private void physicalPress(PhysKey key, long time, PressHandle handle, boolean forcedNow, boolean late) {
		keyboard.set(key, true);
		int mods = keyboard.mods();

		if (key.mouse()) {
			device.mouseButton(GLFW.GLFW_PRESS, key.code(), mods);
		} else {
			device.key(GLFW.GLFW_PRESS, key.code(), key.scancode(), mods);
			typeCharacter(key, mods);
			// The newest key press takes over auto-repeat, like a real keyboard.
			repeatGeneration++;
			repeatKey = null;
			long delay = repeatDelayMs;

			if (handle.opts().repeat() && delay > 0) {
				repeatKey = key;
				timeline.add(new Event(time + delay, Kind.REPEAT, sequence.getAndIncrement(), null, key, repeatGeneration));
			}
		}

		emit(Action.PRESS, key, time, forcedNow, late, mods, handle);
	}

	private void physicalRelease(PhysKey key, long time, @Nullable PressHandle handle, boolean forcedNow, boolean late) {
		keyboard.set(key, false);
		int mods = keyboard.mods();

		if (key.mouse()) {
			device.mouseButton(GLFW.GLFW_RELEASE, key.code(), mods);
		} else {
			device.key(GLFW.GLFW_RELEASE, key.code(), key.scancode(), mods);

			if (key.equals(repeatKey)) {
				repeatKey = null;
				repeatGeneration++;
			}
		}

		emit(Action.RELEASE, key, time, forcedNow, late, mods, handle);
	}

	private void typeCharacter(PhysKey key, int mods) {
		if (key.code() == GLFW.GLFW_KEY_UNKNOWN) {
			return;
		}

		int codepoint = keyboard.codepointFor(key.code());

		if (codepoint >= 0) {
			device.character(codepoint, mods);
		}
	}

	// ---------------------------------------------------------------- commands (game thread)

	private PressHandle submit(VKey key, long downMs, long upMs, PressOpts opts) {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(opts, "opts");
		long downSeq = sequence.getAndIncrement();
		long upSeq = sequence.getAndIncrement();
		PressHandle handle = new PressHandle(this, downSeq, key, opts, downMs, upMs);
		commands.add(() -> insert(handle, downSeq, upSeq));
		return handle;
	}

	private void submitGroup(List<Planned> plan) {
		commands.add(() -> {
			for (Planned planned : plan) {
				insert(planned.handle(), planned.downSeq(), planned.upSeq());
			}
		});
	}

	private void insert(PressHandle handle, long downSeq, long upSeq) {
		if (handle.state() != PressHandle.State.SCHEDULED) {
			return;
		}

		Event down = new Event(handle.downMs(), Kind.DOWN, downSeq, handle, null, 0);
		handle.downEvent = down;
		timeline.add(down);

		if (handle.upMs() != PressHandle.OPEN) {
			Event up = new Event(handle.upMs(), Kind.UP, upSeq, handle, null, 0);
			handle.upEvent = up;
			timeline.add(up);
		}

		live.add(handle);

		if (handle.opts().hasSeenByTick()) {
			forced.add(handle);
		}
	}

	private void releaseAtNow(PressHandle handle, long ms) {
		switch (handle.state()) {
			case SCHEDULED -> {
				if (ms <= handle.downMs()) {
					cancelNow(handle, ms);
				} else {
					replaceUp(handle, ms);
				}
			}
			case DOWN -> replaceUp(handle, Math.max(ms, handle.downMs() + 1));
			default -> {
			}
		}
	}

	private void replaceUp(PressHandle handle, long ms) {
		kill(handle.upEvent);
		Event up = new Event(ms, Kind.UP, sequence.getAndIncrement(), handle, null, 0);
		handle.upEvent = up;
		handle.setUpMs(ms);
		timeline.add(up);
	}

	private void cancelNow(PressHandle handle, long atMs) {
		switch (handle.state()) {
			case SCHEDULED -> {
				kill(handle.downEvent);
				kill(handle.upEvent);
				handle.markCancelled();
				live.remove(handle);
				forced.remove(handle);
			}
			case DOWN -> releaseAtNow(handle, atMs);
			default -> {
			}
		}
	}

	private void releaseEverythingNow(long atMs) {
		for (PressHandle handle : List.copyOf(live)) {
			kill(handle.downEvent);
			kill(handle.upEvent);

			if (handle.state() == PressHandle.State.SCHEDULED) {
				handle.markCancelled();
			} else if (handle.state() == PressHandle.State.DOWN) {
				handle.markReleased(deliveryTick);
				runCallback(handle.opts().onUpCallback(), handle);
			}
		}

		live.clear();
		forced.clear();
		// In press order, modifiers last, like letting go of a key combination.
		List<PhysKey> held = new ArrayList<>(holders.keySet());
		held.sort(Comparator.comparing(InputScheduler::isModifier));

		for (PhysKey key : held) {
			physicalRelease(key, atMs, null, false, false);
		}

		holders.clear();
		timeline.clear();
		repeatKey = null;
		repeatGeneration++;
	}

	// ---------------------------------------------------------------- helpers

	private static boolean isModifier(PhysKey key) {
		return !key.mouse() && switch (key.code()) {
			case GLFW.GLFW_KEY_LEFT_SHIFT, GLFW.GLFW_KEY_RIGHT_SHIFT, GLFW.GLFW_KEY_LEFT_CONTROL, GLFW.GLFW_KEY_RIGHT_CONTROL,
					GLFW.GLFW_KEY_LEFT_ALT, GLFW.GLFW_KEY_RIGHT_ALT, GLFW.GLFW_KEY_LEFT_SUPER, GLFW.GLFW_KEY_RIGHT_SUPER -> true;
			default -> false;
		};
	}

	private static void checkHold(long holdMs) {
		if (holdMs < 1) {
			throw new IllegalArgumentException("holdMs must be at least 1, was " + holdMs);
		}
	}

	private static void kill(@Nullable Event event) {
		if (event != null) {
			event.dead = true;
		}
	}

	private @Nullable PhysKey resolve(VKey key) {
		PhysKey physical;

		try {
			physical = resolver.apply(key);
		} catch (RuntimeException e) {
			LOGGER.warn("Could not resolve {}", key, e);
			return null;
		}

		return physical != null && physical.isValid() ? physical : null;
	}

	private void emit(Action action, PhysKey key, long time, boolean forcedNow, boolean late, int mods, @Nullable PressHandle handle) {
		if (listeners.isEmpty()) {
			return;
		}

		DeviceEvent event = new DeviceEvent(action, key, time, deliveryTick, deliveryAtTickStart, forcedNow, late, mods, handle);

		for (Listener listener : listeners) {
			try {
				listener.onDeviceEvent(event);
			} catch (RuntimeException e) {
				LOGGER.error("Input listener failed", e);
			}
		}
	}

	private static void runCallback(@Nullable Consumer<PressHandle> callback, PressHandle handle) {
		if (callback == null) {
			return;
		}

		try {
			callback.accept(handle);
		} catch (RuntimeException e) {
			LOGGER.error("Press callback failed for {}", handle, e);
		}
	}
}
