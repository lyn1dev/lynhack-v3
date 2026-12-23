package dev.lyn1.mymod.input.selftest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

import dev.lyn1.mymod.input.ExternalInput;
import dev.lyn1.mymod.input.GameKeys;
import dev.lyn1.mymod.input.InputScheduler;
import dev.lyn1.mymod.input.Keys;
import dev.lyn1.mymod.input.PhysKey;
import dev.lyn1.mymod.input.PressHandle;
import dev.lyn1.mymod.input.PressOpts;
import dev.lyn1.mymod.input.TickClock;
import dev.lyn1.mymod.input.VKey;
import dev.lyn1.mymod.input.VirtualKeyboard;
import dev.lyn1.mymod.mixin.input.KeyMappingAccessor;
import dev.lyn1.mymod.mixin.selftest.ChatScreenAccessor;
import dev.lyn1.mymod.mixin.selftest.CreateWorldScreenInvoker;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.Util;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import com.mojang.blaze3d.platform.InputConstants;

import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Checks the virtual keyboard against the real client. Runs only with {@code -Dmymod.keyboard.selftest=true}
 * ({@code ./gradlew runKeyboardSelfTest}): creates a temporary flat creative world, runs timed presses at several
 * frame rates, compares what every tick saw with what the press times say it must see, writes
 * {@code <game dir>/mymod-keyboard-selftest.txt} and quits.
 * <p>
 * Rule checked: tick k sees a key down iff some press of it has {@code down <= B_k < up}, and gets one click per
 * physical press (and per auto-repeat) in {@code (B_k-1, B_k]}, where {@code B_k} is when the game's frame timer made
 * tick k due.
 */
public final class KeyboardSelfTest {
	public static final boolean ENABLED = Boolean.getBoolean("mymod.keyboard.selftest");

	private static final Logger LOGGER = LoggerFactory.getLogger("mymod/keyboard-selftest");
	private static final String WORLD_NAME = "mymod-keyboard-selftest";
	private static final int[] FRAME_RATES = {260, 144, 60, 30, 10};
	private static final long TIMEOUT_MS = 8 * 60_000;
	private static final int MAX_LISTED_FAILURES = 150;
	private static final int REPEAT_DELAY = (int) InputScheduler.DEFAULT_REPEAT_DELAY_MS;
	private static final int REPEAT_INTERVAL = (int) InputScheduler.DEFAULT_REPEAT_INTERVAL_MS;

	private static final PhysKey W = PhysKey.keyboard(GLFW.GLFW_KEY_W);
	private static final PhysKey A = PhysKey.keyboard(GLFW.GLFW_KEY_A);
	private static final PhysKey S = PhysKey.keyboard(GLFW.GLFW_KEY_S);
	private static final PhysKey D = PhysKey.keyboard(GLFW.GLFW_KEY_D);
	private static final PhysKey SPACE = PhysKey.keyboard(GLFW.GLFW_KEY_SPACE);
	private static final PhysKey LSHIFT = PhysKey.keyboard(GLFW.GLFW_KEY_LEFT_SHIFT);
	private static final PhysKey MOUSE_LEFT = PhysKey.mouseButton(GLFW.GLFW_MOUSE_BUTTON_LEFT);

	private static @Nullable KeyboardSelfTest instance;

	public static void init() {
		if (!ENABLED) {
			return;
		}

		ExternalInput.setSuppressedForSelfTest(true);
		KeyboardSelfTest test = new KeyboardSelfTest();
		instance = test;
		ClientTickEvents.START_CLIENT_TICK.register(test::onTickStart);
		ClientTickEvents.END_CLIENT_TICK.register(test::onTickEnd);
		VirtualKeyboard.addFrameListener(test::onFrame);
		Keys.addListener(test::onDeviceEvent);
		LOGGER.info("Keyboard self-test enabled: it will create a temporary world, run, write a report and quit");
	}

	public static void beforeKeybinds() {
		KeyboardSelfTest test = instance;

		if (test != null) {
			test.onKeybindsHead();
		}
	}

	public static void afterKeybinds() {
		KeyboardSelfTest test = instance;

		if (test != null) {
			test.onKeybindsTail();
		}
	}

	// ---------------------------------------------------------------- recording

	/** A key mapping the test watches. {@code inputField}: index into the player's Input record, or -1. */
	private record Watch(String name, PhysKey key, KeyMapping mapping, int inputField) {
	}

	/** What one tick saw. */
	private static final class TickRec {
		final long index;
		final double boundary;
		final boolean scheduled;
		final long frameMs;
		final long prevFrameMs;
		final long startMs;
		final boolean inPhase;
		boolean screenOpen;
		boolean head;
		boolean[] down;
		int[] clicksHead;
		int[] clicksTail;
		@Nullable Input input;

