package dev.lyn1.mymod.bot.jumpreset;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.random.RandomGenerator;

import org.jspecify.annotations.Nullable;

/**
 * Tracks per-attacker hit cadence and clickable hesitation (Signal #2: rhythm lock, deliberate delay bait, chaotic
 * cadence, sudden speedup, and optional early bait-jump).
 * <p>
 * Pure maths with no Minecraft types so it can be unit-tested directly. Tracks melee hits on the bot (not only sprint
 * hits) so crits and normal hits still establish an exchange rhythm.
 * <p>
 * Deliberate delays are measured via {@code contiguousHesitationMs}: time the attacker spent off sword cooldown,
 * inside melee reach, facing the bot, not using an item, and visible in the bot's FOV without swinging. Spacing gaps
 * after knockback do not accumulate hesitation and therefore never false-trigger as a delay bait.
 */
public final class RhythmTracker {
	/** Number of recent inter-hit intervals retained per attacker. */
	public static final int MAX_HISTORY = 6;
	/** Approximate 1.9+ sword cooldown (ms) before the next charged hit is ready. */
	public static final double SWORD_COOLDOWN_MS = 600.0;
	/** Deduplicates {@code onDamageApplied} and {@code processResolvedHit} for the same hit (ms). */
	public static final double DEDUP_WINDOW_MS = 100.0;
	/** Shortest interval recorded into the cadence buffer (ms). */
	public static final double MIN_VALID_INTERVAL_MS = 400.0;
	/** Longest gap before an exchange streak resets (ms). */
	public static final double MAX_VALID_INTERVAL_MS = 3500.0;
	/** Remove idle attacker tracks after this long (ms). */
	public static final double STALE_TRACK_MS = 15_000.0;
	/** Opponent eye to bot inflated hitbox distance (blocks) counted as "could hit me right now". */
	public static final double REACH_MARGIN = 3.15;
	/** Minimum horizontal dot product (~60 deg cone) for the opponent to count as facing the bot. */
	public static final double FACING_MIN_DOT = 0.5;
	/** MAD at or below this (ms) absorbs real human ~150-200 ms jitter as 1.0 consistent. */
	public static final double CONSISTENT_MAD_MS = 100.0;
	/** MAD at or above this (ms) counts as fully chaotic (0.0 consistency). */
	public static final double CHAOTIC_MAD_MS = 250.0;
	/** Clickable hesitation threshold (ms) where delay-bait severity starts ramping. */
	public static final double DELAY_START_HESITATION_MS = 200.0;
	/** Clickable hesitation (ms) at or above which delay-bait severity reaches 1.0. */
	public static final double DELAY_FULL_HESITATION_MS = 300.0;
	/** Excess hesitation above prior median (ms) where delay-bait severity starts ramping. */
	public static final double DELAY_START_EXCESS_MS = 200.0;
	/** Excess hesitation above prior median (ms) for full 1.0 severity. */
	public static final double DELAY_FULL_EXCESS_MS = 300.0;
	/** Staring passively beyond this (ms) starts decaying bait tension back down. */
	public static final double BAIT_DECAY_START_MS = 1500.0;
	/** Bait tension fully decayed (ms). */
	public static final double BAIT_DECAY_END_MS = 2500.0;
	/** Maximum predictability boost added by locked-on rhythm (gated by FOV warning). */
	public static final double MAX_RHYTHM_BOOST = 0.25;
	/** Minimum consistent consecutive hits required before an early bait-jump can fire (4 hits = 3 intervals). */
	public static final int BAIT_JUMP_MIN_HITS = 4;
	/** Maximum (max - min) spread (ms) across the last 3 intervals for an early bait-jump. */
	public static final double BAIT_JUMP_MAX_RANGE_MS = 200.0;
	/** Maximum prior median hesitation (ms) allowed for an early bait-jump. */
	public static final double BAIT_JUMP_MAX_PRIOR_HES_MS = 350.0;
	/** Minimum live clickable hesitation (ms) before an early bait-jump can fire. */
	public static final double BAIT_JUMP_MIN_HESITATION_MS = 150.0;
	/** Earliest time past expected interval (ms) when an early bait-jump opens. */
	public static final double BAIT_JUMP_OFFSET_MIN_MS = 75.0;
	/** Latest nominal time past expected interval (ms) before bait-jump window starts expiring. */
	public static final double BAIT_JUMP_OFFSET_MAX_MS = 175.0;

	public record Score(
			String label,
			int priorHits,
			double intervalMs,
			double expectedIntervalMs,
			double madMs,
			double hesitationMs,
			double priorHesitationMs,
			double rhythmLock,
			double rhythmBoost,
			double chaosFactor,
			double baitSeverity) {
		public static final Score NONE = new Score("none", 0, Double.NaN, Double.NaN, Double.NaN, 0.0, Double.NaN,
				0.0, 0.0, 1.0, 0.0);
	}

