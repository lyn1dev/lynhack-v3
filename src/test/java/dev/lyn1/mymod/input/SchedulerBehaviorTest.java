package dev.lyn1.mymod.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

/** Hardware-like behaviour of the virtual keyboard, one rule at a time. */
class SchedulerBehaviorTest {
	private static final int SHIFT = GLFW.GLFW_MOD_SHIFT;
	private static final int CTRL = GLFW.GLFW_MOD_CONTROL;

	/** Runs frames every ms from now up to and including {@code endMs}. */
	private static void runTo(SimGame game, long endMs) {
		while (game.now < endMs) {
			game.frame(game.now + 1);
		}
	}

	/** Physical events with their scheduled times (repeats left out). */
	private static List<String> keyLog(SimGame game) {
		return game.events.stream()
				.filter(e -> e.action() != InputScheduler.Action.REPEAT)
				.map(e -> e.action() + " " + e.key() + (e.mods() != 0 ? " m" + e.mods() : "") + " @" + e.timeMs())
				.toList();
	}

	private static List<String> eventLog(List<InputScheduler.DeviceEvent> events) {
		return events.stream().map(e -> e.action() + " " + e.key() + " @" + e.timeMs()).toList();
	}

	private static SimGame game() {
		SimGame game = new SimGame(0);
		game.frame(0);
		return game;
	}

	@Test
	void overlappingPressesOfOneKeyMerge() {
		SimGame game = game();
		game.scheduler.setRepeat(0, 1);
		List<InputScheduler.DeviceEvent> events = new ArrayList<>();
		game.scheduler.addListener(events::add);
		PressHandle first = game.scheduler.pressAt(VKey.W, 100, 100);
		PressHandle second = game.scheduler.pressAt(VKey.W, 150, 100);
		runTo(game, 400);
		assertEquals(List.of("PRESS key87 @100", "RELEASE key87 @250"), eventLog(events));
		assertEquals(PressHandle.State.RELEASED, first.state());
		assertEquals(PressHandle.State.RELEASED, second.state());
	}

	@Test
	void retriggerPressesAgain() {
		SimGame game = game();
		game.scheduler.setRepeat(0, 1);
		List<InputScheduler.DeviceEvent> events = new ArrayList<>();
		game.scheduler.addListener(events::add);
		game.scheduler.pressAt(VKey.W, 100, 100);
		game.scheduler.pressAt(VKey.W, 150, 20, PressOpts.DEFAULT.retrigger(true));
		runTo(game, 400);
		// The retrigger re-press merges back into the first hold, which ends it at 200.
		assertEquals(List.of("PRESS key87 @100", "RELEASE key87 @150", "PRESS key87 @150", "RELEASE key87 @200"), eventLog(events));
	}

	@Test
	void backToBackPressesAreTwoClicks() {
		SimGame game = game();
		game.scheduler.setRepeat(0, 1);
		List<InputScheduler.DeviceEvent> events = new ArrayList<>();
		game.scheduler.addListener(events::add);
		game.scheduler.pressAt(VKey.MOUSE_LEFT, 100, 10);
		game.scheduler.pressAt(VKey.MOUSE_LEFT, 110, 10);
		runTo(game, 200);
		assertEquals(List.of("PRESS mouse0 @100", "RELEASE mouse0 @110", "PRESS mouse0 @110", "RELEASE mouse0 @120"), eventLog(events));
	}

	@Test
	void heldKeyRepeatsLikeWindows() {
		SimGame game = game();
		List<InputScheduler.DeviceEvent> events = new ArrayList<>();
		game.scheduler.addListener(events::add);
		game.scheduler.pressAt(VKey.DIGIT_4, 1_000, 1_200);
		runTo(game, 3_000);
		List<Long> repeats = events.stream().filter(e -> e.action() == InputScheduler.Action.REPEAT).map(InputScheduler.DeviceEvent::timeMs).toList();
		List<Long> expected = new ArrayList<>();

		for (long t = 1_500; t < 2_200; t += 33) {
			expected.add(t);
		}

		assertEquals(expected, repeats);
		assertEquals(22, repeats.size());
		// Each repeat also types the character again.
		assertEquals("4".repeat(23), game.device.typed.toString());
	}

