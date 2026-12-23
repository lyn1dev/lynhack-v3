package dev.lyn1.mymod.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.glfw.GLFW;

/**
 * The scheduler in a copy of the game loop, at many frame rates, against an oracle: tick k sees a key down exactly
 * when some press of it has {@code down <= B_k < up}, and it gets one click per physical press in
 * {@code (B_k-1, B_k]}.
 */
class SchedulerSimTest {
	private static final VKey[] KEYS = {
			VKey.W, VKey.A, VKey.S, VKey.D, VKey.SPACE, VKey.LEFT_SHIFT, VKey.MOUSE_LEFT, VKey.MOUSE_RIGHT
	};

	static Stream<FrameProfile> profiles() {
		return FrameProfile.all().stream();
	}

	private record Planned(PhysKey key, long down, long up, int order) {
	}

	@ParameterizedTest
	@MethodSource("profiles")
	void everyTickSeesExactlyTheKeysHeldAtItsBoundary(FrameProfile profile) {
		long start = 20_000;
		SimGame game = new SimGame(start);
		game.scheduler.setRepeat(0, 1);
		Random random = new Random(profile.name().hashCode() * 31L);
		List<Planned> plan = new ArrayList<>();
		long from = start + 300;
		long to = start + 60_000;

		for (int i = 0; i < 4_000; i++) {
			VKey key = KEYS[random.nextInt(KEYS.length)];
			long down = from + random.nextInt((int) (to - from));
			long hold = randomHold(random);
			game.scheduler.pressAt(key, down, hold);
			plan.add(new Planned(phys(key), down, down + hold, plan.size()));
		}

		// Presses and releases in the millisecond before, at, and after tick slots.
		for (long slot = 10; slot < 1_190; slot += 3) {
			long boundary = start + slot * 50;
			VKey key = KEYS[(int) (slot % KEYS.length)];

			for (int offset = -1; offset <= 1; offset++) {
				long hold = offset == 0 ? 50 : 1;
				game.scheduler.pressAt(key, boundary + offset * 2L, hold);
				plan.add(new Planned(phys(key), boundary + offset * 2L, boundary + offset * 2L + hold, plan.size()));
			}
		}

		profile.run(game, to + 2_500, random);
		List<String> mismatches = new ArrayList<>();
		Map<PhysKey, Oracle> oracles = new HashMap<>();

		for (VKey key : KEYS) {
			oracles.put(phys(key), new Oracle(plan.stream().filter(p -> p.key().equals(phys(key))).toList()));
		}

		double previousBoundary = Double.NEGATIVE_INFINITY;
		long checkedTicks = 0;

		for (SimGame.Tick tick : game.ticks) {
			double boundary = tick.boundary();

			for (VKey key : KEYS) {
				PhysKey pk = phys(key);
				Oracle oracle = oracles.get(pk);
				boolean expectedDown = oracle.downAt(boundary);
				boolean actualDown = tick.down().contains(pk);
				int expectedClicks = oracle.pressesIn(previousBoundary, boundary);
				int actualClicks = tick.clicks().getOrDefault(pk, 0);

				if (expectedDown != actualDown || expectedClicks != actualClicks) {
					mismatches.add("tick " + tick.index() + " B=" + boundary + " " + pk + ": down " + actualDown + " (expected "
							+ expectedDown + "), clicks " + actualClicks + " (expected " + expectedClicks + ")");
				}
			}

			previousBoundary = boundary;
			checkedTicks++;
		}

		if (!mismatches.isEmpty()) {
			fail(mismatches.size() + " mismatches in " + profile + ", first: " + String.join("\n", mismatches.subList(0, Math.min(20, mismatches.size()))));
		}

		assertTrue(checkedTicks > 500, "too few ticks");
		assertTrue(game.device.downKeys().isEmpty(), "keys still down at the end: " + game.device.downKeys());
		System.out.printf("%-24s ticks=%d presses=%d device calls=%d: no mismatches%n", profile, checkedTicks, plan.size(),
				game.device.calls.size());
	}

