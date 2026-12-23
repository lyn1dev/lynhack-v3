package dev.lyn1.mymod.bot.target;

import java.util.Locale;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * Who the bot is fighting: the rules, with no game types, so unit tests can drive them. {@link BotTarget} feeds it from
 * the game.
 * <ul>
 * <li>No target: the first player the bot hits, or the first player who hurts the bot, becomes the target.</li>
 * <li>A target is set: a player the bot hits becomes the new target (switch). A player who hurts the bot does not.</li>
 * <li>The target is cleared when {@link #clearReason} finds a reason (it or the bot died, left, was teleported...), or
 * when the bot is turned off or disconnects.</li>
 * </ul>
 * A player is identified by entity id and UUID together: the same player coming back (respawned, re-entered render
 * distance) is a new entity, and by then the target was cleared anyway.
 */
public final class TargetTracker {
	public static final double DEFAULT_TELEPORT_DISTANCE = 10.0;
	public static final double MIN_TELEPORT_DISTANCE = 4.0;
	public static final double MAX_TELEPORT_DISTANCE = 64.0;

	/** Clamps a config teleport distance to the slider range (4 to 64 blocks), falling back to 10 on NaN/infinity. */
	public static double sanitizeTeleportDistance(double value) {
		if (!Double.isFinite(value)) {
			return DEFAULT_TELEPORT_DISTANCE;
		}

		return Math.max(MIN_TELEPORT_DISTANCE, Math.min(MAX_TELEPORT_DISTANCE, value));
	}

	/** How a target was chosen. */
	public enum Source {
		BOT_HIT("the bot hit them"),
		HURT_BOT("they hurt the bot"),
		MANUAL("set by the bot");

		private final String description;

		Source(String description) {
			this.description = description;
		}

		public String description() {
			return description;
		}
	}

	public record Target(int entityId, UUID uuid, String name, Source source, long sinceTick) {
		public boolean is(int id, UUID other) {
			return entityId == id && uuid.equals(other);
		}

		public String label() {
			return name + " #" + entityId;
		}
	}

	/** One change of target: before or after is null when there was or is no target. */
	public record Change(@Nullable Target before, @Nullable Target after, String reason) {
		/** e.g. "set: Steve #57 (they hurt the bot)", "switched: Steve #57 -> Alex #80 (the bot hit them)". */
		public String describe() {
			if (before == null && after != null) {
				return "set: " + after.label() + " (" + reason + ")";
			}

			if (before != null && after != null) {
				return "switched: " + before.label() + " -> " + after.label() + " (" + reason + ")";
			}

			return "cleared: " + (before == null ? "-" : before.label()) + " (" + reason + ")";
		}
	}

	/**
	 * What the game showed this tick, for {@link #clearReason}. Distances are in blocks; NaN = not measured.
	 *
	 * @param botChanged         the bot is a new player object or in a new world since last tick (respawn, dimension)
	 * @param botDead            the bot's health is 0
	 * @param botMoved           how far the bot moved since last tick
	 * @param targetPresent      the target entity is still in the bot's world (not removed or replaced)
	 * @param targetOnline       the target is still in the server's player list
	 * @param targetDead         the target's health is 0
	 * @param targetMoved        how far the target's server position moved since last tick
	 * @param targetDistance     horizontal distance from the bot to the target
	 * @param renderDistance     the bot's render distance in blocks
	 * @param teleportDistance   moving further than this in one tick counts as a teleport
	 */
	public record Observation(boolean botChanged, boolean botDead, double botMoved, boolean targetPresent,
			boolean targetOnline, boolean targetDead, double targetMoved, double targetDistance, double renderDistance,
			double teleportDistance) {
	}

	private @Nullable Target target;

	public @Nullable Target target() {
		return target;
	}

	public boolean isTarget(int entityId, UUID uuid) {
		Target t = target;
		return t != null && t.is(entityId, uuid);
	}

	/** The bot hit a player: it becomes the target, or the target switches to it. Null when it already is the target. */
	public @Nullable Change botHit(int entityId, UUID uuid, String name, long tick) {
		if (isTarget(entityId, uuid)) {
			return null;
		}

		return change(new Target(entityId, uuid, name, Source.BOT_HIT, tick), Source.BOT_HIT.description());
	}

	/** A player hurt the bot: it becomes the target only if there is none. Null when nothing changed. */
	public @Nullable Change hurtBy(int entityId, UUID uuid, String name, long tick) {
		if (target != null) {
			return null;
		}

		return change(new Target(entityId, uuid, name, Source.HURT_BOT, tick), Source.HURT_BOT.description());
	}

	/** The bot's own choice (for its future fight logic). Null when it already is the target. */
	public @Nullable Change set(int entityId, UUID uuid, String name, long tick) {
		if (isTarget(entityId, uuid)) {
			return null;
		}

		return change(new Target(entityId, uuid, name, Source.MANUAL, tick), Source.MANUAL.description());
	}

	/** Clears the target. Null when there was none. */
	public @Nullable Change clear(String reason) {
		if (target == null) {
			return null;
		}

		return change(null, reason);
	}

	private Change change(@Nullable Target next, String reason) {
		Change c = new Change(target, next, reason);
		target = next;
		return c;
	}

	/** Why the target must be cleared, checked in this order, or null to keep it. */
	public static @Nullable String clearReason(Observation o) {
		if (o.botChanged()) {
			return "the bot respawned or changed world";
		}

		if (o.botDead()) {
			return "the bot died";
		}

		if (o.botMoved() > o.teleportDistance()) {
			return String.format(Locale.ROOT, "the bot was teleported (%.1f blocks in one tick)", o.botMoved());
		}

		if (!o.targetPresent()) {
			return o.targetOnline() ? "the target left the bot's render distance" : "the target left the server";
		}

		if (o.targetDead()) {
			return "the target died";
		}

		if (o.targetMoved() > o.teleportDistance()) {
			return String.format(Locale.ROOT, "the target was teleported (%.1f blocks in one tick)", o.targetMoved());
		}

		if (o.targetDistance() > o.renderDistance()) {
			return String.format(Locale.ROOT, "the target left the bot's render distance (%.0f blocks away, render "
					+ "distance %.0f)", o.targetDistance(), o.renderDistance());
		}

		return null;
	}
}
