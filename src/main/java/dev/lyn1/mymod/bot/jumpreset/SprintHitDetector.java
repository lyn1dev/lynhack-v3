package dev.lyn1.mymod.bot.jumpreset;

import java.util.Locale;

import org.jspecify.annotations.Nullable;

/**
 * Recognises a sprint hit on the bot from the packets the server sends for it, on the network thread, the moment each
 * packet arrives (including packets unpacked from a {@code ClientboundBundlePacket}).
 * <p>
 * For one sprint hit, a 1.9–1.21 server sends four signals within the burst window ({@link #DEFAULT_WINDOW_MS}):
 * <ul>
 * <li>knockback sound {@code entity.player.attack.knockback} (positional {@code ClientboundSoundPacket} or
 * entity-attached {@code ClientboundSoundEntityPacket}; only sprinting + cooldown &gt; 90%, never crits or sweeps)</li>
 * <li>damage event for the bot ({@code playerAttack == true}, {@code sourceCauseId >= 0})</li>
 * <li>hurt animation for the bot</li>
 * <li>velocity for the bot (the knockback)</li>
 * </ul>
 * Vanilla sends them in the order {@code sound -> damage -> hurt -> velocity}, while custom knockback forks, proxies
 * and protocol translators can bundle or reorder them (including sending velocity before damage, sound or hurt).
 * <p>
 * <b>Windowed correlation.</b> Each signal is stored with its arrival timestamp instead of requiring a fixed sequence:
 * <ul>
 * <li>Up to {@value #MAX_SOUNDS} recent knockback sounds are buffered so simultaneous hits in a trade do not overwrite
 * each other. {@code NO_DAMAGE} cancels the matching sound (same coordinates or same entity id).</li>
 * <li>Damage for another entity ({@code entityId != bot}) never wipes the bot's burst; if a melee damage on another
 * entity arrives right after an untagged knockback sound that is not already paired with bot damage, that sound is
 * tagged with {@code otherEntityId} and {@code otherCauseId} so the game thread can tell whether the sound came from
 * that other attack (e.g. the bot's own sprint hit or the attacker hitting a third player, followed by a crit) or from
 * the opponent hitting the bot.</li>
 * <li>Hurt animation for another entity is ignored; hurt for the bot never wipes sound or damage.</li>
 * <li>On bot velocity, {@link #onVelocity} evaluates all signals currently within {@code windowMs}. If the hit is
 * complete ({@link HitStamp.Reason#SPRINT_HIT}) or definitively {@link HitStamp.Reason#TOO_SLOW}, the burst is
 * consumed immediately. Otherwise the burst stays live for {@link #recheck(HitStamp)} so follow-up packets arriving
 * right after velocity (within {@code windowMs}) can still complete the hit before the next tick starts; the controller
 * calls {@link #finishVelocity(HitStamp)} once that pending velocity is finalised.</li>
 * </ul>
 * <p>
 * <b>Threads.</b> All state methods are {@code synchronized} (the network thread can change after a reconnect, and the
 * game thread calls {@link #recheck} / {@link #finishVelocity} / {@link #clear}). {@code botEntityId} and
 * {@code windowMs} are {@code volatile}.
 */
public final class SprintHitDetector {
	public enum SoundKind {
		KNOCKBACK,
		NO_DAMAGE,
		OTHER
	}

	/** Summary of how much of a pre-velocity sprint hit is currently buffered (for diagnostics and tests). */
	public enum Stage {
		NONE,
		SOUND,
		DAMAGE,
		HURT
	}

	public static final int DEFAULT_WINDOW_MS = 20;

	private static final int MAX_SOUNDS = 4;
	/** Maximum delay after a complete pre-velocity (sound + damage + hurt) burst that still classifies as TOO_SLOW. */
	private static final long TOO_SLOW_MAX_NS = 250_000_000L;
	/** Diagnostic lookback for unmatched upward velocities when logRejections is on. */
	private static final long DIAGNOSTIC_MAX_NS = 250_000_000L;

