package dev.lyn1.mymod.input;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import net.minecraft.client.DeltaTracker;

/**
 * A copy of the game's frame loop ({@code Minecraft.runTick}) around the real {@link DeltaTracker.Timer}: the timer
 * advances, the frame hook runs, then up to 10 ticks run, each with the tick-start hook and then the game reading its
 * input ({@code handleKeybinds}).
 */
final class SimGame {
	static final float MS_PER_TICK = 50f;
	private static final Field RESIDUAL;

	static {
		try {
			// The live residual, as the game hook reads it (the public getter returns the saved one while paused).
			RESIDUAL = DeltaTracker.Timer.class.getDeclaredField("deltaTickResidual");
			RESIDUAL.setAccessible(true);
		} catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	/**
	 * What one tick saw.
	 *
	 * @param index       tick index (1, 2, ...)
	 * @param boundary    the tick clock's boundary for it
	 * @param gridIndex   which 50 ms slot of the timer it is (ticks dropped after a long frame skip slots)
	 * @param frameMs     the frame that ran it
	 * @param prevFrameMs the frame before that
	 * @param down        keys down when it read input
	 * @param clicks      clicks it consumed
	 */
	record Tick(long index, double boundary, long gridIndex, long frameMs, long prevFrameMs, Set<PhysKey> down,
			Map<PhysKey, Integer> clicks) {
	}

	final long startMs;
	final DeltaTracker.Timer timer;
	final TickClock clock = new TickClock();
	final FakeDevice device;
	final InputScheduler scheduler;
	final List<Tick> ticks = new ArrayList<>();
	/** Per frame: {frameMs, frame-start horizon, index of the next tick, ticks due}. */
	final List<double[]> horizons = new ArrayList<>();
	/** Every physical event, with its scheduled time. */
	final List<InputScheduler.DeviceEvent> events = new ArrayList<>();
	volatile long now;
	long gridIndex;
	long lastFrameMs;
	/** Clock time each tick takes to run. */
	long tickCostMs;
	/** Tick length the timer uses (the game's tick rate manager can only make it longer than 50 ms). */
	volatile float targetMspt = MS_PER_TICK;
	/** Singleplayer pause, applied at the end of each frame like {@code Minecraft.runTick} does. */
	boolean paused;
	/** Runs at each tick start between the clock and the delivery (the default phase, where bot logic runs). */
	Consumer<SimGame> onTickStart = game -> {
	};
	/** Runs where the game processes queued packets, after frame-start delivery and before the frame's ticks. */
	Consumer<SimGame> onPackets = game -> {
	};
	/** Runs after each tick read its input (end of tick). */
	Consumer<SimGame> onTickEnd = game -> {
	};

	SimGame(long startMs) {
		this.startMs = startMs;
		this.now = startMs;
		this.lastFrameMs = startMs;
		this.timer = new DeltaTracker.Timer(1000f / MS_PER_TICK, startMs, mspt -> targetMspt);
		this.device = new FakeDevice(() -> now);
		this.scheduler = new InputScheduler(clock, device, InputScheduler::resolveDirect, () -> now);
		this.scheduler.addListener(events::add);
	}

	/** Runs one frame at {@code frameMs} (which must not be before the end of the previous frame's ticks). */
	void frame(long frameMs) {
		if (frameMs < now) {
			throw new IllegalArgumentException("frame at " + frameMs + " is before now " + now);
		}

		long prevFrame = lastFrameMs;
		now = frameMs;
		float mspt = targetMspt;
		int due = timer.advanceTime(frameMs, true);
		clock.onFrame(frameMs, due, frameMs, residual(), mspt);
		horizons.add(new double[] {frameMs, clock.frameHorizon(), clock.nextTickIndex(), due});
		scheduler.deliverFrame();
		onPackets.accept(this);
		int run = Math.min(TickClock.MAX_TICKS_PER_FRAME, due);
		long firstSlot = gridIndex + due - run + 1;
		gridIndex += due;

		for (int i = 0; i < run; i++) {
			clock.onTickStart(now);
			onTickStart.accept(this);
			clock.onTickDelivery();
			scheduler.deliverTick();
			ticks.add(new Tick(clock.currentTick(), clock.currentBoundary(), firstSlot + i, frameMs, prevFrame,
					device.downKeys(), device.consumeClicks()));
			onTickEnd.accept(this);
			now += tickCostMs;
		}

		lastFrameMs = frameMs;
		timer.updatePauseState(paused);
	}

	private float residual() {
		try {
			return RESIDUAL.getFloat(timer);
		} catch (IllegalAccessException e) {
			throw new AssertionError(e);
		}
	}

	/** Exact time of a timer slot: the start time plus whole ticks. */
	double slotTime(long slot) {
		return startMs + slot * (double) MS_PER_TICK;
	}

	Tick lastTick() {
		return ticks.getLast();
	}
}