		TickRec(long index, double boundary, boolean scheduled, long frameMs, long prevFrameMs, long startMs, boolean inPhase, int watches) {
			this.index = index;
			this.boundary = boundary;
			this.scheduled = scheduled;
			this.frameMs = frameMs;
			this.prevFrameMs = prevFrameMs;
			this.startMs = startMs;
			this.inPhase = inPhase;
			this.down = new boolean[watches];
			this.clicksHead = new int[watches];
			this.clicksTail = new int[watches];
		}
	}

	private List<Watch> watches = List.of();
	private final List<TickRec> ticks = new ArrayList<>();
	private final Map<Long, TickRec> tickByIndex = new HashMap<>();
	private final List<InputScheduler.DeviceEvent> events = new ArrayList<>();
	private @Nullable TickRec current;
	private long lastFrameMs;
	private long prevFrameMs;
	private long frames;

	private void onFrame(long frameMs, int dueTicks) {
		prevFrameMs = lastFrameMs;
		lastFrameMs = frameMs;
		frames++;
	}

	private void onDeviceEvent(InputScheduler.DeviceEvent event) {
		events.add(event);
	}

	private void onTickStart(Minecraft mc) {
		if (finished) {
			return;
		}

		TickClock clock = VirtualKeyboard.clock();
		TickRec rec = new TickRec(clock.currentTick(), clock.currentBoundary(), clock.currentTickScheduled(), lastFrameMs, prevFrameMs,
				Util.getMillis(), phase != null, watches.size());
		rec.screenOpen = mc.screen != null || mc.getOverlay() != null;
		current = rec;
		ticks.add(rec);
		tickByIndex.put(rec.index, rec);

		if (seenByTickRemaining > 0 && !rec.screenOpen && rec.index % 5 == 0) {
			seenByTickRemaining--;
			// Made after this tick's boundary, inside the tick: only seenByTick can still put it into this tick.
			PressHandle forced = Keys.pressThisTick(VKey.W, 1);
			press(seenControl, VKey.S, Keys.now(), 1, noRepeat());
			seenChecks.add(new SeenCheck(rec.index, forced));
		}
	}

	private void onKeybindsHead() {
		TickRec rec = current;

		if (rec == null || rec.head) {
			return;
		}

		rec.head = true;

		for (int i = 0; i < watches.size(); i++) {
			KeyMapping mapping = watches.get(i).mapping();
			rec.down[i] = mapping.isDown();
			rec.clicksHead[i] = ((KeyMappingAccessor) mapping).mymod$getClickCount();
		}
	}

	private void onKeybindsTail() {
		TickRec rec = current;

		if (rec == null) {
			return;
		}

		for (int i = 0; i < watches.size(); i++) {
			rec.clicksTail[i] = ((KeyMappingAccessor) watches.get(i).mapping()).mymod$getClickCount();
		}
	}

	private void onTickEnd(Minecraft mc) {
		if (finished) {
			return;
		}

		TickRec rec = current;

		if (rec != null && mc.player != null) {
			rec.input = mc.player.input.keyPresses;
		}

		runSteps(mc);
	}

	// ---------------------------------------------------------------- steps

	private interface Step {
		/** Runs once per tick until it returns true. */
		boolean tick(Minecraft mc);
	}

	private final ArrayDeque<Step> steps = new ArrayDeque<>();
	private @Nullable Step activeStep;
	private String stepName = "start";
	private final long startedMs = Util.getMillis();
	private boolean finished;
	private boolean built;

	private void runSteps(Minecraft mc) {
		if (!built) {
			built = true;
			buildSteps();
		}

		if (Util.getMillis() - startedMs > TIMEOUT_MS) {
			fail("TIMEOUT", "the self-test took longer than " + TIMEOUT_MS / 1000 + " s (in step '" + stepName + "')");
			finish(mc);
			return;
		}

		try {
			while (true) {
				if (activeStep == null) {
					activeStep = steps.poll();

					if (activeStep == null) {
						finish(mc);
						return;
					}
				}

				if (!activeStep.tick(mc)) {
					return;
				}

				activeStep = null;
			}
		} catch (Throwable t) {
			LOGGER.error("Keyboard self-test step '{}' failed", stepName, t);
			fail("ERROR", "step '" + stepName + "' threw " + t);
			finish(mc);
		}
	}

	private Step action(String name, Consumer<Minecraft> body) {
		return mc -> {
			stepName = name;
			LOGGER.info("[self-test] {}", name);
			body.accept(mc);
			return true;
		};
	}

	private Step waitTicks(int ticks) {
		int[] left = {ticks};
		return mc -> --left[0] <= 0;
	}

	private Step waitUntil(String what, Predicate<Minecraft> condition, int timeoutTicks) {
		int[] waited = {0};
		return mc -> {
			stepName = "wait: " + what;

			if (condition.test(mc)) {
				return true;
			}

			if (++waited[0] > timeoutTicks) {
				throw new IllegalStateException("timed out waiting for " + what);
			}

			return false;
		};
	}