	@Test
	void newestKeyTakesOverRepeat() {
		SimGame game = game();
		List<InputScheduler.DeviceEvent> events = new ArrayList<>();
		game.scheduler.addListener(events::add);
		game.scheduler.pressAt(VKey.A, 0, 2_000);
		game.scheduler.pressAt(VKey.B, 700, 600);
		runTo(game, 2_500);
		List<String> repeats = events.stream().filter(e -> e.action() == InputScheduler.Action.REPEAT).map(e -> e.key() + "@" + e.timeMs()).toList();
		assertEquals(List.of("key65@500", "key65@533", "key65@566", "key65@599", "key65@632", "key65@665", "key65@698",
				"key66@1200", "key66@1233", "key66@1266", "key66@1299"), repeats);
	}

	@Test
	void repeatCanBeTurnedOffPerPress() {
		SimGame game = game();
		List<InputScheduler.DeviceEvent> events = new ArrayList<>();
		game.scheduler.addListener(events::add);
		game.scheduler.pressAt(VKey.DIGIT_5, 0, 1_500, PressOpts.DEFAULT.repeat(false));
		runTo(game, 2_000);
		assertTrue(events.stream().noneMatch(e -> e.action() == InputScheduler.Action.REPEAT));
	}

	@Test
	void mouseButtonsNeverRepeatOrType() {
		SimGame game = game();
		game.scheduler.pressAt(VKey.MOUSE_RIGHT, 0, 1_500);
		runTo(game, 2_000);
		assertEquals(List.of("PRESS mouse1 @0", "RELEASE mouse1 @1500"), keyLog(game));
		assertEquals("", game.device.typed.toString());
	}

	@Test
	void typingUsesShiftAndSendsCharacters() {
		SimGame game = game();
		game.scheduler.typeAt(100, "Hi!", 20, 10, PressOpts.DEFAULT);
		runTo(game, 300);
		assertEquals(List.of(
				"PRESS key340 m1 @100", "PRESS key72 m1 @100", "RELEASE key72 m1 @110", "RELEASE key340 @110",
				"PRESS key73 @120", "RELEASE key73 @130",
				"PRESS key340 m1 @140", "PRESS key49 m1 @140", "RELEASE key49 m1 @150", "RELEASE key340 @150"), keyLog(game));
		assertEquals("Hi!", game.device.typed.toString());
		// The character comes right after its key press, with the same modifiers.
		List<FakeDevice.Call> calls = game.device.calls;
		assertEquals("char", calls.get(2).kind());
		assertEquals(SHIFT, calls.get(2).mods());
	}

	@Test
	void typesEveryPrintableAsciiCharacter() {
		SimGame game = game();
		StringBuilder text = new StringBuilder();

		for (char c = ' '; c <= '~'; c++) {
			text.append(c);
		}

		game.scheduler.type(text.toString(), 4);
		runTo(game, 1_000);
		assertEquals(text.toString(), game.device.typed.toString());
		assertThrows(IllegalArgumentException.class, () -> game.scheduler.type("é", 10));
		assertThrows(IllegalArgumentException.class, () -> game.scheduler.type("a\nb", 10));
	}

	@Test
	void capsLockAndCtrlChangeCharacters() {
		SimGame game = game();
		game.scheduler.pressAt(VKey.CAPS_LOCK, 10, 5);
		game.scheduler.pressAt(VKey.A, 20, 5);           // A
		game.scheduler.pressAt(VKey.LEFT_SHIFT, 30, 20);
		game.scheduler.pressAt(VKey.A, 35, 5);           // a (shift undoes caps)
		game.scheduler.pressAt(VKey.CAPS_LOCK, 60, 5);
		game.scheduler.pressAt(VKey.A, 70, 5);           // a
		game.scheduler.pressAt(VKey.DIGIT_1, 80, 5);     // 1 (caps doesn't shift digits)
		game.scheduler.chordAt(90, 5, PressOpts.DEFAULT, VKey.LEFT_CONTROL, VKey.A); // nothing typed
		runTo(game, 200);
		assertEquals("Aaa1", game.device.typed.toString());
		InputScheduler.DeviceEvent ctrlA = game.events.stream()
				.filter(e -> e.timeMs() == 90 && e.key().code() == GLFW.GLFW_KEY_A)
				.findFirst().orElseThrow();
		assertEquals(CTRL, ctrlA.mods());
	}