	private static final class SoundRecord {
		final long nanos;
		final double x;
		final double y;
		final double z;
		final int entityId;
		int otherEntityId = -1;
		int otherCauseId = -1;

		SoundRecord(long nanos, double x, double y, double z, int entityId) {
			this.nanos = nanos;
			this.x = x;
			this.y = y;
			this.z = z;
			this.entityId = entityId;
		}
	}

	private volatile int botEntityId = -1;
	private volatile int windowMs = DEFAULT_WINDOW_MS;

	private final SoundRecord[] sounds = new SoundRecord[MAX_SOUNDS];
	private int soundCount;

	/** Latest valid player-melee damage on the bot. */
	private long damageNanos = HitStamp.NOT_SEEN;
	private int attackerId = -1;
	/** Latest damage on the bot of any kind (even non-player or missing attacker). */
	private long lastBotDamageNanos = HitStamp.NOT_SEEN;
	/** Latest hurt animation on the bot. */
	private long hurtNanos = HitStamp.NOT_SEEN;

	/** Latest bot velocity for pending recheck. */
	private long lastVelocitySeq;
	private long lastVelocityNanos = HitStamp.NOT_SEEN;
	private boolean lastVelocityConsumed = true;

	/** Diagnostics (preserved across consume so unmatched velocities can report recent signals). */
	private long diagSoundNanos = HitStamp.NOT_SEEN;
	private long diagDamageNanos = HitStamp.NOT_SEEN;
	private long diagHurtNanos = HitStamp.NOT_SEEN;

	public SprintHitDetector() {
	}

	/** The bot's entity id, or -1 while there is no player. Game thread writes, network thread reads. */
	public void setBotEntityId(int id) {
		this.botEntityId = id;
	}

	public int botEntityId() {
		return botEntityId;
	}

	/** Longest time span of the packets belonging to one hit. Default {@link #DEFAULT_WINDOW_MS}. */
	public void setWindowMs(int windowMs) {
		this.windowMs = windowMs;
	}

	public int windowMs() {
		return windowMs;
	}

	/** Clears all buffered burst state (e.g. on disconnect / world transfer). */
	public synchronized void clear() {
		for (int i = 0; i < soundCount; i++) {
			sounds[i] = null;
		}

		soundCount = 0;
		damageNanos = HitStamp.NOT_SEEN;
		attackerId = -1;
		lastBotDamageNanos = HitStamp.NOT_SEEN;
		hurtNanos = HitStamp.NOT_SEEN;
		lastVelocityNanos = HitStamp.NOT_SEEN;
		lastVelocityConsumed = true;
		diagSoundNanos = HitStamp.NOT_SEEN;
		diagDamageNanos = HitStamp.NOT_SEEN;
		diagHurtNanos = HitStamp.NOT_SEEN;
	}

	public synchronized void onSound(SoundKind kind, double x, double y, double z, long nanos) {
		switch (kind) {
			case KNOCKBACK -> {
				addSound(new SoundRecord(nanos, x, y, z, -1));
				diagSoundNanos = nanos;
			}
			case NO_DAMAGE -> removeMatchingPositionalSound(x, y, z, nanos);
			case OTHER -> {
			}
		}
	}

	public synchronized void onSoundEntity(SoundKind kind, int entityId, long nanos) {
		switch (kind) {
			case KNOCKBACK -> {
				addSound(new SoundRecord(nanos, Double.NaN, Double.NaN, Double.NaN, entityId));
				diagSoundNanos = nanos;
			}
			case NO_DAMAGE -> removeMatchingEntitySound(entityId, nanos);
			case OTHER -> {
			}
		}
	}