	/** Builds a plan of presses, waits until all of them are over, then checks every tick against the oracle. */
	private Step plan(String name, Function<Minecraft, Plan> builder) {
		Plan[] plan = {null};
		int[] settle = {0};
		int[] waited = {0};
		return mc -> {
			if (plan[0] == null) {
				stepName = phaseName() + " " + name;
				LOGGER.info("[self-test] {}", stepName);
				plan[0] = builder.apply(mc);
				plan[0].name = stepName;
				return false;
			}

			if (!plan[0].finished()) {
				if (++waited[0] > 20 * 60) {
					throw new IllegalStateException("presses of '" + plan[0].name + "' never finished");
				}

				return false;
			}

			if (++settle[0] < 4) {
				return false;
			}

			evaluate(plan[0]);
			return true;
		};
	}

	private void buildSteps() {
		steps.add(waitUntil("the title screen", mc -> mc.getOverlay() == null && mc.level == null && mc.screen != null, 20 * 180));
		steps.add(waitTicks(20));
		steps.add(action("configure options", this::configureOptions));
		steps.add(action("create world", this::createWorld));
		steps.add(waitUntil("the world to load",
				mc -> mc.level != null && mc.player != null && mc.screen == null && mc.getOverlay() == null, 20 * 180));
		steps.add(waitTicks(60));
		steps.add(action("prepare player", this::preparePlayer));

		for (int fps : FRAME_RATES) {
			steps.add(action("set " + fps + " fps", mc -> mc.options.framerateLimit().set(fps)));
			steps.add(waitTicks(40));
			steps.add(action("begin " + fps + " fps", mc -> beginPhase(fps)));
			steps.add(plan("A: random holds on W A S D Space Shift", this::planRandomHolds));
			steps.add(plan("B: presses and releases at the boundary ms", this::planEdges));
			steps.add(plan("C: hotbar clicks", this::planClicks));
			steps.add(plan("C: key repeat", this::planRepeat));
			steps.add(action("D: seenByTick", mc -> startSeenByTick()));
			steps.add(waitUntil("seenByTick presses", mc -> seenByTickRemaining == 0 && seenControl.finished(), 20 * 30));
			steps.add(waitTicks(4));
			steps.add(action("D: check", mc -> {
				evaluateSeenByTick();
				evaluate(seenControl);
			}));

			if (fps == 60) {
				steps.add(plan("E: presses from another thread", this::planOtherThread));
				steps.add(plan("F: mouse clicks", this::planMouse));
				addChatSteps();
			}

			steps.add(action("end " + fps + " fps", mc -> endPhase()));
		}
	}

	// ---------------------------------------------------------------- setup

	private int savedFps;
	private boolean savedVsync;
	private boolean savedPauseOnLostFocus;
	private boolean savedToggleCrouch;
	private boolean savedToggleSprint;
	private boolean optionsSaved;

	private void configureOptions(Minecraft mc) {
		Options options = mc.options;
		savedFps = options.framerateLimit().get();
		savedVsync = options.enableVsync().get();
		savedPauseOnLostFocus = options.pauseOnLostFocus;
		savedToggleCrouch = options.toggleCrouch().get();
		savedToggleSprint = options.toggleSprint().get();
		optionsSaved = true;
		// The game pauses when its window loses focus; the test must keep ticking.
		options.pauseOnLostFocus = false;
		options.enableVsync().set(false);
		options.framerateLimit().set(260);
		options.toggleCrouch().set(false);
		options.toggleSprint().set(false);
		watches = List.of(
				new Watch("W/forward", W, options.keyUp, 0),
				new Watch("S/back", S, options.keyDown, 1),
				new Watch("A/left", A, options.keyLeft, 2),
				new Watch("D/right", D, options.keyRight, 3),
				new Watch("Space/jump", SPACE, options.keyJump, 4),
				new Watch("LShift/sneak", LSHIFT, options.keyShift, 5),
				new Watch("1/hotbar1", PhysKey.keyboard(GLFW.GLFW_KEY_1), options.keyHotbarSlots[0], -1),
				new Watch("2/hotbar2", PhysKey.keyboard(GLFW.GLFW_KEY_2), options.keyHotbarSlots[1], -1),
				new Watch("3/hotbar3", PhysKey.keyboard(GLFW.GLFW_KEY_3), options.keyHotbarSlots[2], -1),
				new Watch("4/hotbar4", PhysKey.keyboard(GLFW.GLFW_KEY_4), options.keyHotbarSlots[3], -1),
				new Watch("5/hotbar5", PhysKey.keyboard(GLFW.GLFW_KEY_5), options.keyHotbarSlots[4], -1),
				new Watch("LMB/attack", MOUSE_LEFT, options.keyAttack, -1));

		for (Watch watch : watches) {
			InputConstants.Key bound = ((KeyMappingAccessor) watch.mapping()).mymod$getKey();
			boolean matches = watch.key().mouse()
					? bound.getType() == InputConstants.Type.MOUSE && bound.getValue() == watch.key().code()
					: bound.getType() == InputConstants.Type.KEYSYM && bound.getValue() == watch.key().code();

			if (!matches) {
				throw new IllegalStateException(watch.name() + " is bound to " + bound.getName() + "; the self-test needs the default controls");
			}
		}
	}