	@Test
	void chordPressesInOrderAndReleasesInReverse() {
		SimGame game = game();
		game.scheduler.chordAt(100, 50, PressOpts.DEFAULT, VKey.LEFT_CONTROL, VKey.LEFT_SHIFT, VKey.T);
		runTo(game, 200);
		assertEquals(List.of("PRESS key341 m2 @100", "PRESS key340 m3 @100", "PRESS key84 m3 @100",
				"RELEASE key84 m3 @150", "RELEASE key340 m2 @150", "RELEASE key341 @150"), keyLog(game));
	}

	@Test
	void holdUntilReleased() {
		SimGame game = game();
		runTo(game, 100);
		PressHandle hold = game.scheduler.hold(VKey.W);
		runTo(game, 160);
		assertTrue(hold.isDown());
		assertTrue(game.scheduler.isHeld(VKey.W));
		assertEquals(PressHandle.OPEN, hold.upMs());
		hold.release();
		runTo(game, 170);
		assertEquals(PressHandle.State.RELEASED, hold.state());
		assertFalse(game.scheduler.isHeld(VKey.W));
		assertEquals(List.of("PRESS key87 @100", "RELEASE key87 @160"), keyLog(game));
	}

	@Test
	void cancelBeforePressSendsNothing() {
		SimGame game = game();
		PressHandle press = game.scheduler.pressAt(VKey.W, 100, 50);
		runTo(game, 50);
		press.cancel();
		runTo(game, 300);
		assertEquals(PressHandle.State.CANCELLED, press.state());
		assertTrue(game.device.calls.isEmpty());
	}

	@Test
	void cancelWhileDownReleasesNow() {
		SimGame game = game();
		game.scheduler.setRepeat(0, 1);
		PressHandle press = game.scheduler.pressAt(VKey.W, 100, 500);
		runTo(game, 200);
		press.cancel();
		runTo(game, 700);
		assertEquals(PressHandle.State.RELEASED, press.state());
		assertEquals(List.of("PRESS key87 @100", "RELEASE key87 @200"), keyLog(game));
	}

	@Test
	void releaseAtMovesTheRelease() {
		SimGame game = game();
		game.scheduler.setRepeat(0, 1);
		PressHandle press = game.scheduler.pressAt(VKey.W, 100, 500);
		press.releaseAt(130);
		PressHandle open = game.scheduler.pressAt(VKey.S, 100, 1);
		open.releaseAt(400);
		runTo(game, 700);
		assertEquals(List.of("PRESS key87 @100", "PRESS key83 @100", "RELEASE key87 @130", "RELEASE key83 @400"), keyLog(game));
	}

	@Test
	void releaseEverythingLetsGoOfAllKeys() {
		SimGame game = game();
		game.scheduler.hold(VKey.W);
		game.scheduler.hold(VKey.MOUSE_LEFT);
		PressHandle later = game.scheduler.pressAt(VKey.D, 500, 10);
		runTo(game, 50);
		game.scheduler.releaseEverything();
		runTo(game, 1_000);
		assertTrue(game.device.downKeys().isEmpty());
		assertEquals(PressHandle.State.CANCELLED, later.state());
		assertFalse(game.scheduler.isHeld(VKey.W));
	}

	@Test
	void cancelAllByOwner() {
		SimGame game = game();
		PressHandle bot = game.scheduler.pressAt(VKey.SPACE, 100, 50, PressOpts.owner("jumpReset"));
		PressHandle other = game.scheduler.pressAt(VKey.W, 100, 50);
		runTo(game, 50);
		game.scheduler.cancelAll("jumpReset");
		runTo(game, 300);
		assertEquals(PressHandle.State.CANCELLED, bot.state());
		assertEquals(PressHandle.State.RELEASED, other.state());
	}