	public record BaitJump(
			int attackerId,
			int streakHits,
			double expectedIntervalMs,
			double elapsedMs,
			double hesitationMs,
			double roll,
			double chance) {
	}

	private static final class Track {
		final double[] intervals = new double[MAX_HISTORY];
		final double[] hesitations = new double[MAX_HISTORY];
		int next;
		int intervalCount;
		int streakHits;
		double lastHitMs = Double.NaN;
		double cooldownReadyMs = Double.NaN;
		double lastSampleMs = Double.NaN;
		double contiguousHesitationMs;
		int missGraceTicks;
		boolean lastTickClickable;
		boolean prevSwinging;
		int prevSwingTime;
		double pendingWhiffMs = Double.NaN;
		double baitEvaluatedForHitMs = Double.NaN;
		@Nullable Score lastCommittedScore;

		void resetExchange() {
			next = 0;
			intervalCount = 0;
			streakHits = 1;
			baitEvaluatedForHitMs = Double.NaN;
			prevSwinging = false;
			prevSwingTime = 0;
			pendingWhiffMs = Double.NaN;
			lastTickClickable = false;
		}

		void push(double intervalMs, double hesitationMs) {
			intervals[next] = intervalMs;
			hesitations[next] = hesitationMs;
			next = (next + 1) % MAX_HISTORY;

			if (intervalCount < MAX_HISTORY) {
				intervalCount++;
			}

			streakHits++;
		}

		double[] copyRecentIntervals(int count) {
			double[] out = new double[count];
			int start = (next - count + MAX_HISTORY) % MAX_HISTORY;

			for (int i = 0; i < count; i++) {
				out[i] = intervals[(start + i) % MAX_HISTORY];
			}

			return out;
		}

		double[] copyRecentHesitations(int count) {
			double[] out = new double[count];
			int start = (next - count + MAX_HISTORY) % MAX_HISTORY;

			for (int i = 0; i < count; i++) {
				out[i] = hesitations[(start + i) % MAX_HISTORY];
			}

			return out;
		}
	}

	private final Map<Integer, Track> tracks = new HashMap<>();

	/** Updates clickable-hesitation and whiff state for one nearby player on a client tick end. */
	public void tickPlayer(int entityId, double nowMs, boolean inReach, boolean facingBot, boolean usingItem,
			boolean visibleInFov, boolean swinging, int swingTime) {
		if (!Double.isFinite(nowMs)) {
			return;
		}

		Track track = tracks.get(entityId);

		if (track == null || Double.isNaN(track.lastHitMs) || nowMs < track.lastHitMs
				|| nowMs - track.lastHitMs > MAX_VALID_INTERVAL_MS) {
			return;
		}

		// Whiff detection with an 80 ms delay so a swing on the exact hit tick is never misclassified as a whiff.
		boolean newSwing = swinging && (!track.prevSwinging || swingTime < track.prevSwingTime);

		if (!Double.isNaN(track.pendingWhiffMs) && nowMs - track.pendingWhiffMs >= 80.0
				&& track.pendingWhiffMs > track.lastHitMs + 80.0) {
			track.cooldownReadyMs = Math.max(track.cooldownReadyMs, track.pendingWhiffMs + SWORD_COOLDOWN_MS);
			track.contiguousHesitationMs = 0.0;
			track.missGraceTicks = 0;
			track.pendingWhiffMs = Double.NaN;
		}

		if (newSwing && nowMs > track.lastHitMs + 80.0) {
			track.pendingWhiffMs = nowMs;
		}

		track.prevSwinging = swinging;
		track.prevSwingTime = swingTime;

		double dtMs = Double.isNaN(track.lastSampleMs) ? 50.0 : clamp(nowMs - track.lastSampleMs, 0.0, 150.0);
		track.lastSampleMs = nowMs;

		boolean offCooldown = nowMs >= track.cooldownReadyMs;
		boolean clickable = inReach && facingBot && !usingItem && visibleInFov;
		track.lastTickClickable = offCooldown && clickable;

		if (offCooldown) {
			if (clickable) {
				track.contiguousHesitationMs += dtMs;
				track.missGraceTicks = 0;
			} else if (++track.missGraceTicks >= 2) {
				track.contiguousHesitationMs = 0.0;
			}
		}
	}

