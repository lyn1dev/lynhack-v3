package dev.lyn1.mymod.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import dev.lyn1.mymod.bot.jumpreset.JumpPlanner;
import dev.lyn1.mymod.bot.jumpreset.JumpPlanner.Mode;
import dev.lyn1.mymod.bot.jumpreset.JumpPlanner.Plan;

/**
 * Jump-reset presses in a copy of the game loop. Every second hit is on time: planned with {@link JumpPlanner#plan}
 * during the frame's packet processing and pressed with {@code seenByTick(targetTick)}; the target tick must always see
 * the jump key. The others are late (a failed jump reset): planned with {@link JumpPlanner#planLate} when the target
 * tick starts, from the boundary that tick uses, as the controller does, and pressed without {@code seenByTick}; the
 * target tick must never see them and the next tick must.
 */
class JumpResetSimTest {
	private record Case(FrameProfile profile, float mspt, String label) {
		@Override
		public String toString() {
			return label;
		}
	}

	/** One applied hit. A late hit's plan and press are made when its target tick starts. */
	private static final class Applied {
		final boolean late;
		final long arrivalNanos;
		final long target;
		Plan plan;
		PressHandle handle;

		Applied(boolean late, long arrivalNanos, long target) {
			this.late = late;
			this.arrivalNanos = arrivalNanos;
			this.target = target;
		}
	}

	static Stream<Case> cases() {
		List<Case> list = new ArrayList<>();

		for (FrameProfile p : FrameProfile.all()) {
			list.add(new Case(p, SimGame.MS_PER_TICK, p.name()));
		}

		list.add(new Case(FrameProfile.all().stream().filter(p -> p.name().equals("60fps")).findFirst().orElseThrow(), 100f,
				"60fps-100ms-ticks"));
		return list.stream();
	}

