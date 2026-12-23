package dev.lyn1.mymod.bot.jumpreset;

/**
 * What the network thread knew when a velocity packet for the bot arrived (or after follow-up packets of the same hit
 * arrived). Attached to that packet (see {@link HitStampHolder}) and read on the game thread when the packet is
 * applied.
 * <p>
 * Times are {@code Util.getNanos()} readings taken on the network thread the moment each packet was handled there;
 * {@link #NOT_SEEN} means that packet was not part of this hit.
 *
 * @param reason            whether this was a sprint hit, or why not
 * @param velocityNanos     when the velocity packet arrived (the hit's "t0")
 * @param attackerId        entity id of the attacker from the damage event ({@code sourceCauseId}), or -1
 * @param soundX            position of the knockback sound (positional packet), NaN if none or entity-attached
 * @param soundY            see soundX
 * @param soundZ            see soundX
 * @param soundEntityId     entity id of an entity-attached knockback sound ({@code ClientboundSoundEntityPacket}), or -1
 * @param soundOtherEntityId if another entity took melee damage right after this sound, that victim's entity id; else -1
 * @param soundOtherCauseId if another entity took melee damage right after this sound (possible claim by another hit),
 *                          that damage's cause entity id so the game thread can disambiguate by position; else -1
 * @param soundNanos        when the knockback sound arrived
 * @param damageNanos       when the damage event arrived
 * @param hurtNanos         when the hurt animation arrived
 * @param velocitySeq       monotonic id of the bot velocity packet in {@link SprintHitDetector}, for safe rechecking
 */
public record HitStamp(Reason reason, long velocityNanos, int attackerId, double soundX, double soundY, double soundZ,
		int soundEntityId, int soundOtherEntityId, int soundOtherCauseId, long soundNanos, long damageNanos,
		long hurtNanos, long velocitySeq) {
	public static final long NOT_SEEN = Long.MIN_VALUE;

	public enum Reason {
		/** Knockback sound, damage event, hurt animation and velocity, all inside the burst window. */
		SPRINT_HIT("sprint hit"),
		/** No damage event for the bot came with this velocity (explosion, server push, ...). Not logged. */
		NOT_A_HIT("velocity without a hit"),
		/** The bot was damaged in the burst, but there was no knockback sound: a normal, crit or sweep hit. */
		NO_KNOCKBACK_SOUND("hit without the knockback sound (normal, crit or sweep hit)"),
		/** Knockback sound, but no valid player-melee damage event for the bot (e.g. blocked by a shield). */
		NO_DAMAGE_EVENT("knockback sound but no damage event"),
		/** Knockback sound and damage event, but no hurt animation in the burst. */
		NO_HURT_ANIMATION("no hurt animation"),
		/** All four packets came, but spread over more than the burst window. */
		TOO_SLOW("packets spread over more than the burst window");

		private final String description;

		Reason(String description) {
			this.description = description;
		}

		public String description() {
			return description;
		}
	}

	public boolean sprintHit() {
		return reason == Reason.SPRINT_HIT;
	}
}