	@Test
	void unresolvableKeyIsRejected() {
		SimGame base = new SimGame(0);
		List<String> calls = new ArrayList<>();
		InputScheduler scheduler = new InputScheduler(base.clock, new Device() {
			@Override
			public void key(int action, int key, int scancode, int mods) {
				calls.add("key " + key);
			}

			@Override
			public void character(int codepoint, int mods) {
				calls.add("char");
			}

			@Override
			public void mouseButton(int action, int button, int mods) {
				calls.add("mouse");
			}
		}, key -> key.equals(VKey.Z) ? null : InputScheduler.resolveDirect(key), () -> base.now);
		PressHandle rejected = scheduler.pressAt(VKey.Z, 0, 10);
		base.timer.advanceTime(100, true);
		base.clock.onFrame(100, 2, 100, base.timer.getGameTimeDeltaPartialTick(true), 50);
		base.now = 100;
		scheduler.deliverFrame();
		assertEquals(PressHandle.State.REJECTED, rejected.state());
		assertTrue(calls.isEmpty());
	}

	@Test
	void callbacksRunOnDownAndUp() {
		SimGame game = game();
		List<String> seen = new ArrayList<>();
		PressOpts opts = PressOpts.DEFAULT
				.onDown(h -> seen.add("down " + h.state() + " tick " + h.downTick()))
				.onUp(h -> seen.add("up " + h.state() + " held " + h.ticksHeld()));
		game.scheduler.pressAt(VKey.W, 120, 100, opts);
		runTo(game, 400);
		// Pressed at 120: first seen by the tick due at 150; released at 220: first missing at the tick due at 250.
		assertEquals(List.of("down DOWN tick 3", "up RELEASED held 2"), seen);
	}

	@Test
	void pressAfterTheBoundaryWaitsForTheNextTickUnlessForced() {
		SimGame game = new SimGame(0);
		List<PressHandle> plain = new ArrayList<>();
		List<PressHandle> forced = new ArrayList<>();
		game.onTickStart = g -> {
			if (g.clock.currentTick() == 3) {
				// Tick 3 is due at 150 but runs in the frame at 153.
				plain.add(g.scheduler.press(VKey.A, 1));
				forced.add(g.scheduler.press(VKey.D, 1, PressOpts.DEFAULT.seenByTick(3)));
			}
		};

		for (long frame : new long[] {0, 30, 60, 90, 120, 153, 180, 203, 230, 260}) {
			game.frame(frame);
		}

		SimGame.Tick third = game.ticks.get(2);
		SimGame.Tick fourth = game.ticks.get(3);
		assertEquals(3, third.index());
		assertTrue(third.down().contains(PhysKey.keyboard(GLFW.GLFW_KEY_D)), "forced press seen by its tick");
		assertFalse(fourth.down().contains(PhysKey.keyboard(GLFW.GLFW_KEY_D)), "forced 1 ms press released after its tick");
		assertFalse(third.down().contains(PhysKey.keyboard(GLFW.GLFW_KEY_A)));
		assertEquals(1, fourth.clicks().getOrDefault(PhysKey.keyboard(GLFW.GLFW_KEY_A), 0), "plain press clicks in the next tick");
		assertEquals(4, plain.getFirst().downTick());
		assertEquals(3, forced.getFirst().downTick());
		assertEquals(1, forced.getFirst().ticksHeld());
	}

	@Test
	void lateTickIsCaughtByTheFirstTickAfterIt() {
		SimGame game = game();
		runTo(game, 120);
		// Made at 120 for time 80: tick 1 (B=50) is past, tick 2 (B=100) already ran; tick 3 gets it.
		PressHandle press = game.scheduler.pressAt(VKey.W, 80, 5);
		runTo(game, 300);
		assertEquals(3, press.downTick());
		assertTrue(press.wasLate());
	}

