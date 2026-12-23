package dev.lyn1.mymod.input;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import dev.lyn1.mymod.MyModClient;
import dev.lyn1.mymod.mixin.input.DeltaTrackerTimerAccessor;
import dev.lyn1.mymod.mixin.input.KeyMappingAccessor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

import com.mojang.blaze3d.platform.InputConstants;

import org.jspecify.annotations.Nullable;

/**
 * Connects the {@link InputScheduler} to the game: the frame hook, the tick hook, key bindings, and the
 * {@code InputConstants.isKeyDown} hook.
 * <p>
 * Order at the start of each client tick ({@code ClientTickEvents.START_CLIENT_TICK}): the tick clock advances in
 * {@link #CLOCK_PHASE}, then every listener in the default phase runs (your bot logic: it may press keys for this very
 * tick), then {@link #DELIVERY_PHASE} hands this tick's events to the game. All of it happens before the tick reads
 * input.
 */
public final class VirtualKeyboard {
	public static final Identifier CLOCK_PHASE = MyModClient.id("keyboard_clock");
	public static final Identifier DELIVERY_PHASE = MyModClient.id("keyboard_delivery");

	/** Called after each frame-start delivery. For tests and debugging. */
	@FunctionalInterface
	public interface FrameListener {
		void onFrame(long frameMs, int dueTicks);
	}

	private static final TickClock CLOCK = new TickClock();
	private static final InputScheduler SCHEDULER = new InputScheduler(CLOCK, new GameDevice(), VirtualKeyboard::resolve, Util::getMillis);
	private static final List<FrameListener> FRAME_LISTENERS = new CopyOnWriteArrayList<>();
	private static boolean initialized;

	private VirtualKeyboard() {
	}

	public static void init() {
		if (initialized) {
			return;
		}

		initialized = true;
		Event<ClientTickEvents.StartTick> startTick = ClientTickEvents.START_CLIENT_TICK;
		startTick.addPhaseOrdering(CLOCK_PHASE, Event.DEFAULT_PHASE);
		startTick.addPhaseOrdering(Event.DEFAULT_PHASE, DELIVERY_PHASE);
		startTick.register(CLOCK_PHASE, client -> CLOCK.onTickStart(Util.getMillis()));
		startTick.register(DELIVERY_PHASE, client -> {
			CLOCK.onTickDelivery();
			SCHEDULER.deliverTick();
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			SCHEDULER.releaseEverything();
			ExternalInput.releaseAll(false);
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> ExternalInput.releaseAll(false));
	}

	/** Frame hook, called right after the frame timer advanced in {@code Minecraft.runTick}. */
	public static void onFrame(DeltaTracker.Timer timer, long frameMs, int dueTicks) {
		ExternalInput.onFrame(Minecraft.getInstance());
		DeltaTrackerTimerAccessor accessor = (DeltaTrackerTimerAccessor) timer;
		float msPerTick = accessor.mymod$getTargetMsptProvider().apply(accessor.mymod$getMsPerTick());
		CLOCK.onFrame(frameMs, dueTicks, accessor.mymod$getLastMs(), accessor.mymod$getDeltaTickResidual(), msPerTick);
		SCHEDULER.deliverFrame();

		for (FrameListener listener : FRAME_LISTENERS) {
			listener.onFrame(frameMs, dueTicks);
		}
	}

	/**
	 * True between the clock phase and the delivery phase of {@code START_CLIENT_TICK}: the current tick has started
	 * but hasn't read its input yet, so presses made now can still reach it.
	 */
	public static boolean inTickStart() {
		return CLOCK.snapshot().tickInputPending();
	}

	/** Used by the {@code InputConstants.isKeyDown} hook. */
	public static boolean isKeyDown(int glfwKey) {
		return SCHEDULER.isKeyDown(glfwKey);
	}

	public static InputScheduler scheduler() {
		return SCHEDULER;
	}

	public static TickClock clock() {
		return CLOCK;
	}

	public static void addFrameListener(FrameListener listener) {
		FRAME_LISTENERS.add(listener);
	}

	public static void removeFrameListener(FrameListener listener) {
		FRAME_LISTENERS.remove(listener);
	}

	/** Turns a {@link VKey} into the physical key it presses. Bound keys use the binding's current key. */
	static @Nullable PhysKey resolve(VKey key) {
		return switch (key.kind()) {
			case KEYBOARD -> PhysKey.keyboard(key.code());
			case MOUSE -> PhysKey.mouseButton(key.code());
			case BOUND -> {
				var mapping = key.mapping();

				if (mapping == null || mapping.isUnbound()) {
					yield null;
				}

				InputConstants.Key bound = ((KeyMappingAccessor) mapping).mymod$getKey();

				if (bound == null || bound.equals(InputConstants.UNKNOWN)) {
					yield null;
				}

				yield switch (bound.getType()) {
					case KEYSYM -> PhysKey.keyboard(bound.getValue());
					case SCANCODE -> PhysKey.scancodeOnly(bound.getValue());
					case MOUSE -> PhysKey.mouseButton(bound.getValue());
				};
			}
		};
	}
}