	public synchronized void onDamage(int entityId, boolean playerAttack, int sourceCauseId, long nanos) {
		int bot = botEntityId;

		if (bot == -1) {
			return;
		}

		if (entityId != bot) {
			// Another entity took damage: never wipe the bot's burst. Only tag an untagged recent knockback sound
			// that is not already paired with bot damage so the game thread can reject e.g. the bot's own sprint hit
			// sound leaking into an opponent's crit right after.
			if (playerAttack && sourceCauseId >= 0) {
				tagSoundForOtherDamage(entityId, sourceCauseId, nanos);
			}

			return;
		}

		lastBotDamageNanos = nanos;
		diagDamageNanos = nanos;

		if (playerAttack && sourceCauseId >= 0) {
			damageNanos = nanos;
			attackerId = sourceCauseId;
		} else {
			// Bot took non-melee / unknown-source damage: clear any older valid player damage so it cannot pair with
			// this hit's velocity.
			damageNanos = HitStamp.NOT_SEEN;
			attackerId = -1;
		}
	}

	public synchronized void onHurt(int entityId, long nanos) {
		int bot = botEntityId;

		if (bot == -1 || entityId != bot) {
			return;
		}

		hurtNanos = nanos;
		diagHurtNanos = nanos;
	}

	public synchronized @Nullable HitStamp onVelocity(int entityId, long nanos) {
		int bot = botEntityId;

		if (bot == -1 || entityId != bot) {
			return null;
		}

		long seq = ++lastVelocitySeq;
		lastVelocityNanos = nanos;
		lastVelocityConsumed = false;
		return evaluate(nanos, seq);
	}

	/**
	 * Re-evaluates a previously stamped bot velocity packet after follow-up packets (damage, sound, hurt) may have
	 * arrived. If a newer bot velocity has already replaced it or it was already consumed, returns {@code initial}.
	 */
	public synchronized HitStamp recheck(HitStamp initial) {
		if (initial.velocitySeq() != lastVelocitySeq || lastVelocityConsumed || initial.sprintHit()
				|| initial.reason() == HitStamp.Reason.TOO_SLOW) {
			return initial;
		}

		return evaluate(initial.velocityNanos(), initial.velocitySeq());
	}

	/**
	 * Marks a pending velocity as finished on the game thread and clears only the exact signals that {@code resolved}
	 * actually matched, so signals of a newer hit arriving before {@code onTickStart} are never wiped.
	 */
	public synchronized void finishVelocity(HitStamp resolved) {
		if (resolved.velocitySeq() != lastVelocitySeq || lastVelocityConsumed) {
			return;
		}

		lastVelocityConsumed = true;

		if (resolved.reason() == HitStamp.Reason.NOT_A_HIT) {
			return;
		}

		if (resolved.damageNanos() != HitStamp.NOT_SEEN) {
			if (damageNanos == resolved.damageNanos()) {
				damageNanos = HitStamp.NOT_SEEN;
				attackerId = -1;
			}

			if (lastBotDamageNanos == resolved.damageNanos()) {
				lastBotDamageNanos = HitStamp.NOT_SEEN;
			}
		}

		if (resolved.hurtNanos() != HitStamp.NOT_SEEN && hurtNanos == resolved.hurtNanos()) {
			hurtNanos = HitStamp.NOT_SEEN;
		}

		if (resolved.soundNanos() != HitStamp.NOT_SEEN) {
			removeSoundMatchingStamp(resolved);
		}
	}

	/**
	 * If a bot upward velocity ended as {@code NOT_A_HIT} despite recent combat packets (e.g. spread wider than
	 * {@code burstWindowMs}), returns a short diagnostic string naming the ms gaps; otherwise null.
	 */
	public synchronized @Nullable String diagnosticForUnmatched(long velNanos) {
		boolean nearSound = within(diagSoundNanos, velNanos, DIAGNOSTIC_MAX_NS);
		boolean nearDamage = within(diagDamageNanos, velNanos, DIAGNOSTIC_MAX_NS);
		boolean nearHurt = within(diagHurtNanos, velNanos, DIAGNOSTIC_MAX_NS);

		if (!nearSound && !nearDamage && !nearHurt) {
			return null;
		}

		return String.format(Locale.ROOT, "sound %s | damage %s | hurt %s ms (burstWindow %d ms)",
				relMs(diagSoundNanos, velNanos, nearSound), relMs(diagDamageNanos, velNanos, nearDamage),
				relMs(diagHurtNanos, velNanos, nearHurt), windowMs);
	}

