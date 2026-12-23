package dev.lyn1.mymod.bot.jumpreset;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Tracks nearby players over a short rolling window (game thread only) and estimates how predictable an attacker's
 * incoming sprint hit was (Signal #1: lateral FOV erraticness, peripheral aim offset, and visual warning).
 * <p>
 * Pure maths with no Minecraft types so it can be unit-tested directly. Tracks all nearby players (not only the current
 * combat target) so even the very first hit of a fight has approach history.
 * <p>
 * Distance itself is not a separate penalty: lateral opponent displacement is projected perpendicular to the bot's
 * line of sight and converted to angular speed ({@code atan2(lat, max(dist, MIN_ANGULAR_DIST))}), so close A-D
 * strafing naturally scores as harder to read than far strafing without penalizing steady close straight-on fights.
 */
public final class ApproachTracker {
	/** Number of recent client ticks retained per nearby player (16 ticks = 800 ms). */
	public static final int WINDOW_TICKS = 16;
	/** Predictive horizon for measuring lateral FOV erraticness (10 ticks = 500 ms). */
	public static final int EVAL_WINDOW_TICKS = 10;
	/** Horizontal range (blocks) within which nearby players are sampled each tick. */
	public static final double MAX_TRACK_RANGE = 16.0;
	public static final double MAX_TRACK_RANGE_SQ = MAX_TRACK_RANGE * MAX_TRACK_RANGE;
	/** Single-tick horizontal move above this many blocks resets history (arena teleport / respawn). */
	public static final double TELEPORT_DISTANCE = 4.0;
	public static final double TELEPORT_DISTANCE_SQ = TELEPORT_DISTANCE * TELEPORT_DISTANCE;
	/** Prune entities not sampled for more than this many ticks. */
	public static final int STALE_TICKS = 40;
	/** Maximum gap between the last sample and evaluation before history is treated as stale. */
	public static final int MAX_EVAL_GAP_TICKS = 3;
	/** Radius floor (blocks) used when converting lateral displacement into an angular step. */
	public static final double MIN_ANGULAR_DIST = 0.75;
	/** Minimum angular step (degrees) to count a left-to-right direction reversal. */
	public static final double REVERSAL_MIN_DEG = 1.2;

	/**
	 * Predictability evaluation at hit time.
	 *
	 * @param predictability       overall predictability score in [0, 1] (0 = surprised/erratic, 0.5 = neutral, 1 = steady)
	 * @param label                human-readable category: "beeline", "neutral", "erratic", or "surprised"
	 * @param lateralDegPerTick    recency-weighted mean absolute angular speed across the bot's line of sight (deg/tick)
	 * @param oscillationDegPerTick recency-weighted back-and-forth angular cancellation (deg/tick)
	 * @param reversals            number of left-right direction flips above {@link #REVERSAL_MIN_DEG}
	 * @param yawOffsetDeg         horizontal aim offset from crosshair center to attacker (deg)
	 * @param visibleTicks         consecutive recent sampled ticks where the attacker was inside the bot's FOV
	 * @param sampleTicks          number of valid contiguous ticks in the attacker's ring buffer
	 */
	public record Score(
			double predictability,
			String label,
			double lateralDegPerTick,
			double oscillationDegPerTick,
			int reversals,
			double yawOffsetDeg,
			int visibleTicks,
			int sampleTicks) {
	}

	private record Sample(long tick, double x, double z, double botX, double botZ, double dist, boolean visible) {
	}

	private record Point(double x, double z, double botX, double botZ, double dist) {
	}

	private static final class Track {
		final Sample[] buf = new Sample[WINDOW_TICKS];
		int next;
		int size;
		long lastTick = Long.MIN_VALUE;

		Sample newest() {
			return buf[(next - 1 + WINDOW_TICKS) % WINDOW_TICKS];
		}

		Sample chronological(int idx) {
			int start = (next - size + WINDOW_TICKS) % WINDOW_TICKS;
			return buf[(start + idx) % WINDOW_TICKS];
		}

		void reset() {
			next = 0;
			size = 0;
			lastTick = Long.MIN_VALUE;
		}

		void record(long tick, double x, double z, double botX, double botZ, boolean visible) {
			if (!Double.isFinite(x) || !Double.isFinite(z) || !Double.isFinite(botX) || !Double.isFinite(botZ)) {
				reset();
				return;
			}

			if (size > 0) {
				Sample last = newest();

				if (tick == lastTick) {
					if (!(distSq(x, z, last.x, last.z) <= TELEPORT_DISTANCE_SQ)) {
						reset();
					} else {
						double dist = Math.hypot(x - botX, z - botZ);
						buf[(next - 1 + WINDOW_TICKS) % WINDOW_TICKS] = new Sample(tick, x, z, botX, botZ, dist, visible);
						return;
					}
				} else if (tick < lastTick || tick - lastTick > MAX_EVAL_GAP_TICKS
						|| !(distSq(x, z, last.x, last.z) <= TELEPORT_DISTANCE_SQ)) {
					reset();
				}
			}

			double dist = Math.hypot(x - botX, z - botZ);
			buf[next] = new Sample(tick, x, z, botX, botZ, dist, visible);
			next = (next + 1) % WINDOW_TICKS;

			if (size < WINDOW_TICKS) {
				size++;
			}

			lastTick = tick;
		}
	}

	private final Map<Integer, Track> tracks = new HashMap<>();
	private boolean hasBotPos;
	private double lastBotX;
	private double lastBotZ;
	private long lastBotTick = Long.MIN_VALUE;

	/**
	 * Call once per client tick before calling {@link #recordPlayer} for nearby players. Resets all tracks if the bot
	 * itself teleported or the tick counter went backwards.
	 */
	public void beginTick(long tick, double botX, double botZ) {
		if (hasBotPos && (tick < lastBotTick || distSq(botX, botZ, lastBotX, lastBotZ) > TELEPORT_DISTANCE_SQ)) {
			tracks.clear();
		}

		lastBotX = botX;
		lastBotZ = botZ;
		lastBotTick = tick;
		hasBotPos = true;
	}

	/** Records one tick sample for a nearby player. */
	public void recordPlayer(int entityId, long tick, double x, double z, double botX, double botZ, boolean visible) {
		Track track = tracks.computeIfAbsent(entityId, id -> new Track());
		track.record(tick, x, z, botX, botZ, visible);
	}

	/** Removes tracks that have not been updated for more than {@link #STALE_TICKS} ticks. */
	public void pruneStale(long currentTick) {
		Iterator<Map.Entry<Integer, Track>> it = tracks.entrySet().iterator();

		while (it.hasNext()) {
			Track track = it.next().getValue();

			if (track.size == 0 || currentTick - track.lastTick > STALE_TICKS || currentTick < track.lastTick) {
				it.remove();
			}
		}
	}

	/** Clears all tracked player history (disconnect, world change, respawn). */
	public void clear() {
		tracks.clear();
		hasBotPos = false;
		lastBotTick = Long.MIN_VALUE;
	}

	/** Number of currently tracked players (for tests/diagnostics). */
	public int trackedCount() {
		return tracks.size();
	}

	/**
	 * Evaluates how predictable {@code attackerId}'s incoming hit is using its rolling history plus live hit-instant
	 * coordinates and horizontal FOV offset. If {@code liveVisible} is false, {@code visibleTicks} is reported as 0;
	 * when true, it intentionally counts only prior completed ticks so a sudden pop-in does not earn an extra warning
	 * tick.
	 */
	public Score evaluate(int attackerId, long currentTick, double liveX, double liveZ, double liveBotX, double liveBotZ,
			boolean liveVisible, double liveYawOffsetDeg) {
		double yawOff = Double.isFinite(liveYawOffsetDeg) ? liveYawOffsetDeg : 0.0;

		if (!Double.isFinite(liveX) || !Double.isFinite(liveZ) || !Double.isFinite(liveBotX)
				|| !Double.isFinite(liveBotZ)) {
			return emptyScore(yawOff);
		}

		Track track = tracks.get(attackerId);

		if (track == null || track.size == 0) {
			return emptyScore(yawOff);
		}

		Sample last = track.newest();

		if (currentTick < track.lastTick || currentTick - track.lastTick > MAX_EVAL_GAP_TICKS
				|| !(distSq(liveX, liveZ, last.x, last.z) <= TELEPORT_DISTANCE_SQ)
				|| !(distSq(liveBotX, liveBotZ, last.botX, last.botZ) <= TELEPORT_DISTANCE_SQ)) {
			return emptyScore(yawOff);
		}

		int n = track.size;
		Sample[] samples = new Sample[n];

		for (int i = 0; i < n; i++) {
			samples[i] = track.chronological(i);
		}

		int sampleTicks = n;
		int visibleTicks = 0;

		if (liveVisible) {
			for (int i = n - 1; i >= 0 && samples[i].visible; i--) {
				visibleTicks++;
			}
		}

		int start = Math.max(0, n - EVAL_WINDOW_TICKS);
		int count = n - start;
		boolean addLive = Math.hypot(liveX - last.x, liveZ - last.z) > 1e-4
				|| Math.hypot(liveBotX - last.botX, liveBotZ - last.botZ) > 1e-4;
		int m = count + (addLive ? 1 : 0);
		Point[] pts = new Point[m];

		for (int i = 0; i < count; i++) {
			Sample s = samples[start + i];
			pts[i] = new Point(s.x, s.z, s.botX, s.botZ, s.dist);
		}

		if (addLive) {
			double liveDist = Math.hypot(liveX - liveBotX, liveZ - liveBotZ);
			pts[m - 1] = new Point(liveX, liveZ, liveBotX, liveBotZ, liveDist);
		}

		int steps = m - 1;
		double sumW = 0.0;
		double weightedAbsAng = 0.0;
		double weightedNetAng = 0.0;
		int prevSign = 0;
		int reversals = 0;

		for (int i = 1; i < m; i++) {
			double w = steps > 1 ? 0.6 + 0.8 * (i - 1) / (steps - 1.0) : 1.0;
			sumW += w;

			double ux = pts[i - 1].x - pts[i - 1].botX;
			double uz = pts[i - 1].z - pts[i - 1].botZ;
			double d = Math.hypot(ux, uz);
			double angDeg = 0.0;

			if (d > 1e-4) {
				ux /= d;
				uz /= d;
				double rx = -uz;
				double rz = ux;
				double odx = pts[i].x - pts[i - 1].x;
				double odz = pts[i].z - pts[i - 1].z;
				double lat = odx * rx + odz * rz;
				double effDist = Math.max(MIN_ANGULAR_DIST, 0.5 * (pts[i - 1].dist + pts[i].dist));
				angDeg = Math.toDegrees(Math.atan2(lat, effDist));
			}

			weightedAbsAng += w * Math.abs(angDeg);
			weightedNetAng += w * angDeg;

			if (Math.abs(angDeg) >= REVERSAL_MIN_DEG) {
				int sign = angDeg > 0.0 ? 1 : -1;

				if (prevSign != 0 && sign != prevSign) {
					reversals++;
				}

				prevSign = sign;
			}
		}

		double avgAbsAngPerTick = sumW > 0.0 ? weightedAbsAng / sumW : 0.0;
		double reversalPerTick = sumW > 0.0 ? Math.max(0.0, weightedAbsAng - Math.abs(weightedNetAng)) / sumW : 0.0;
		double driftPenalty = clamp01((avgAbsAngPerTick - 0.8) / 10.5);
		double oscPenalty = clamp01(reversalPerTick / 4.5);
		double switchPenalty = clamp01(reversals / 3.0);
		double erraticAD = clamp01(0.65 * oscPenalty + 0.35 * switchPenalty);
		double lateralErratic = clamp01(Math.max(erraticAD, driftPenalty + 0.55 * erraticAD));

		double centerFactor = 1.0 - 0.35 * clamp01((Math.abs(yawOff) - 12.0) / 38.0);
		double visFactor = clamp01(visibleTicks / 6.0);
		double historyFactor = clamp01(sampleTicks / 4.0);
		double predictability = clamp01((1.0 - lateralErratic) * centerFactor * visFactor * historyFactor);

		String label = classify(predictability, visibleTicks, sampleTicks);
		return new Score(predictability, label, avgAbsAngPerTick, reversalPerTick, reversals, yawOff, visibleTicks,
				sampleTicks);
	}

	private static Score emptyScore(double yawOff) {
		return new Score(0.0, "surprised", 0.0, 0.0, 0, yawOff, 0, 0);
	}

	private static String classify(double predictability, int visibleTicks, int sampleTicks) {
		if (predictability >= 0.75) {
			return "beeline";
		}

		if (predictability <= 0.30 && visibleTicks >= 4 && sampleTicks >= 4) {
			return "erratic";
		}

		if (predictability <= 0.30) {
			return "surprised";
		}

		return "neutral";
	}

	private static double distSq(double x1, double z1, double x2, double z2) {
		double dx = x1 - x2;
		double dz = z1 - z2;
		return dx * dx + dz * dz;
	}

	private static double clamp01(double value) {
		return Double.isNaN(value) ? 0.0 : Math.max(0.0, Math.min(1.0, value));
	}
}