	@ParameterizedTest
	@MethodSource("cases")
	void targetTickAlwaysSeesThePress(Case c) {
		FrameProfile profile = c.profile();
		SimGame g = new SimGame(1_000_000L);
		g.targetMspt = c.mspt();
		Random random = new Random(profile.name().hashCode());
		List<Double> hits = new ArrayList<>();
		double at = g.startMs + 1000 + random.nextDouble();

		while (at <= g.startMs + 118_000) {
			hits.add(at);
			at += 400 + random.nextInt(501) + random.nextDouble();
		}

		List<Applied> applied = new ArrayList<>();
		List<Applied> pendingLate = new ArrayList<>();
		int[] next = {0};
		g.onPackets = game -> {
			int latest = -1;

			while (next[0] < hits.size() && hits.get(next[0]) <= game.now) {
				latest = next[0]++;
			}

			if (latest < 0) {
				return;
			}

			long arrivalNanos = (long) (hits.get(latest) * 1e6);
			assertEquals(game.ticks.size() + 1, game.clock.nextTickIndex());
			Applied a = new Applied(applied.size() % 2 == 1, arrivalNanos, game.clock.nextTickIndex());
			applied.add(a);

			if (a.late) {
				pendingLate.add(a);
			} else {
				a.plan = JumpPlanner.plan(arrivalNanos, game.now, a.target, game.clock.nextTickBoundary(),
						game.clock.msPerTick(), 60, 70, 0, random);
				a.handle = game.scheduler.pressAt(VKey.SPACE, a.plan.pressAtMs(), a.plan.holdMs(),
						PressOpts.owner("jumpReset").seenByTick(a.target).repeat(false));
			}
		};
		g.onTickStart = game -> {
			for (Iterator<Applied> it = pendingLate.iterator(); it.hasNext(); ) {
				Applied a = it.next();

				if (a.target == game.clock.currentTick()) {
					a.plan = JumpPlanner.planLate(a.arrivalNanos, game.now, a.target, game.clock.currentBoundary(),
							game.clock.msPerTick(), 60, 70, 1, 50, random);
					a.handle = game.scheduler.pressAt(VKey.SPACE, a.plan.pressAtMs(), a.plan.holdMs(),
							PressOpts.owner("jumpReset").repeat(false));
					it.remove();
				}
			}
		};
		profile.run(g, g.startMs + 120_000, random);

		PhysKey space = InputScheduler.resolveDirect(VKey.SPACE);
		assertNotNull(space);
		int checked = 0;
		int randomPlans = 0;
		Map<Mode, Integer> modes = new EnumMap<>(Mode.class);
		double minMargin = Double.MAX_VALUE;
		double sumMargin = 0;
		int upAhead = c.mspt() > 60 ? 1 : 2;
		int lateChecked = 0;
		double minLateness = Double.MAX_VALUE;
		double maxLateness = 0;
		double sumLateness = 0;

		for (int i = 0; i < applied.size(); i++) {
			Applied ap = applied.get(i);
			Applied prev = i > 0 ? applied.get(i - 1) : null;
			Plan p = ap.plan;
			PressHandle h = ap.handle;
			long target = ap.target;

			if (p == null || target > g.ticks.size()) {
				continue;
			}

			SimGame.Tick tick = g.ticks.get((int) target - 1);
			assertEquals(target, tick.index());

			if (ap.late) {
				String lctx = "late hit " + i + " " + p + " " + h;
				assertEquals(Mode.LATE, p.mode(), lctx);
				assertEquals(tick.boundary(), p.boundaryMs(), 0.0, "planned from the boundary the target tick uses: " + lctx);
				double lateness = p.pressAtMs() - p.boundaryMs();
				assertTrue(lateness > 0 && lateness <= 50, "lateness: " + lctx);
				assertEquals(p.holdMs(), h.upMs() - h.downMs(), "hold: " + lctx);
				assertTrue(p.holdMs() >= 60 && p.holdMs() <= 70, "hold: " + lctx);
				// The previous hit's press may still be down when this one starts (a stall made both hits target one tick):
				// the scheduler merges the two presses, so this one has no ticks of its own to check.
				boolean merged = prev != null && prev.handle != null && prev.handle.upMs() >= h.downMs();

				if (!merged) {
					lateChecked++;
					assertEquals(p.pressAtMs(), h.downMs(), "not moved: " + lctx);
					assertTrue(h.downTick() > target, "never seen by the target tick: " + lctx + " downTick " + h.downTick());
					SimGame.Tick first = g.ticks.stream().filter(t -> t.boundary() >= p.pressAtMs()).findFirst().orElse(null);

					if (first != null) {
						assertEquals(first.index(), h.downTick(), "first seen by the first tick with boundary >= pressAt: " + lctx);
						// The next tick, or the one after it when the press falls on the next boundary itself (a press 50 ms
						// late against a boundary that float noise put a few nanoseconds earlier).
						boolean onNextBoundary = lateness > c.mspt() - 1e-3;
						assertTrue(first.index() == target + 1 || onNextBoundary && first.index() == target + 2,
								"next tick: " + lctx + " first " + first.index());
						// (with ticks longer than the hold, the key can be released again before that tick reads input)
						assertTrue(h.upMs() <= first.boundary() || first.down().contains(space), "seen: " + lctx);
					}

					// The key itself is up on the target tick, unless the previous hit's press is still down there.
					long prevUp = prev == null || prev.handle == null ? -1 : prev.handle.upTick();
					boolean coveredByPrevious = prev != null && prev.handle != null && prev.handle.downTick() >= 0
							&& prev.handle.downTick() <= target && (prevUp < 0 || target < prevUp);

					if (!coveredByPrevious) {
						assertFalse(tick.down().contains(space), "key up on the target tick: " + lctx);
					}
				}

				minLateness = Math.min(minLateness, lateness);
				maxLateness = Math.max(maxLateness, lateness);
				sumLateness += lateness;
				continue;
			}

			checked++;
			modes.merge(p.mode(), 1, Integer::sum);

			if (p.mode() == Mode.RANDOM) {
				randomPlans++;
			}

			String ctx = "hit " + i + " " + p + " " + h;
			assertTrue(tick.down().contains(space), "a: " + ctx);
			assertEquals(target, h.downTick(), "b: " + ctx);
			if (target >= 2) {
				SimGame.Tick before = g.ticks.get((int) target - 2);
				// The previous hit's own press may legitimately still be down on that tick (ticks can be dropped after a stall).
				long prevUp = prev == null || prev.handle == null ? -1 : prev.handle.upTick();
				boolean coveredByPrevious = prev != null && prev.handle != null
						&& (!prev.late && prev.target == target - 1
								|| prev.handle.downMs() <= before.boundary() && before.boundary() < prev.handle.upMs()
								|| prev.handle.downTick() >= 0 && prev.handle.downTick() <= target - 1
										&& (prevUp < 0 || target - 1 < prevUp));

				if (!coveredByPrevious) {
					assertFalse(before.down().contains(space), "c: " + ctx);
				}
			}

			InputScheduler.DeviceEvent press = g.events.stream()
					.filter(e -> e.handle() == h && e.action() == InputScheduler.Action.PRESS).findFirst().orElse(null);
			// The previous press is still down when this one starts (a stall made two hits share a tick or neighbouring
			// ticks): the scheduler merges the second press into the first, so there is no separate PRESS event.
			boolean merged = prev != null && prev.handle != null && (prev.target == target || prev.handle.upMs() >= h.downMs());

			if (press == null) {
				assertTrue(merged, "d: no press event " + ctx);
			} else if (!press.forced()) {
				assertEquals(p.pressAtMs(), press.timeMs(), "d: " + ctx);
				assertTrue(p.pressAtMs() <= tick.boundary() + 1e-3, "d: " + ctx);
			} else {
				assertTrue(p.mode() == Mode.ASAP || p.pressAtMs() > tick.boundary(), "d: " + ctx);
				assertEquals((long) Math.floor(tick.boundary()), h.downMs(), "d: " + ctx);
			}

			assertEquals(p.holdMs(), h.upMs() - h.downMs(), "e: " + ctx);
			assertTrue(p.holdMs() >= 60 && p.holdMs() <= 70, "e: " + ctx);

			boolean nextHitSoon = i + 1 < applied.size() && applied.get(i + 1).target <= target + upAhead;
			int upIndex = (int) target - 1 + upAhead;

			if (!nextHitSoon && upIndex < g.ticks.size()) {
				assertFalse(g.ticks.get(upIndex).down().contains(space), "f: " + ctx);
			}

			double margin = tick.boundary() - h.downMs();
			minMargin = Math.min(minMargin, margin);
			sumMargin += margin;
		}

		// The long-stall profile freezes the game for about 40% of the run, and hits that pile up in one stall are dropped
		// (only the latest is applied), so it cannot reach 150.
		int minChecked = profile.stallMaxMs() >= 3000 ? 100 : 150;
		assertTrue(checked + lateChecked >= minChecked, "checked " + checked + " + late " + lateChecked);
		assertTrue(checked >= minChecked / 3, "checked " + checked);
		assertTrue(lateChecked >= minChecked / 3, "late checked " + lateChecked);
		// At 10 fps or less every packet has waited past its window by the time its frame runs: no RANDOM plan is possible.
		assertTrue(randomPlans >= 1 || profile.fps() <= 10, "g: no RANDOM plan");
		System.out.printf(java.util.Locale.ROOT, "[JumpResetSim] %-26s checked %d, modes %s, margin min %.3f mean %.3f ms%n",
				c.label(), checked, modes, minMargin, sumMargin / Math.max(1, checked));
		System.out.printf(java.util.Locale.ROOT, "[JumpResetSim] %-26s late presses %d, lateness min %.3f max %.3f mean %.3f ms%n",
				c.label(), lateChecked, minLateness, maxLateness, sumLateness / Math.max(1, lateChecked));
	}
}