	private static String relMs(long nanos, long velNanos, boolean include) {
		return include ? String.format(Locale.ROOT, "%+.2f", (nanos - velNanos) / 1e6) : "-";
	}

	/**
	 * Current pre-velocity progress for the latest buffered signals (compatible with stage-based tests and diagnostics).
	 */
	public synchronized Stage stage() {
		long w = windowNanos();
		SoundRecord latest = latestSound();

		if (latest == null) {
			return Stage.NONE;
		}

		if (damageNanos != HitStamp.NOT_SEEN && attackerId >= 0 && within(latest.nanos, damageNanos, w)) {
			if (hurtNanos != HitStamp.NOT_SEEN && spanWithin(latest.nanos, damageNanos, hurtNanos, w)) {
				return Stage.HURT;
			}

			return Stage.DAMAGE;
		}

		return Stage.SOUND;
	}

	// ---------------------------------------------------------------- internals

	private long windowNanos() {
		return Math.max(0L, (long) windowMs) * 1_000_000L;
	}

	private static boolean within(long a, long b, long maxDiff) {
		if (a == HitStamp.NOT_SEEN || b == HitStamp.NOT_SEEN) {
			return false;
		}

		long diff = a >= b ? a - b : b - a;
		return diff <= maxDiff;
	}

	private static boolean spanWithin(long a, long b, long c, long maxSpan) {
		long min = Math.min(a, Math.min(b, c));
		long max = Math.max(a, Math.max(b, c));
		return max - min <= maxSpan;
	}

	private static boolean spanWithin(long a, long b, long c, long d, long maxSpan) {
		long min = Math.min(Math.min(a, b), Math.min(c, d));
		long max = Math.max(Math.max(a, b), Math.max(c, d));
		return max - min <= maxSpan;
	}

	private void addSound(SoundRecord record) {
		if (soundCount < MAX_SOUNDS) {
			sounds[soundCount++] = record;
		} else {
			System.arraycopy(sounds, 1, sounds, 0, MAX_SOUNDS - 1);
			sounds[MAX_SOUNDS - 1] = record;
		}
	}

	private void removeSound(SoundRecord target) {
		for (int i = soundCount - 1; i >= 0; i--) {
			if (sounds[i] == target) {
				int tail = soundCount - 1 - i;

				if (tail > 0) {
					System.arraycopy(sounds, i + 1, sounds, i, tail);
				}

				sounds[--soundCount] = null;
				return;
			}
		}
	}

	private void removeSoundMatchingStamp(HitStamp stamp) {
		for (int i = soundCount - 1; i >= 0; i--) {
			SoundRecord r = sounds[i];

			if (r.nanos == stamp.soundNanos() && r.entityId == stamp.soundEntityId()
					&& (r.entityId >= 0 || (r.x == stamp.soundX() && r.y == stamp.soundY() && r.z == stamp.soundZ()))) {
				removeSound(r);
				return;
			}
		}
	}

	private void removeMatchingPositionalSound(double x, double y, double z, long nanos) {
		long w = windowNanos();

		for (int i = soundCount - 1; i >= 0; i--) {
			SoundRecord r = sounds[i];

			if (r.entityId == -1 && r.x == x && r.y == y && r.z == z && within(nanos, r.nanos, w)) {
				long removedNanos = r.nanos;
				removeSound(r);

				if (diagSoundNanos == removedNanos) {
					diagSoundNanos = soundCount > 0 ? sounds[soundCount - 1].nanos : HitStamp.NOT_SEEN;
				}

				return;
			}
		}
	}

	private void removeMatchingEntitySound(int entityId, long nanos) {
		long w = windowNanos();

		for (int i = soundCount - 1; i >= 0; i--) {
			SoundRecord r = sounds[i];

			if (r.entityId == entityId && within(nanos, r.nanos, w)) {
				long removedNanos = r.nanos;
				removeSound(r);

				if (diagSoundNanos == removedNanos) {
					diagSoundNanos = soundCount > 0 ? sounds[soundCount - 1].nanos : HitStamp.NOT_SEEN;
				}

				return;
			}
		}
	}