	@ParameterizedTest
	@MethodSource("profiles")
	void pressesMadeDuringTheGameLandInTheRightTick(FrameProfile profile) {
		SimGame game = new SimGame(50_000);
		game.scheduler.setRepeat(0, 1);
		Random random = new Random(profile.name().hashCode() * 17L);
		List<InputScheduler.DeviceEvent> events = new ArrayList<>();
		game.scheduler.addListener(events::add);
		Map<PressHandle, Long> firstTickAfterSubmit = new HashMap<>();
		List<PressHandle> handles = new ArrayList<>();

		game.onTickStart = g -> {
			// Bot logic at tick start: its presses can still reach this tick.
			for (int i = random.nextInt(3); i > 0; i--) {
				PressHandle handle = g.scheduler.pressAt(KEYS[random.nextInt(KEYS.length)], g.now + random.nextInt(260) - 80,
						randomHold(random));
				firstTickAfterSubmit.put(handle, g.clock.currentTick());
				handles.add(handle);
			}
		};
		game.onTickEnd = g -> {
			// Logic after the tick read input (or on another thread): the next tick at the earliest.
			for (int i = random.nextInt(2); i > 0; i--) {
				PressHandle handle = g.scheduler.pressAt(KEYS[random.nextInt(KEYS.length)], g.now + random.nextInt(260) - 80,
						randomHold(random));
				firstTickAfterSubmit.put(handle, g.clock.currentTick() + 1);
				handles.add(handle);
			}
		};

		long end = game.startMs + 40_000;
		profile.run(game, end, random);
		game.onTickStart = g -> {
		};
		game.onTickEnd = g -> {
		};
		profile.run(game, end + 3_000, random);

		Map<Long, Double> boundaries = new HashMap<>();
		game.ticks.forEach(t -> boundaries.put(t.index(), t.boundary()));
		long late = 0;

		for (InputScheduler.DeviceEvent event : events) {
			if (event.handle() == null || !boundaries.containsKey(event.tick())) {
				continue;
			}

			double boundary = boundaries.get(event.tick());
			double previous = boundaries.getOrDefault(event.tick() - 1, Double.NEGATIVE_INFINITY);

			if (!event.late()) {
				assertTrue(previous < event.timeMs() && event.timeMs() <= boundary,
						() -> event + " is in tick " + event.tick() + " but (" + previous + ", " + boundary + "] doesn't contain its time");
			} else {
				late++;
				assertTrue(event.timeMs() <= previous, () -> event + " marked late but its time is after B_k-1=" + previous);

				if (event.action() == InputScheduler.Action.PRESS) {
					assertEquals(firstTickAfterSubmit.get(event.handle()), event.tick(), () -> "late " + event + " not in the first tick after it was made");
				}
			}
		}

		for (PressHandle handle : handles) {
			assertEquals(PressHandle.State.RELEASED, handle.state(), () -> handle + " didn't finish");
			assertTrue(handle.downTick() >= firstTickAfterSubmit.get(handle), () -> handle + " went down before it was made");
		}

		assertTrue(late > 0, "the test should include late presses");
		assertTrue(game.device.downKeys().isEmpty());
		System.out.printf("%-24s presses=%d events=%d late=%d%n", profile, handles.size(), events.size(), late);
	}

	@ParameterizedTest
	@MethodSource("profiles")
	void seenByTickPressIsSeenByThatTickOnly(FrameProfile profile) {
		SimGame game = new SimGame(90_000);
		Map<Long, PressHandle> fromTickStart = new HashMap<>();
		Map<Long, PressHandle> fromTickEnd = new HashMap<>();

		game.onTickStart = g -> {
			long tick = g.clock.currentTick();

			if (tick % 6 == 0) {
				// A 1 ms press made after the boundary, during the tick: without seenByTick it would miss this tick.
				fromTickStart.put(tick, g.scheduler.press(VKey.SPACE, 1, PressOpts.DEFAULT.seenByTick(tick)));
			}
		};
		game.onTickEnd = g -> {
			long tick = g.clock.currentTick();

			if (tick % 6 == 3) {
				fromTickEnd.put(tick + 1, g.scheduler.press(VKey.SPACE, 1, PressOpts.DEFAULT.seenByTick(tick + 1)));
			}
		};

		profile.run(game, game.startMs + 30_000, new Random(7));
		game.onTickStart = g -> {
		};
		game.onTickEnd = g -> {
		};
		profile.run(game, game.startMs + 31_000, new Random(8));
		Map<Long, SimGame.Tick> byIndex = new HashMap<>();
		game.ticks.forEach(t -> byIndex.put(t.index(), t));
		PhysKey space = PhysKey.keyboard(GLFW.GLFW_KEY_SPACE);
		List<Map.Entry<Long, PressHandle>> all = new ArrayList<>(fromTickStart.entrySet());
		all.addAll(fromTickEnd.entrySet());
		all.sort(Map.Entry.comparingByKey());
		int checked = 0;

		for (Map.Entry<Long, PressHandle> entry : all) {
			long tick = entry.getKey();
			PressHandle handle = entry.getValue();

			if (!byIndex.containsKey(tick + 1)) {
				continue;
			}

			assertTrue(byIndex.get(tick).down().contains(space), () -> "tick " + tick + " didn't see " + handle);
			assertEquals(1, byIndex.get(tick).clicks().getOrDefault(space, 0), () -> "tick " + tick + " clicks");
			assertFalse(byIndex.get(tick + 1).down().contains(space), () -> "tick " + (tick + 1) + " still saw " + handle);
			assertEquals(tick, handle.downTick());
			assertEquals(1, handle.ticksHeld(), () -> handle + " held for " + handle.ticksHeld() + " ticks");
			assertFalse(handle.wasLate(), () -> handle + " late");
			checked++;
		}

		assertTrue(checked > 50, "too few checks: " + checked);
	}

