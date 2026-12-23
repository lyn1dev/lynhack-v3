package dev.lyn1.mymod.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Random;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** The tick clock against the game's real frame timer. */
class TickClockTest {
	static Stream<FrameProfile> profiles() {
		return FrameProfile.all().stream();
	}

	/**
	 * Every tick's boundary is where the timer's 50 ms grid says it is, between the frame before the tick and the frame
	 * that ran it, and consecutive ticks are exactly 50 ms apart, at every frame rate.
	 */
	@ParameterizedTest
	@MethodSource("profiles")
	void boundariesAreTheTimersFiftyMsGrid(FrameProfile profile) {
		SimGame game = new SimGame(5_000_000L + profile.name().hashCode() % 1000);
		profile.run(game, game.startMs + 300_000, new Random(profile.name().hashCode()));

		List<SimGame.Tick> ticks = game.ticks;
		assertTrue(ticks.size() > 1000, "too few ticks: " + ticks.size());
		double maxGridError = 0;
		long skipped = 0;

		for (int i = 0; i < ticks.size(); i++) {
			SimGame.Tick tick = ticks.get(i);
			// Became due between the frame before and the frame that ran it. (The timer's float residual can put a tick
			// that was due exactly at the earlier frame's ms into the next frame, so that end is closed, within noise.)
			assertTrue(tick.boundary() >= tick.prevFrameMs() - 1e-3 && tick.boundary() <= tick.frameMs() + 1e-6,
					() -> "tick " + tick.index() + " boundary " + tick.boundary() + " outside its frame window [" + tick.prevFrameMs() + ", " + tick.frameMs() + "]");
			maxGridError = Math.max(maxGridError, Math.abs(tick.boundary() - game.slotTime(tick.gridIndex())));

			if (i > 0) {
				SimGame.Tick previous = ticks.get(i - 1);
				long slots = tick.gridIndex() - previous.gridIndex();
				skipped += slots - 1;
				double spacing = tick.boundary() - previous.boundary();
				assertEquals(slots * 50.0, spacing, 1e-3, () -> "spacing before tick " + tick.index());
			}
		}

		// The game's own timer accumulates float rounding in its residual, so its ticks slowly drift off the ideal
		// 50 ms grid (about 0.1 ms per 5 minutes at 1000 fps). The clock follows the game, not the ideal grid; this
		// only checks the drift stays tiny.
		assertTrue(maxGridError < 0.5, "boundary drifted " + maxGridError + " ms from the 50 ms grid");

		// Frame-start delivery never reaches past the boundary of the tick that will see what it delivers.
		java.util.Map<Long, Double> boundaryByIndex = new java.util.HashMap<>();
		ticks.forEach(t -> boundaryByIndex.put(t.index(), t.boundary()));

		for (double[] frame : game.horizons) {
			Double boundary = boundaryByIndex.get((long) frame[2]);

			if (boundary != null) {
				assertTrue(frame[1] <= boundary, () -> "frame at " + frame[0] + " delivers up to " + frame[1] + " but tick " + (long) frame[2] + " is due at " + boundary);

				if (frame[3] > 0) {
					assertEquals(boundary, frame[1], 0.0, "with ticks due, frame start delivers exactly up to the first one");
				}
			}
		}
		System.out.printf("%-24s ticks=%d frames=%d skippedSlots=%d maxGridError=%.6f ms%n", profile, ticks.size(),
				game.clock.frames(), skipped, maxGridError);
	}

	@Test
	void unannouncedTickFallsBackToNow() {
		TickClock clock = new TickClock();
		clock.onTickStart(1234);
		assertFalse(clock.currentTickScheduled());
		assertEquals(1234.0, clock.currentBoundary());
		assertEquals(1, clock.currentTick());
	}

	@Test
	void horizonIsTheFirstDueTickOrTheFrame() {
		SimGame game = new SimGame(0);
		game.frame(20);
		assertEquals(20.0, game.clock.frameHorizon(), "no tick due: horizon is the frame time");
		game.frame(50 - 1);
		assertEquals(49.0, game.clock.frameHorizon());
		assertEquals(50.0, game.clock.nextTickBoundary(), 1e-4);
		game.frame(170);
		// Slots 1..3 (50, 100, 150) are due; the first one runs first.
		assertEquals(3, game.ticks.size());
		assertEquals(50.0, game.ticks.get(0).boundary(), 1e-4);
		assertEquals(100.0, game.ticks.get(1).boundary(), 1e-4);
		assertEquals(150.0, game.ticks.get(2).boundary(), 1e-4);
		assertEquals(200.0, game.clock.nextTickBoundary(), 1e-4);
	}

	@Test
	void longFrameRunsOnlyTheLastTenTicks() {
		SimGame game = new SimGame(0);
		game.frame(1_000);
		assertEquals(10, game.ticks.size());
		assertEquals(550.0, game.ticks.getFirst().boundary(), 1e-4);
		assertEquals(1_000.0, game.ticks.getLast().boundary(), 1e-4);
	}
}