	private void tagSoundForOtherDamage(int otherEntityId, int otherCauseId, long nanos) {
		long w = windowNanos();

		for (int i = soundCount - 1; i >= 0; i--) {
			SoundRecord r = sounds[i];

			if (r.otherCauseId != -1 || r.nanos > nanos || nanos - r.nanos > w) {
				continue;
			}

			// Do not tag a sound that already preceded bot damage in this burst (sound <= botDamage <= otherDamage).
			if (damageNanos != HitStamp.NOT_SEEN && r.nanos <= damageNanos && damageNanos <= nanos
					&& damageNanos - r.nanos <= w) {
				continue;
			}

			r.otherEntityId = otherEntityId;
			r.otherCauseId = otherCauseId;
			return;
		}
	}

	private @Nullable SoundRecord latestSound() {
		return soundCount == 0 ? null : sounds[soundCount - 1];
	}

	/**
	 * Picks the best knockback sound whose total span with {@code (damageNanos, hurtNanos, velNanos)} fits inside
	 * {@code w}: prefers untagged sounds over tagged ones, breaking ties by newest arrival.
	 */
	private @Nullable SoundRecord pickSoundForCompleteBurst(long velNanos, long w) {
		SoundRecord taggedFallback = null;

		for (int i = soundCount - 1; i >= 0; i--) {
			SoundRecord r = sounds[i];

			if (!spanWithin(r.nanos, damageNanos, hurtNanos, velNanos, w)) {
				continue;
			}

			if (r.otherCauseId == -1) {
				return r;
			}

			if (taggedFallback == null) {
				taggedFallback = r;
			}
		}

		return taggedFallback;
	}

	/**
	 * Picks the best knockback sound within {@code w} of {@code velNanos}: prefers an untagged sound over one tagged
	 * by another entity's damage, breaking ties by newest arrival.
	 */
	private @Nullable SoundRecord pickSoundInWindow(long velNanos, long w) {
		SoundRecord taggedFallback = null;

		for (int i = soundCount - 1; i >= 0; i--) {
			SoundRecord r = sounds[i];

			if (!within(r.nanos, velNanos, w)) {
				continue;
			}

			if (r.otherCauseId == -1) {
				return r;
			}

			if (taggedFallback == null) {
				taggedFallback = r;
			}
		}

		return taggedFallback;
	}

	/** Finds a complete pre-velocity (sound + damage + hurt) burst that arrived earlier than {@code w} before velocity. */
	private @Nullable SoundRecord findTooSlowSound(long velNanos, long w) {
		if (damageNanos == HitStamp.NOT_SEEN || hurtNanos == HitStamp.NOT_SEEN || attackerId < 0) {
			return null;
		}

		if (damageNanos > velNanos || hurtNanos > velNanos || !within(damageNanos, hurtNanos, w)) {
			return null;
		}

		SoundRecord taggedFallback = null;

		for (int i = soundCount - 1; i >= 0; i--) {
			SoundRecord r = sounds[i];

			if (r.nanos > velNanos || !spanWithin(r.nanos, damageNanos, hurtNanos, w)) {
				continue;
			}

			long earliest = Math.min(r.nanos, Math.min(damageNanos, hurtNanos));
			long latest = Math.max(r.nanos, Math.max(damageNanos, hurtNanos));

			if (velNanos - earliest > w && velNanos - latest <= TOO_SLOW_MAX_NS) {
				if (r.otherCauseId == -1) {
					return r;
				}

				if (taggedFallback == null) {
					taggedFallback = r;
				}
			}
		}

		return taggedFallback;
	}