	@ParameterizedTest
	@MethodSource("profiles")
	void edgesAtTheBoundaryMillisecond(FrameProfile profile) {
		SimGame game = new SimGame(130_000);
		game.scheduler.setRepeat(0, 1);
		Map<Long, Double> predicted = new HashMap<>();

		game.onTickEnd = g -> {
			if (g.clock.currentTick() % 6 != 0) {
				return;
			}

			// Three ticks ahead, around the predicted boundary's millisecond f.
			double b = g.clock.nextTickBoundary() + 3 * 50.0;
			long f = (long) Math.floor(b);
			g.scheduler.pressAt(VKey.W, f - 1, 2);
			g.scheduler.pressAt(VKey.D, f, 1);
			g.scheduler.pressAt(VKey.A, f + 1, 1);
			g.scheduler.pressAt(VKey.S, f - 1, 1);
			predicted.put(f, b);
		};

		profile.run(game, game.startMs + 40_000, new Random(3));
		List<SimGame.Tick> ticks = game.ticks;
		int checked = 0;
		int predictionMissedTheMs = 0;

		for (int i = 1; i + 1 < ticks.size(); i++) {
			SimGame.Tick tick = ticks.get(i);
			Map.Entry<Long, Double> match = predicted.entrySet().stream()
					.filter(e -> Math.abs(e.getValue() - tick.boundary()) < 0.01).findFirst().orElse(null);

			if (match == null) {
				continue;
			}

			long f = match.getKey();
			double boundary = tick.boundary();
			double previous = ticks.get(i - 1).boundary();
			double next = ticks.get(i + 1).boundary();
			long[][] presses = {{GLFW.GLFW_KEY_W, f - 1, f + 1}, {GLFW.GLFW_KEY_D, f, f + 1}, {GLFW.GLFW_KEY_A, f + 1, f + 2}, {GLFW.GLFW_KEY_S, f - 1, f}};

			for (long[] press : presses) {
				PhysKey key = PhysKey.keyboard((int) press[0]);
				long down = press[1];
				long up = press[2];
				String where = profile + " tick " + tick.index() + " B=" + boundary + " " + key + " [" + down + ", " + up + ")";
				assertEquals(down <= boundary && boundary < up, tick.down().contains(key), where + " held");
				assertEquals(previous < down && down <= boundary ? 1 : 0, (int) tick.clicks().getOrDefault(key, 0), where + " clicks");
				assertEquals(boundary < down && down <= next ? 1 : 0, (int) ticks.get(i + 1).clicks().getOrDefault(key, 0), where + " clicks next tick");
			}

			if (Math.floor(boundary) != f) {
				predictionMissedTheMs++;
			}

			checked++;
		}

		assertTrue(checked > 30, "too few checks: " + checked);
		System.out.printf("%-24s edge groups=%d, predicted boundary ms differed from actual: %d%n", profile, checked, predictionMissedTheMs);
	}