	@Test
	void releasingAMovedPressUsesItsNewTime() {
		SimGame game = new SimGame(0);
		List<PressHandle> moved = new ArrayList<>();
		game.onTickStart = g -> {
			if (g.clock.currentTick() == 2) {
				// Due at 1000 but forced into tick 2 (B=100): it goes down at 100 and keeps its 65 ms hold.
				moved.add(g.scheduler.pressAt(VKey.W, 1_000, 65, PressOpts.DEFAULT.repeat(false).seenByTick(2)));
			}
		};

		for (long frame : new long[] {0, 30, 60, 90, 110}) {
			game.frame(frame);
		}

		PressHandle press = moved.getFirst();
		// The last ms tick 2 can see (its boundary is 100 up to the timer's float rounding).
		long movedTo = (long) Math.floor(game.ticks.get(1).boundary());
		assertEquals(movedTo, press.downMs());
		assertEquals(movedTo + 65, press.upMs());
		press.release();
		game.frame(130);
		assertEquals(List.of("PRESS key87 @" + movedTo, "RELEASE key87 @110"), keyLog(game));
	}

	@Test
	void releaseEverythingLetsGoOfModifiersLast() {
		SimGame game = game();
		game.scheduler.setRepeat(0, 1);
		game.scheduler.hold(VKey.LEFT_SHIFT);
		game.scheduler.hold(VKey.A);
		game.scheduler.hold(VKey.MOUSE_LEFT);
		runTo(game, 20);
		game.scheduler.releaseEverything();
		runTo(game, 40);
		assertEquals(List.of("PRESS key340 m1 @0", "PRESS key65 m1 @0", "PRESS mouse0 m1 @0",
				"RELEASE key65 m1 @20", "RELEASE mouse0 m1 @20", "RELEASE key340 @20"), keyLog(game));
	}

	@Test
	void timesThatOverflowAreRejected() {
		SimGame game = game();
		assertThrows(ArithmeticException.class, () -> game.scheduler.pressIn(VKey.W, Long.MAX_VALUE, 10));
		assertThrows(ArithmeticException.class, () -> game.scheduler.pressAt(VKey.W, Long.MAX_VALUE - 5, 10));
	}

	@Test
	void holdMustBeAtLeastOneMs() {
		SimGame game = game();
		assertThrows(IllegalArgumentException.class, () -> game.scheduler.press(VKey.W, 0));
		assertThrows(IllegalArgumentException.class, () -> game.scheduler.type("ab", 1));
	}

	@Test
	void manyThreadsPressingAtOnce() throws InterruptedException {
		SimGame game = game();
		game.scheduler.setRepeat(0, 1);
		int threads = 8;
		int perThread = 2_000;
		ConcurrentLinkedQueue<PressHandle> handles = new ConcurrentLinkedQueue<>();
		CountDownLatch done = new CountDownLatch(threads);
		AtomicInteger errors = new AtomicInteger();
		VKey[] keys = {VKey.W, VKey.A, VKey.S, VKey.D, VKey.SPACE, VKey.MOUSE_LEFT, VKey.E, VKey.Q};

		for (int t = 0; t < threads; t++) {
			int seed = t;
			Thread thread = new Thread(() -> {
				Random random = new Random(seed);

				try {
					for (int i = 0; i < perThread; i++) {
						long base = game.scheduler.now();
						PressHandle handle = game.scheduler.pressAt(keys[random.nextInt(keys.length)], base + random.nextInt(300), 1 + random.nextInt(80));

						if (random.nextInt(20) == 0) {
							handle.cancel();
						} else if (random.nextInt(20) == 0) {
							handle.releaseIn(random.nextInt(30));
						}

						handles.add(handle);

						if (i % 50 == 0) {
							Thread.sleep(1);
						}
					}
				} catch (Throwable e) {
					errors.incrementAndGet();
					e.printStackTrace();
				} finally {
					done.countDown();
				}
			});
			thread.start();
		}

		long t = game.now;

		while (done.getCount() > 0) {
			game.frame(++t);
		}

		assertTrue(done.await(10, TimeUnit.SECONDS));
		runTo(game, t + 1_000);
		assertEquals(0, errors.get());
		assertEquals(threads * perThread, handles.size());

		for (PressHandle handle : handles) {
			assertTrue(handle.state() == PressHandle.State.RELEASED || handle.state() == PressHandle.State.CANCELLED, handle::toString);
		}

		assertTrue(game.device.downKeys().isEmpty(), "keys left down: " + game.device.downKeys());
	}
}