	private HitStamp evaluate(long velNanos, long seq) {
		long w = windowNanos();
		boolean hasValidDamage = damageNanos != HitStamp.NOT_SEEN && attackerId >= 0 && within(damageNanos, velNanos, w);
		boolean hasAnyBotDamage = lastBotDamageNanos != HitStamp.NOT_SEEN && within(lastBotDamageNanos, velNanos, w);
		boolean hasHurt = hurtNanos != HitStamp.NOT_SEEN && within(hurtNanos, velNanos, w);

		// 1. All four signals present within a single w-wide burst -> SPRINT_HIT.
		if (hasValidDamage && hasHurt) {
			SoundRecord completeSound = pickSoundForCompleteBurst(velNanos, w);

			if (completeSound != null) {
				HitStamp stamp = buildStamp(HitStamp.Reason.SPRINT_HIT, velNanos, seq, completeSound, attackerId,
						damageNanos, hurtNanos);
				consumeBurst(completeSound);
				return stamp;
			}
		}

		SoundRecord sound = pickSoundInWindow(velNanos, w);

		if (sound != null && hasValidDamage && hasHurt) {
			// Signals are each within w of velocity, but no sound fits within a single w-wide span -> TOO_SLOW.
			HitStamp stamp = buildStamp(HitStamp.Reason.TOO_SLOW, velNanos, seq, sound, attackerId, damageNanos, hurtNanos);
			consumeBurst(sound);
			return stamp;
		}

		// 2. Complete pre-velocity (sound + damage + hurt) burst arrived > w before velocity -> TOO_SLOW.
		SoundRecord slowSound = findTooSlowSound(velNanos, w);

		if (slowSound != null) {
			HitStamp stamp = buildStamp(HitStamp.Reason.TOO_SLOW, velNanos, seq, slowSound, attackerId, damageNanos, hurtNanos);
			consumeBurst(slowSound);
			return stamp;
		}

		// 3. Partial in-window matches (kept unconsumed so follow-up packets can complete them via recheck()).
		if (sound != null && hasValidDamage) {
			if (spanWithin(sound.nanos, damageNanos, velNanos, w)) {
				return buildStamp(HitStamp.Reason.NO_HURT_ANIMATION, velNanos, seq, sound, attackerId, damageNanos,
						HitStamp.NOT_SEEN);
			}
		}

		if (sound != null && !hasValidDamage) {
			return buildStamp(HitStamp.Reason.NO_DAMAGE_EVENT, velNanos, seq, sound, -1,
					hasAnyBotDamage ? lastBotDamageNanos : HitStamp.NOT_SEEN, hasHurt ? hurtNanos : HitStamp.NOT_SEEN);
		}

		if (hasValidDamage || hasAnyBotDamage) {
			long dmg = hasValidDamage ? damageNanos : lastBotDamageNanos;
			return buildStamp(HitStamp.Reason.NO_KNOCKBACK_SOUND, velNanos, seq, null, hasValidDamage ? attackerId : -1, dmg,
					hasHurt ? hurtNanos : HitStamp.NOT_SEEN);
		}

		return buildStamp(HitStamp.Reason.NOT_A_HIT, velNanos, seq, null, -1, HitStamp.NOT_SEEN,
				hasHurt ? hurtNanos : HitStamp.NOT_SEEN);
	}

	private void consumeBurst(SoundRecord matchedSound) {
		removeSound(matchedSound);
		damageNanos = HitStamp.NOT_SEEN;
		attackerId = -1;
		lastBotDamageNanos = HitStamp.NOT_SEEN;
		hurtNanos = HitStamp.NOT_SEEN;
		lastVelocityConsumed = true;
	}

	private static HitStamp buildStamp(HitStamp.Reason reason, long velNanos, long seq, @Nullable SoundRecord sound,
			int attacker, long dmgNanos, long hrtNanos) {
		return new HitStamp(
				reason,
				velNanos,
				attacker,
				sound != null ? sound.x : Double.NaN,
				sound != null ? sound.y : Double.NaN,
				sound != null ? sound.z : Double.NaN,
				sound != null ? sound.entityId : -1,
				sound != null ? sound.otherEntityId : -1,
				sound != null ? sound.otherCauseId : -1,
				sound != null ? sound.nanos : HitStamp.NOT_SEEN,
				dmgNanos,
				hrtNanos,
				seq);
	}
}