	/**
	 * Records a melee hit from {@code attackerId} on the bot and returns its rhythm/delay evaluation against prior hits.
	 * Calls within {@link #DEDUP_WINDOW_MS} of the previous hit return the cached score without double-counting.
	 */
	public Score recordHit(int attackerId, double nowMs) {
		if (!Double.isFinite(nowMs)) {
			return Score.NONE;
		}

		Track track = tracks.computeIfAbsent(attackerId, id -> new Track());

		// Within the melee invulnerability/minimum interval window, treat any repeat call as the same hit (handles
		// onDamageApplied -> processResolvedHit even across >100 ms frame hitches) without shifting lastHitMs or
		// emitting a fake "speedup".
		if (!Double.isNaN(track.lastHitMs) && nowMs >= track.lastHitMs
				&& (nowMs - track.lastHitMs < MIN_VALID_INTERVAL_MS || Math.abs(nowMs - track.lastHitMs) <= DEDUP_WINDOW_MS)
				&& track.lastCommittedScore != null) {
			return track.lastCommittedScore;
		}

		// Any swing seen right around this hit was a real hit, not a whiff.
		track.pendingWhiffMs = Double.NaN;

		double hesitationMs = track.contiguousHesitationMs;

		if (track.lastTickClickable && !Double.isNaN(track.lastSampleMs) && nowMs > track.lastSampleMs) {
			hesitationMs += Math.min(nowMs - track.lastSampleMs, 75.0);
		}

		double intervalMs = Double.isNaN(track.lastHitMs) ? Double.NaN : nowMs - track.lastHitMs;
		Score score;

		if (Double.isNaN(intervalMs) || intervalMs > MAX_VALID_INTERVAL_MS || intervalMs < 0.0) {
			track.resetExchange();
			score = Score.NONE;
		} else {
			int priorCount = track.intervalCount;
			int priorHits = track.streakHits;

			if (priorCount >= 1) {
				double[] priorIntervals = track.copyRecentIntervals(priorCount);
				double[] priorHes = track.copyRecentHesitations(priorCount);
				double medianInterval = median(priorIntervals);
				double medianHesitation = median(priorHes);
				double combinedMad = Double.NaN;
				double consistency = 1.0;

				if (priorCount >= 2) {
					double intervalMad = mad(priorIntervals, medianInterval);
					double intervalHalfRange = 0.5 * range(priorIntervals);
					combinedMad = Math.max(intervalMad, intervalHalfRange);
					consistency = clamp01(
							1.0 - (combinedMad - CONSISTENT_MAD_MS) / (CHAOTIC_MAD_MS - CONSISTENT_MAD_MS));
				}

				double sampleConf = priorCount == 1 ? 0.65 : 1.0;
				double rhythmLock = consistency * sampleConf;
				double excessHes = hesitationMs - medianHesitation;
				double hesRamp = clamp01((hesitationMs - DELAY_START_HESITATION_MS)
						/ (DELAY_FULL_HESITATION_MS - DELAY_START_HESITATION_MS));
				double excRamp = clamp01(
						(excessHes - DELAY_START_EXCESS_MS) / (DELAY_FULL_EXCESS_MS - DELAY_START_EXCESS_MS));
				double decay = hesitationMs <= BAIT_DECAY_START_MS ? 1.0
						: clamp01((BAIT_DECAY_END_MS - hesitationMs) / (BAIT_DECAY_END_MS - BAIT_DECAY_START_MS));
				double baitSeverity = clamp01(Math.min(hesRamp, excRamp) * rhythmLock * decay);

				double rhythmBoost = 0.0;
				double chaosFactor = 1.0;
				String label;

				if (baitSeverity < 0.05 && rhythmLock >= 0.5 && (medianInterval - intervalMs) >= 200.0
						&& medianHesitation >= 200.0 && hesitationMs <= 100.0) {
					chaosFactor = 0.65;
					label = "speedup";
				} else if (baitSeverity >= 0.35) {
					label = "delay-bait";
				} else if (priorCount >= 2 && consistency < 0.5) {
					chaosFactor = 1.0 - 0.35 * (1.0 - consistency);
					label = "chaotic";
				} else {
					double onTime = clamp01(1.0 - Math.abs(intervalMs - medianInterval) / 250.0);
					rhythmBoost = rhythmLock * onTime * (1.0 - baitSeverity);
					label = rhythmBoost >= 0.45 ? "locked" : "steady";
				}

				score = new Score(label, priorHits, intervalMs, medianInterval, combinedMad, hesitationMs,
						medianHesitation, rhythmLock, rhythmBoost, chaosFactor, baitSeverity);
			} else {
				score = new Score("steady", priorHits, intervalMs, Double.NaN, Double.NaN, hesitationMs, Double.NaN,
						0.0, 0.0, 1.0, 0.0);
			}

			if (intervalMs >= MIN_VALID_INTERVAL_MS && intervalMs <= MAX_VALID_INTERVAL_MS) {
				track.push(intervalMs, hesitationMs);
			}
		}

		track.lastHitMs = nowMs;
		track.cooldownReadyMs = nowMs + SWORD_COOLDOWN_MS;
		track.lastSampleMs = nowMs;
		track.contiguousHesitationMs = 0.0;
		track.missGraceTicks = 0;
		track.lastTickClickable = false;
		track.lastCommittedScore = score;
		return score;
	}