	/**
	 * Unpausing a singleplayer game restores an older residual (moving the tick grid) and the tick rate can get
	 * slower: every tick must still see exactly the keys held at its boundary, and no event may reach a tick early.
	 */
	@ParameterizedTest
	@MethodSource("profiles")
	void pausesAndTickRateChangesKeepTheRule(FrameProfile profile) {
		long start = 200_000;
		SimGame game = new SimGame(start);
		game.scheduler.setRepeat(0, 1);
		Random random = new Random(profile.name().hashCode() * 7L);
		List<Planned> plan = new ArrayList<>();

		for (int i = 0; i < 2_000; i++) {
			VKey key = KEYS[random.nextInt(KEYS.length)];
			long down = start + 300 + random.nextInt(30_000);
			long hold = randomHold(random);
			game.scheduler.pressAt(key, down, hold);
			plan.add(new Planned(phys(key), down, down + hold, plan.size()));
		}

		List<InputScheduler.DeviceEvent> events = new ArrayList<>();
		game.scheduler.addListener(events::add);
		game.onTickEnd = g -> {
			if (random.nextInt(25) == 0) {
				g.paused = !g.paused;
			}

			if (random.nextInt(60) == 0) {
				g.targetMspt = new float[] {50f, 50f, 75f, 100f}[random.nextInt(4)];
			}
		};
		profile.run(game, start + 33_000, random);

		Map<PhysKey, Oracle> oracles = new HashMap<>();

		for (VKey key : KEYS) {
			oracles.put(phys(key), new Oracle(plan.stream().filter(p -> p.key().equals(phys(key))).toList()));
		}

		Map<Long, Double> boundaries = new HashMap<>();
		double previous = Double.NEGATIVE_INFINITY;
		int mismatches = 0;

		for (SimGame.Tick tick : game.ticks) {
			boundaries.put(tick.index(), tick.boundary());
			assertTrue(tick.boundary() > previous, "tick " + tick.index() + " boundary went back");

			for (VKey key : KEYS) {
				Oracle oracle = oracles.get(phys(key));

				if (oracle.downAt(tick.boundary()) != tick.down().contains(phys(key))
						|| oracle.pressesIn(previous, tick.boundary()) != tick.clicks().getOrDefault(phys(key), 0)) {
					mismatches++;
				}
			}

			previous = tick.boundary();
		}

		assertEquals(0, mismatches, profile + ": ticks that saw the wrong keys");

		for (InputScheduler.DeviceEvent event : events) {
			Double boundary = boundaries.get(event.tick());
			Double before = boundaries.get(event.tick() - 1);

			if (event.late() || boundary == null || before == null) {
				continue;
			}

			assertTrue(before < event.timeMs() && event.timeMs() <= boundary,
					() -> event + " reached tick " + event.tick() + " outside (" + before + ", " + boundary + "]");
		}
	}

	static long randomHold(Random random) {
		return switch (random.nextInt(16)) {
			case 0, 1 -> 1;
			case 2 -> 2;
			case 3 -> 3;
			case 4 -> 5;
			case 5 -> 10;
			case 6 -> 25;
			case 7 -> 49;
			case 8 -> 50;
			case 9 -> 51;
			case 10 -> 99;
			case 11 -> 100;
			case 12 -> 101;
			case 13 -> 150;
			case 14 -> 1 + random.nextInt(400);
			default -> 1 + random.nextInt(2_000);
		};
	}

	static PhysKey phys(VKey key) {
		return InputScheduler.resolveDirect(key);
	}

	/**
	 * The physical key model on its own: presses of one key in time order, releases before presses in the same ms,
	 * overlapping presses merged into one hold.
	 */
	private static final class Oracle {
		private record Edge(long time, boolean up, int order) {
		}

		private final List<Edge> edges = new ArrayList<>();
		private final List<long[]> transitions = new ArrayList<>(); // {time, 1 = press / 0 = release}

		Oracle(List<Planned> presses) {
			for (Planned p : presses) {
				edges.add(new Edge(p.down(), false, p.order()));
				edges.add(new Edge(p.up(), true, p.order()));
			}

			edges.sort(Comparator.comparingLong(Edge::time).thenComparing(e -> !e.up()).thenComparingInt(Edge::order));
			int count = 0;

			for (Edge edge : edges) {
				if (edge.up()) {
					count--;

					if (count == 0) {
						transitions.add(new long[] {edge.time(), 0});
					}
				} else {
					count++;

					if (count == 1) {
						transitions.add(new long[] {edge.time(), 1});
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

		int pressesIn(double after, double upTo) {
			int presses = 0;

			for (long[] t : transitions) {
				if (t[0] > after && t[0] <= upTo && t[1] == 1) {
					presses++;
				}
			}

			return presses;
		}
	}
}
