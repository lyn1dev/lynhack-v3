package dev.lyn1.mymod.input;

import java.util.List;
import java.util.Random;

/** How frames are spaced in a simulation: frame rate, jitter, stalls, and how long each tick takes. */
record FrameProfile(String name, double fps, double jitterMs, double stallChance, int stallMinMs, int stallMaxMs,
		long tickCostMs) {
	static List<FrameProfile> all() {
		return List.of(
				new FrameProfile("1000fps", 1000, 0, 0, 0, 0, 0),
				new FrameProfile("unlimited-jitter", 700, 1.5, 0, 0, 0, 0),
				new FrameProfile("260fps", 260, 0.8, 0, 0, 0, 0),
				new FrameProfile("144fps", 144, 0.5, 0, 0, 0, 1),
				new FrameProfile("120fps-vsync", 120, 0, 0, 0, 0, 0),
				new FrameProfile("60fps", 60, 0, 0, 0, 0, 0),
				new FrameProfile("60fps-jitter-slow-ticks", 60, 4, 0, 0, 0, 3),
				new FrameProfile("30fps", 30, 2, 0, 0, 0, 2),
				new FrameProfile("20fps", 20, 0, 0, 0, 0, 0),
				new FrameProfile("10fps", 10, 0, 0, 0, 0, 0),
				new FrameProfile("7fps-slow-ticks", 7, 10, 0, 0, 0, 9),
				new FrameProfile("60fps-stalls", 60, 3, 0.01, 80, 1600, 1),
				new FrameProfile("240fps-long-stalls", 240, 1, 0.003, 400, 3000, 0));
	}

	/** Frame times from {@code startMs} until {@code endMs}, fed to {@code game}. */
	void run(SimGame game, long endMs, Random random) {
		game.tickCostMs = tickCostMs;
		double ideal = game.lastFrameMs;

		while (game.now < endMs) {
			ideal += 1000.0 / fps;
			double jitter = jitterMs > 0 ? random.nextGaussian() * jitterMs : 0;

			if (stallChance > 0 && random.nextDouble() < stallChance) {
				ideal += stallMinMs + random.nextInt(stallMaxMs - stallMinMs + 1);
			}

			long frame = Math.max(game.now, Math.round(ideal + jitter));
			game.frame(frame);
		}
	}

	@Override
	public String toString() {
		return name;
	}
}