	private void createWorld(Minecraft mc) {
		Path saves = mc.getLevelSource().getBaseDir();

		try (Stream<Path> old = Files.list(saves)) {
			for (Path dir : old.filter(p -> p.getFileName().toString().startsWith(WORLD_NAME)).toList()) {
				deleteTree(dir);
			}
		} catch (IOException e) {
			LOGGER.warn("Could not delete old self-test worlds", e);
		}

		var previous = mc.screen;
		CreateWorldScreen.openFresh(mc, () -> mc.setScreen(previous));

		if (!(mc.screen instanceof CreateWorldScreen screen)) {
			throw new IllegalStateException("CreateWorldScreen did not open");
		}

		WorldCreationUiState state = screen.getUiState();
		state.setName(WORLD_NAME);
		state.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
		Holder<WorldPreset> flat = state.getSettings().worldgenLoadContext().lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT);
		state.setWorldType(new WorldCreationUiState.WorldTypeEntry(flat));
		state.setSeed("1");
		state.setGenerateStructures(false);
		state.getGameRules().set(GameRules.ADVANCE_TIME, false, null);
		state.getGameRules().set(GameRules.ADVANCE_WEATHER, false, null);
		state.getGameRules().set(GameRules.SPAWN_MOBS, false, null);
		((CreateWorldScreenInvoker) screen).mymod$onCreate();
	}

	private void preparePlayer(Minecraft mc) {
		// Looking straight up at the sky: attack clicks hit nothing.
		mc.player.setXRot(-90f);
		mc.player.setYRot(0f);
	}

	private static void deleteTree(Path dir) throws IOException {
		try (Stream<Path> walk = Files.walk(dir)) {
			for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(path);
			}
		}
	}

	// ---------------------------------------------------------------- plans

	private record Planned(PhysKey key, long down, long up, boolean repeat) {
	}

	private static final class Plan {
		String name = "";
		final List<Planned> presses = Collections.synchronizedList(new ArrayList<>());
		final List<PressHandle> handles = Collections.synchronizedList(new ArrayList<>());
		volatile boolean submitting;
		/** Presses at the boundary ms of their tick (for the report). */
		long boundaryMsCases;

		boolean finished() {
			if (submitting) {
				return false;
			}

			synchronized (handles) {
				for (PressHandle handle : handles) {
					if (!handle.isFinished()) {
						return false;
					}
				}
			}

			return true;
		}
	}

	private static PressOpts noRepeat() {
		return PressOpts.owner("selftest").repeat(false);
	}

	private static void press(Plan plan, VKey key, PhysKey physical, long downAt, long hold, PressOpts opts) {
		PressHandle handle = Keys.pressAt(key, downAt, hold, opts);
		plan.handles.add(handle);
		plan.presses.add(new Planned(physical, downAt, downAt + hold, opts.repeat()));
	}

	private static void press(Plan plan, VKey key, long downAt, long hold, PressOpts opts) {
		press(plan, key, physical(key), downAt, hold, opts);
	}

	private static PhysKey physical(VKey key) {
		return switch (key.kind()) {
			case KEYBOARD -> PhysKey.keyboard(key.code());
			case MOUSE -> PhysKey.mouseButton(key.code());
			case BOUND -> throw new IllegalArgumentException("pass the physical key for bound keys");
		};
	}

	private static long randomHold(Random random) {
		return switch (random.nextInt(14)) {
			case 0, 1 -> 1;
			case 2 -> 2;
			case 3 -> 3;
			case 4 -> 5;
			case 5 -> 10;
			case 6 -> 25;
			case 7 -> 49;
			case 8 -> 50;
			case 9 -> 51;
			case 10 -> 100;
			case 11 -> 150;
			default -> 1 + random.nextInt(400);
		};
	}

	private final Random random = new Random(20261219L);

	private Plan planRandomHolds(Minecraft mc) {
		Plan plan = new Plan();
		long start = Keys.now() + 100;
		VKey[] raw = {VKey.W, VKey.A, VKey.S, VKey.D, VKey.SPACE, VKey.LEFT_SHIFT};
		PhysKey[] phys = {W, A, S, D, SPACE, LSHIFT};
		VKey[] bound = {GameKeys.forward(), GameKeys.left(), GameKeys.back(), GameKeys.right(), GameKeys.jump(), GameKeys.sneak()};

		for (int i = 0; i < 70; i++) {
			int k = random.nextInt(raw.length);
			// Some through the game's key bindings, which resolve to the same physical keys.
			VKey key = random.nextInt(4) == 0 ? bound[k] : raw[k];
			press(plan, key, phys[k], start + random.nextInt(3_000), randomHold(random), noRepeat());
		}

		return plan;
	}

	private Plan planEdges(Minecraft mc) {
		Plan plan = new Plan();
		double mspt = VirtualKeyboard.clock().msPerTick();
		double next = VirtualKeyboard.clock().nextTickBoundary();

		for (int j = 0; j < 12; j++) {
			double b = next + (4 + 3 * j) * mspt;
			long f = (long) Math.floor(b);
			press(plan, VKey.W, f - 1, 2, noRepeat());        // held over the boundary
			press(plan, VKey.D, f, 1, noRepeat());            // pressed in the boundary ms
			press(plan, VKey.A, f + 1, 1, noRepeat());        // pressed 1 ms after it
			press(plan, VKey.S, f - 1, 1, noRepeat());        // released in the boundary ms
			press(plan, VKey.DIGIT_1, f, 1, noRepeat());      // click in the boundary ms
			press(plan, VKey.DIGIT_2, f + 1, 1, noRepeat());  // click 1 ms after it
		}

		return plan;
	}

	private Plan planClicks(Minecraft mc) {
		Plan plan = new Plan();
		long start = Keys.now() + 100;

		for (int i = 0; i < 30; i++) {
			press(plan, VKey.DIGIT_3, start + random.nextInt(2_500), 1 + random.nextInt(20), noRepeat());
		}

		press(plan, VKey.DIGIT_5, start + 300, 1_200, noRepeat());
		return plan;
	}

	private Plan planRepeat(Minecraft mc) {
		Plan plan = new Plan();
		press(plan, VKey.DIGIT_4, Keys.now() + 100, 1_200, PressOpts.owner("selftest"));
		return plan;
	}

	private Plan planOtherThread(Minecraft mc) {
		Plan plan = new Plan();
		plan.submitting = true;
		VKey[] keys = {VKey.W, VKey.A, VKey.S, VKey.D};
		Thread thread = new Thread(() -> {
			Random r = new Random(7);

			try {
				for (int i = 0; i < 40; i++) {
					press(plan, keys[r.nextInt(keys.length)], Keys.now() + 40 + r.nextInt(360), randomHold(r), noRepeat());
					Thread.sleep(20 + r.nextInt(60));
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} finally {
				plan.submitting = false;
			}
		}, "mymod-selftest-presser");
		thread.setDaemon(true);
		thread.start();
		return plan;
	}

	private Plan planMouse(Minecraft mc) {
		Plan plan = new Plan();
		long start = Keys.now() + 100;

		for (int i = 0; i < 20; i++) {
			VKey key = i % 4 == 0 ? GameKeys.attack() : VKey.MOUSE_LEFT;
			press(plan, key, MOUSE_LEFT, start + random.nextInt(1_500), 1 + random.nextInt(30), noRepeat());
		}

		return plan;
	}

	// ---------------------------------------------------------------- seenByTick

	private record SeenCheck(long tick, PressHandle handle) {
	}

	private int seenByTickRemaining;
	private Plan seenControl = new Plan();
	private final List<SeenCheck> seenChecks = new ArrayList<>();

	private void startSeenByTick() {
		seenChecks.clear();
		seenControl = new Plan();
		seenControl.name = phaseName() + " D: plain press made inside the tick";
		seenByTickRemaining = 10;
	}

	private void evaluateSeenByTick() {
		int w = watchIndex(W);

		for (SeenCheck check : seenChecks) {
			TickRec tick = tickByIndex.get(check.tick());
			TickRec next = tickByIndex.get(check.tick() + 1);
			String where = phaseName() + " D tick " + check.tick() + ": ";
			check(tick != null && tick.head && tick.down[w], where + "pressThisTick(W, 1 ms) not seen by its tick");
			check(next != null && next.head && !next.down[w], where + "pressThisTick(W, 1 ms) still seen by the next tick");
			check(check.handle().downTick() == check.tick(), where + "downTick " + check.handle().downTick());
			check(check.handle().ticksHeld() == 1, where + "ticksHeld " + check.handle().ticksHeld());
			check(!check.handle().wasLate(), where + "marked late");
		}
	}

	// ---------------------------------------------------------------- chat and screens

	private List<PressHandle> typing = List.of();
	private @Nullable PressHandle heldW;
	private static final String CHAT_TEXT = "Hello World! 123";

	private void addChatSteps() {
		steps.add(action("G: open chat with T", mc -> Keys.press(VKey.T, 30, noRepeat())));
		steps.add(waitUntil("the chat screen", mc -> mc.screen instanceof ChatScreen, 40));
		steps.add(waitTicks(2));
		steps.add(action("G: type", mc -> typing = Keys.type(CHAT_TEXT, 35)));
		steps.add(waitUntil("typing", mc -> typing.stream().allMatch(PressHandle::isFinished), 20 * 10));
		steps.add(waitTicks(3));
		steps.add(action("G: check typed text", mc -> {
			String value = mc.screen instanceof ChatScreen chat ? ((ChatScreenAccessor) chat).mymod$getInput().getValue() : "<no chat screen>";
			check(CHAT_TEXT.equals(value), "chat box has '" + value + "', expected '" + CHAT_TEXT + "'");
			Keys.press(VKey.ENTER, 20, noRepeat());
		}));
		steps.add(waitUntil("chat to close", mc -> mc.screen == null, 40));
		steps.add(waitTicks(3));
		steps.add(action("G: check sent message", mc -> {
			var recent = mc.gui.getChat().getRecentChat();
			String last = recent.isEmpty() ? "<none>" : recent.get(recent.size() - 1);
			check(CHAT_TEXT.equals(last), "last sent chat is '" + last + "', expected '" + CHAT_TEXT + "'");
			// Restoring held keys after a screen closes happens when the game grabs the mouse, which needs focus.
			mc.setWindowActive(true);
			heldW = Keys.hold(VKey.W, noRepeat());
		}));
		steps.add(waitTicks(3));
		steps.add(action("G: W held", mc -> {
			check(mc.options.keyUp.isDown(), "held W not down before opening a screen");
			Keys.press(VKey.T, 30, noRepeat());
		}));
		steps.add(waitUntil("the chat screen", mc -> mc.screen instanceof ChatScreen, 40));
		steps.add(waitTicks(2));
		steps.add(action("G: screen open", mc -> {
			check(!mc.options.keyUp.isDown(), "W mapping still down while a screen is open (the game releases mappings)");
			check(Keys.isHeld(VKey.W), "virtual W was released by opening a screen");
			Keys.press(VKey.ESCAPE, 20, noRepeat());
		}));
		steps.add(waitUntil("chat to close", mc -> mc.screen == null, 40));
		steps.add(waitTicks(2));
		steps.add(action("G: screen closed", mc -> {
			check(mc.options.keyUp.isDown(), "held W not restored after the screen closed (window active: " + mc.isWindowActive() + ")");
			heldW.release();
		}));
		steps.add(waitTicks(3));
		steps.add(action("G: W released", mc -> check(!mc.options.keyUp.isDown(), "W still down after release")));
	}

	// ---------------------------------------------------------------- phases

	private static final class PhaseStats {
		final int fps;
		long startMs;
		long endMs;
		long startFrames;
		long endFrames;
		long firstTick;
		long lastTick;
		long checks;
		long failures;
		long boundaryCases;

		PhaseStats(int fps) {
			this.fps = fps;
		}
	}

	private @Nullable PhaseStats phase;
	private final List<PhaseStats> phases = new ArrayList<>();

	private void beginPhase(int fps) {
		PhaseStats stats = new PhaseStats(fps);
		stats.startMs = Util.getMillis();
		stats.startFrames = frames;
		stats.firstTick = VirtualKeyboard.clock().currentTick() + 1;
		phase = stats;
		phases.add(stats);
	}

	private void endPhase() {
		PhaseStats stats = phase;

		if (stats != null) {
			stats.endMs = Util.getMillis();
			stats.endFrames = frames;
			stats.lastTick = VirtualKeyboard.clock().currentTick();
		}

		phase = null;
	}

	private String phaseName() {
		return phase != null ? phase.fps + "fps" : "setup";
	}

	// ---------------------------------------------------------------- checking

	private long checks;
	private long failures;
	private final List<String> failureLines = new ArrayList<>();

	private void check(boolean ok, String what) {
		checks++;

		if (phase != null) {
			phase.checks++;
		}

		if (!ok) {
			fail("FAIL", what);
		}
	}

	private void fail(String kind, String what) {
		failures++;

		if (phase != null) {
			phase.failures++;
		}

		if (failureLines.size() < MAX_LISTED_FAILURES) {
			failureLines.add(kind + " " + what);
		}

		LOGGER.warn("[self-test] {} {}", kind, what);
	}

	private int watchIndex(PhysKey key) {
		for (int i = 0; i < watches.size(); i++) {
			if (watches.get(i).key().equals(key)) {
				return i;
			}
		}

		throw new IllegalArgumentException("not watched: " + key);
	}

	/** Every tick around the plan against the oracle, for every key the plan uses. */
	private void evaluate(Plan plan) {
		List<Planned> presses;

		synchronized (plan.presses) {
			presses = List.copyOf(plan.presses);
		}

		if (presses.isEmpty()) {
			return;
		}

		long from = presses.stream().mapToLong(Planned::down).min().orElseThrow() - 120;
		long to = presses.stream().mapToLong(Planned::up).max().orElseThrow() + 120;
		Map<PhysKey, Oracle> oracles = new HashMap<>();

		for (Planned p : presses) {
			oracles.computeIfAbsent(p.key(), k -> new Oracle(k, presses));
		}

		long boundaryCases = 0;
		long before = failures;
		int compared = 0;

		for (int i = 1; i < ticks.size(); i++) {
			TickRec rec = ticks.get(i);
			TickRec prev = ticks.get(i - 1);

			if (rec.boundary < from || rec.boundary > to || !rec.head || !prev.head || prev.index != rec.index - 1 || rec.screenOpen) {
				continue;
			}

			compared++;

			for (Map.Entry<PhysKey, Oracle> entry : oracles.entrySet()) {
				int w = watchIndex(entry.getKey());
				Watch watch = watches.get(w);
				Oracle oracle = entry.getValue();
				boolean expectedDown = oracle.downAt(rec.boundary);
				int expectedClicks = oracle.clicksIn(prev.boundary, rec.boundary);
				int clicks = rec.clicksHead[w] - prev.clicksTail[w];
				String where = plan.name + " tick " + rec.index + " B=" + fmt(rec.boundary) + " " + watch.name() + ": ";
				check(rec.down[w] == expectedDown, where + "down " + rec.down[w] + ", expected " + expectedDown + oracle.near(rec.boundary));
				check(clicks == expectedClicks, where + "clicks " + clicks + ", expected " + expectedClicks + oracle.near(rec.boundary));

				if (watch.inputField() >= 0 && rec.input != null) {
					check(inputField(rec.input, watch.inputField()) == expectedDown,
							where + "player input " + inputField(rec.input, watch.inputField()) + ", expected " + expectedDown);
				}

				if (oracle.hasEdgeAt(rec.boundary)) {
					boundaryCases++;
				}
			}
		}

		check(compared > 0, plan.name + ": no ticks to compare");
		plan.boundaryMsCases = boundaryCases;

		if (phase != null) {
			phase.boundaryCases += boundaryCases;
		}

		LOGGER.info("[self-test] {}: {} ticks compared, {} presses, {} at the boundary ms, {} failures", plan.name, compared, presses.size(),
				boundaryCases, failures - before);
	}

	private static boolean inputField(Input input, int field) {
		return switch (field) {
			case 0 -> input.forward();
			case 1 -> input.backward();
			case 2 -> input.left();
			case 3 -> input.right();
			case 4 -> input.jump();
			case 5 -> input.shift();
			default -> throw new IllegalArgumentException();
		};
	}

	/**
	 * The physical key model for one key: releases before presses in the same ms, overlapping presses merged, and
	 * auto-repeat (500 ms, then every 33 ms) for a hold whose first press repeats.
	 */
	private static final class Oracle {
		private final List<long[]> transitions = new ArrayList<>(); // {time, 1 press / 0 release}
		private final List<Long> repeats = new ArrayList<>();
		private final List<Long> edges = new ArrayList<>();

		Oracle(PhysKey key, List<Planned> all) {
			List<Planned> presses = all.stream().filter(p -> p.key().equals(key)).toList();
			List<long[]> marks = new ArrayList<>(); // {time, 0 up / 1 down, order, repeat}

			for (int i = 0; i < presses.size(); i++) {
				Planned p = presses.get(i);
				marks.add(new long[] {p.down(), 1, i, p.repeat() ? 1 : 0});
				marks.add(new long[] {p.up(), 0, i, 0});
				edges.add(p.down());
				edges.add(p.up());
			}

			marks.sort(Comparator.<long[]>comparingLong(m -> m[0]).thenComparingLong(m -> m[1]).thenComparingLong(m -> m[2]));
			int count = 0;
			long holdStart = 0;
			boolean holdRepeats = false;

			for (long[] mark : marks) {
				if (mark[1] == 0) {
					count--;

					if (count == 0) {
						transitions.add(new long[] {mark[0], 0});

						if (holdRepeats && !key.mouse()) {
							for (long t = holdStart + REPEAT_DELAY; t < mark[0]; t += REPEAT_INTERVAL) {
								repeats.add(t);
							}
						}
					}
				} else {
					count++;

					if (count == 1) {
						transitions.add(new long[] {mark[0], 1});
						holdStart = mark[0];
						holdRepeats = mark[3] == 1;
					}
				}
			}
		}

		boolean downAt(double time) {
			boolean down = false;

			for (long[] t : transitions) {
				if (t[0] > time) {
					break;
				}

				down = t[1] == 1;
			}

			return down;
		}

		int clicksIn(double after, double upTo) {
			int clicks = 0;

			for (long[] t : transitions) {
				if (t[1] == 1 && t[0] > after && t[0] <= upTo) {
					clicks++;
				}
			}

			for (long t : repeats) {
				if (t > after && t <= upTo) {
					clicks++;
				}
			}

			return clicks;
		}

		/** A press or release in the boundary's own millisecond. */
		boolean hasEdgeAt(double boundary) {
			long ms = (long) Math.floor(boundary);
			return edges.contains(ms);
		}

		String near(double time) {
			StringBuilder sb = new StringBuilder(" (edges near B:");

			for (long[] t : transitions) {
				if (Math.abs(t[0] - time) <= 60) {
					sb.append(' ').append(t[1] == 1 ? "down@" : "up@").append(t[0]);
				}
			}

			return sb.append(')').toString();
		}
	}

	// ---------------------------------------------------------------- finish

	private void finish(Minecraft mc) {
		if (finished) {
			return;
		}

		finished = true;
		endPhase();
		Keys.releaseEverything();

		try {
			checkClockAndEvents();
		} catch (Throwable t) {
			fail("ERROR", "clock check threw " + t);
		}

		List<String> report = buildReport();
		Path file = mc.gameDirectory.toPath().resolve("mymod-keyboard-selftest.txt");

		try {
			Files.write(file, report, StandardCharsets.UTF_8);
		} catch (IOException e) {
			LOGGER.error("Could not write {}", file, e);
		}

		for (String line : report) {
			LOGGER.info("[self-test] {}", line);
		}

		if (optionsSaved) {
			mc.options.pauseOnLostFocus = savedPauseOnLostFocus;
			mc.options.enableVsync().set(savedVsync);
			mc.options.framerateLimit().set(savedFps);
			mc.options.toggleCrouch().set(savedToggleCrouch);
			mc.options.toggleSprint().set(savedToggleSprint);
			mc.options.save();
		}

		mc.stop();
	}

	private long clockChecked;
	private long clockFailures;
	private long eventsChecked;
	private long eventsLate;

	/** Tick boundaries against frame times, and every delivered event against its tick. */
	private void checkClockAndEvents() {
		TickRec prev = null;

		for (TickRec rec : ticks) {
			if (!rec.inPhase) {
				prev = rec;
				continue;
			}

			clockChecked++;
			boolean ok = rec.scheduled && rec.boundary >= rec.prevFrameMs - 1e-3 && rec.boundary <= rec.frameMs + 1e-6;

			if (prev != null && prev.index == rec.index - 1 && prev.inPhase) {
				double spacing = rec.boundary - prev.boundary;
				double slots = Math.rint(spacing / 50.0);
				ok &= slots >= 1 && Math.abs(spacing - slots * 50.0) < 1e-3;
			}

			if (!ok) {
				clockFailures++;
				fail("FAIL", "tick " + rec.index + " boundary " + fmt(rec.boundary) + " frame " + rec.frameMs + " previous frame " + rec.prevFrameMs
						+ (prev != null ? " previous boundary " + fmt(prev.boundary) : ""));
			}

			checks++;
			prev = rec;
		}

		for (InputScheduler.DeviceEvent event : events) {
			if (event.handle() == null) {
				continue;
			}

			TickRec rec = tickByIndex.get(event.tick());
			TickRec before = tickByIndex.get(event.tick() - 1);

			if (rec == null || before == null || !rec.inPhase) {
				continue;
			}

			eventsChecked++;
			checks++;

			if (event.late()) {
				eventsLate++;
			} else if (!event.forced() && !(before.boundary < event.timeMs() && event.timeMs() <= rec.boundary)) {
				fail("FAIL", event + " delivered to tick " + event.tick() + " but its time is outside (" + fmt(before.boundary) + ", " + fmt(rec.boundary) + "]");
			}
		}
	}

	private List<String> buildReport() {
		List<String> out = new ArrayList<>();
		out.add("Virtual keyboard self-test, Minecraft 1.21.11");
		out.add("Result: " + (failures == 0 ? "PASS" : "FAIL") + " (" + checks + " checks, " + failures + " failures)");
		out.add("");
		out.add("Rule: tick k sees a key down iff a press has down <= B_k < up; it gets one click per press or repeat in (B_k-1, B_k].");
		out.add("B_k = when the frame timer made tick k due (game clock, ms). Lateness = how long after B_k the tick actually ran.");
		out.add("");
		out.add(String.format(Locale.ROOT, "%-8s %9s %7s %7s %14s %14s %8s %8s %10s", "target", "real fps", "frames", "ticks",
				"lateness mean", "lateness max", "checks", "fails", "edge-ms"));

		for (PhaseStats stats : phases) {
			long elapsed = Math.max(1, stats.endMs - stats.startMs);
			double fps = (stats.endFrames - stats.startFrames) * 1000.0 / elapsed;
			double lateSum = 0;
			double lateMax = 0;
			long n = 0;

			for (TickRec rec : ticks) {
				if (rec.index >= stats.firstTick && rec.index <= stats.lastTick && Double.isFinite(rec.boundary)) {
					double late = rec.frameMs - rec.boundary;
					lateSum += late;
					lateMax = Math.max(lateMax, late);
					n++;
				}
			}

			out.add(String.format(Locale.ROOT, "%-8s %9.1f %7d %7d %11.2f ms %11.2f ms %8d %8d %10d", stats.fps == 260 ? "max" : String.valueOf(stats.fps),
					fps, stats.endFrames - stats.startFrames, n, n > 0 ? lateSum / n : 0, lateMax, stats.checks, stats.failures, stats.boundaryCases));
		}

		out.add("");
		out.add("Tick clock: " + clockChecked + " ticks checked (boundary inside its frame window, 50 ms apart), " + clockFailures + " wrong");
		out.add("Delivery: " + eventsChecked + " key events checked against their tick's (B_k-1, B_k], " + eventsLate + " marked late (made after their tick)");
		out.add("edge-ms = key/tick pairs where a press or release fell in the boundary's own millisecond");

		if (!failureLines.isEmpty()) {
			out.add("");
			out.add("Failures (first " + MAX_LISTED_FAILURES + "):");
			out.addAll(failureLines);
		}

		return out;
	}

	private static String fmt(double ms) {
		return String.format(Locale.ROOT, "%.4f", ms);
	}
}