	/**
	 * Checks whether the bot should pre-jump early due to a delayed hit after at least {@link #BAIT_JUMP_MIN_HITS}
	 * consecutive consistent hits. Evaluated at most once per exchange (after each hit).
	 */
	public @Nullable BaitJump checkBaitJump(int attackerId, double nowMs, RandomGenerator random,
			double baitJumpChance) {
		if (!Double.isFinite(nowMs) || !(baitJumpChance > 0.0)) {
			return null;
		}

		Track track = tracks.get(attackerId);

		if (track == null || Double.isNaN(track.lastHitMs) || nowMs < track.lastHitMs
				|| nowMs - track.lastHitMs > MAX_VALID_INTERVAL_MS || track.streakHits < BAIT_JUMP_MIN_HITS
				|| track.intervalCount < BAIT_JUMP_MIN_HITS - 1
				|| Double.compare(track.baitEvaluatedForHitMs, track.lastHitMs) == 0
				|| !track.lastTickClickable || track.contiguousHesitationMs < BAIT_JUMP_MIN_HESITATION_MS) {
			return null;
		}

		int n = BAIT_JUMP_MIN_HITS - 1;
		double[] recentIntervals = track.copyRecentIntervals(n);
		double[] recentHes = track.copyRecentHesitations(n);
		double medianInterval = median(recentIntervals);
		double intervalMad = mad(recentIntervals, medianInterval);
		double range = range(recentIntervals);
		double medianHes = median(recentHes);

		if (intervalMad > CONSISTENT_MAD_MS || range > BAIT_JUMP_MAX_RANGE_MS
				|| medianHes > BAIT_JUMP_MAX_PRIOR_HES_MS) {
			return null;
		}

		if (track.contiguousHesitationMs < Math.max(BAIT_JUMP_MIN_HESITATION_MS, medianHes + BAIT_JUMP_OFFSET_MIN_MS)) {
			return null;
		}

		double elapsed = nowMs - track.lastHitMs;

		if (elapsed < medianInterval + BAIT_JUMP_OFFSET_MIN_MS) {
			return null;
		}

		if (elapsed > medianInterval + BAIT_JUMP_OFFSET_MAX_MS + 100.0) {
			track.baitEvaluatedForHitMs = track.lastHitMs;
			return null;
		}

		track.baitEvaluatedForHitMs = track.lastHitMs;
		double roll = random.nextDouble();

		if (roll < baitJumpChance) {
			return new BaitJump(attackerId, track.streakHits, medianInterval, elapsed, track.contiguousHesitationMs,
					roll, baitJumpChance);
		}

		return null;
	}

	/** Removes tracks idle longer than {@link #STALE_TRACK_MS}. */
	public void pruneStale(double nowMs) {
		if (!Double.isFinite(nowMs)) {
			return;
		}

		Iterator<Map.Entry<Integer, Track>> it = tracks.entrySet().iterator();

		while (it.hasNext()) {
			Track track = it.next().getValue();

			if (Double.isNaN(track.lastHitMs) || nowMs < track.lastHitMs || nowMs - track.lastHitMs > STALE_TRACK_MS) {
				it.remove();
			}
		}
	}

	public void clear() {
		tracks.clear();
	}

	public int trackedCount() {
		return tracks.size();
	}

	private static double median(double[] values) {
		double[] copy = Arrays.copyOf(values, values.length);
		Arrays.sort(copy);
		int mid = copy.length / 2;
		return copy.length % 2 == 1 ? copy[mid] : 0.5 * (copy[mid - 1] + copy[mid]);
	}

	private static double mad(double[] values, double med) {
		double[] devs = new double[values.length];

		for (int i = 0; i < values.length; i++) {
			devs[i] = Math.abs(values[i] - med);
		}

		return median(devs);
	}

	private static double range(double[] values) {
		double min = values[0];
		double max = values[0];

		for (int i = 1; i < values.length; i++) {
			min = Math.min(min, values[i]);
			max = Math.max(max, values[i]);
		}

		return max - min;
	}

	private static double clamp(double value, double min, double max) {
		return Math.max(min, Math.min(max, value));
	}

	private static double clamp01(double value) {
		return Double.isNaN(value) ? 0.0 : clamp(value, 0.0, 1.0);
	}
}
