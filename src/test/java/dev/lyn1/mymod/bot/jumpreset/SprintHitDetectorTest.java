package dev.lyn1.mymod.bot.jumpreset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.lyn1.mymod.bot.jumpreset.SprintHitDetector.SoundKind;
import dev.lyn1.mymod.bot.jumpreset.SprintHitDetector.Stage;

class SprintHitDetectorTest {
	private static final long BASE = 1_000_000_000L;
	private static final int BOT = 7;
	private static final int ATTACKER = 42;
	private static final int OTHER = 99;

	private SprintHitDetector d;

	private static long t(double ms) {
		return BASE + Math.round(ms * 1e6);
	}

	@BeforeEach
	void setUp() {
		d = new SprintHitDetector();
		d.setBotEntityId(BOT);
		d.setWindowMs(20);
	}

	private void sound(double ms) {
		d.onSound(SoundKind.KNOCKBACK, 1.5, 64, -2.5, t(ms));
	}

	@Test
	void fullOrderIsSprintHit() {
		sound(0);
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		d.onHurt(BOT, t(0.2));
		HitStamp s = d.onVelocity(BOT, t(0.3));
		assertNotNull(s);
		assertEquals(HitStamp.Reason.SPRINT_HIT, s.reason());
		assertEquals(ATTACKER, s.attackerId());
		assertEquals(1.5, s.soundX());
		assertEquals(64, s.soundY());
		assertEquals(-2.5, s.soundZ());
		assertEquals(-1, s.soundEntityId());
		assertEquals(-1, s.soundOtherCauseId());
		assertEquals(t(0), s.soundNanos());
		assertEquals(t(0.1), s.damageNanos());
		assertEquals(t(0.2), s.hurtNanos());
		assertEquals(t(0.3), s.velocityNanos());
		assertEquals(Stage.NONE, d.stage());
	}

	@Test
	void otherSoundsDoNotMatter() {
		sound(0);
		d.onSound(SoundKind.OTHER, 0, 0, 0, t(0.05));
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		d.onSound(SoundKind.OTHER, 0, 0, 0, t(0.15));
		d.onHurt(BOT, t(0.2));
		d.onSound(SoundKind.OTHER, 0, 0, 0, t(0.25));
		assertEquals(HitStamp.Reason.SPRINT_HIT, d.onVelocity(BOT, t(0.3)).reason());
	}

	@Test
	void withoutSoundIsNoKnockbackSound() {
		d.onDamage(BOT, true, ATTACKER, t(0));
		d.onHurt(BOT, t(0.1));
		HitStamp s = d.onVelocity(BOT, t(0.2));
		assertEquals(HitStamp.Reason.NO_KNOCKBACK_SOUND, s.reason());
		assertEquals(ATTACKER, s.attackerId());
	}

	@Test
	void velocityAloneIsNotAHit() {
		assertEquals(HitStamp.Reason.NOT_A_HIT, d.onVelocity(BOT, t(0)).reason());
	}

	@Test
	void velocityLongAfterDamageIsNotAHit() {
		d.onDamage(BOT, true, ATTACKER, t(0));
		assertEquals(HitStamp.Reason.NOT_A_HIT, d.onVelocity(BOT, t(25)).reason());
	}

	@Test
	void soundThenVelocityIsNoDamageEvent() {
		sound(0);
		assertEquals(HitStamp.Reason.NO_DAMAGE_EVENT, d.onVelocity(BOT, t(0.1)).reason());
	}

	@Test
	void soundDamageThenVelocityIsNoHurtAnimation() {
		sound(0);
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		assertEquals(HitStamp.Reason.NO_HURT_ANIMATION, d.onVelocity(BOT, t(0.2)).reason());
	}

	@Test
	void noDamageSoundAtSamePositionResets() {
		sound(0);
		d.onSound(SoundKind.NO_DAMAGE, 1.5, 64, -2.5, t(0.05));
		assertEquals(Stage.NONE, d.stage());
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		d.onHurt(BOT, t(0.2));
		assertEquals(HitStamp.Reason.NO_KNOCKBACK_SOUND, d.onVelocity(BOT, t(0.3)).reason());
	}

	@Test
	void noDamageSoundElsewhereIsIgnored() {
		sound(0);
		d.onSound(SoundKind.NO_DAMAGE, 9, 64, -2.5, t(0.05));
		assertEquals(Stage.SOUND, d.stage());
	}

	@Test
	void badBotDamagePreventsSprintHit() {
		sound(1);
		d.onDamage(BOT, false, ATTACKER, t(1.1));
		d.onHurt(BOT, t(1.2));
		assertEquals(HitStamp.Reason.NO_DAMAGE_EVENT, d.onVelocity(BOT, t(1.3)).reason());

		d.clear();
		sound(2);
		d.onDamage(BOT, true, -1, t(2.1));
		d.onHurt(BOT, t(2.2));
		assertEquals(HitStamp.Reason.NO_DAMAGE_EVENT, d.onVelocity(BOT, t(2.3)).reason());
	}

	@Test
	void otherEntityDamageDoesNotWipeBurst() {
		sound(0);
		d.onDamage(OTHER, true, 123, t(0.05));
		assertEquals(Stage.SOUND, d.stage());
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		assertEquals(Stage.DAMAGE, d.stage());
		d.onHurt(BOT, t(0.2));
		HitStamp s = d.onVelocity(BOT, t(0.3));
		assertEquals(HitStamp.Reason.SPRINT_HIT, s.reason());
		assertEquals(ATTACKER, s.attackerId());
		// The sound carries the other damage's cause so the game thread can disambiguate by position.
		assertEquals(123, s.soundOtherCauseId());
		assertEquals(OTHER, s.soundOtherEntityId());
	}

	@Test
	void otherEntityDamageAfterBotDamageDoesNotTagOrWipe() {
		sound(0);
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		d.onDamage(ATTACKER, true, BOT, t(0.15));
		d.onHurt(BOT, t(0.2));
		HitStamp s = d.onVelocity(BOT, t(0.3));
		assertEquals(HitStamp.Reason.SPRINT_HIT, s.reason());
		assertEquals(-1, s.soundOtherCauseId());
	}

	@Test
	void simultaneousSprintTradePicksUntaggedSound() {
		// Bot sprint-hits opponent, then opponent sprint-hits bot.
		d.onSound(SoundKind.KNOCKBACK, 0, 64, 0, t(0));
		d.onDamage(ATTACKER, true, BOT, t(0.05));
		d.onSound(SoundKind.KNOCKBACK, 2.5, 64, 0, t(0.1));
		d.onDamage(BOT, true, ATTACKER, t(0.15));
		d.onHurt(BOT, t(0.2));
		HitStamp s = d.onVelocity(BOT, t(0.25));
		assertEquals(HitStamp.Reason.SPRINT_HIT, s.reason());
		assertEquals(2.5, s.soundX());
		assertEquals(-1, s.soundOtherCauseId());

		// Reversed sound arrival: opponent's sound arrives first, then bot's sound + opponent's damage, then bot's damage.
		d.onSound(SoundKind.KNOCKBACK, 2.5, 64, 0, t(100));
		d.onSound(SoundKind.KNOCKBACK, 0, 64, 0, t(100.05));
		d.onDamage(ATTACKER, true, BOT, t(100.1));
		d.onDamage(BOT, true, ATTACKER, t(100.15));
		d.onHurt(BOT, t(100.2));
		HitStamp s2 = d.onVelocity(BOT, t(100.25));
		assertEquals(HitStamp.Reason.SPRINT_HIT, s2.reason());
		assertEquals(2.5, s2.soundX());
		assertEquals(-1, s2.soundOtherCauseId());
	}

	@Test
	void reorderedPreVelocityOrdersAllMatch() {
		// D -> S -> H -> V
		d.onDamage(BOT, true, ATTACKER, t(0));
		sound(0.1);
		d.onHurt(BOT, t(0.2));
		assertEquals(HitStamp.Reason.SPRINT_HIT, d.onVelocity(BOT, t(0.3)).reason());

		// D -> H -> S -> V
		d.onDamage(BOT, true, ATTACKER, t(100));
		d.onHurt(BOT, t(100.1));
		sound(100.2);
		assertEquals(HitStamp.Reason.SPRINT_HIT, d.onVelocity(BOT, t(100.3)).reason());

		// S -> H -> D -> V
		sound(200);
		d.onHurt(BOT, t(200.1));
		d.onDamage(BOT, true, ATTACKER, t(200.2));
		assertEquals(HitStamp.Reason.SPRINT_HIT, d.onVelocity(BOT, t(200.3)).reason());

		// H -> S -> D -> V
		d.onHurt(BOT, t(300));
		sound(300.1);
		d.onDamage(BOT, true, ATTACKER, t(300.2));
		assertEquals(HitStamp.Reason.SPRINT_HIT, d.onVelocity(BOT, t(300.3)).reason());

		// H -> D -> S -> V
		d.onHurt(BOT, t(400));
		d.onDamage(BOT, true, ATTACKER, t(400.1));
		sound(400.2);
		assertEquals(HitStamp.Reason.SPRINT_HIT, d.onVelocity(BOT, t(400.3)).reason());
	}

	@Test
	void velocityBeforeDamageSoundHurtRechecksToSprintHit() {
		HitStamp initial = d.onVelocity(BOT, t(0));
		assertEquals(HitStamp.Reason.NOT_A_HIT, initial.reason());
		assertEquals(-1, initial.attackerId());
		sound(0.05);
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		d.onHurt(BOT, t(0.15));
		HitStamp updated = d.recheck(initial);
		assertEquals(HitStamp.Reason.SPRINT_HIT, updated.reason());
		assertEquals(ATTACKER, updated.attackerId());
		assertEquals(t(0), updated.velocityNanos());
		assertEquals(t(0.05), updated.soundNanos());
		assertEquals(t(0.1), updated.damageNanos());
		assertEquals(t(0.15), updated.hurtNanos());
		assertEquals(Stage.NONE, d.stage());
	}

	@Test
	void hurtAfterVelocityRechecksToSprintHit() {
		sound(0);
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		HitStamp initial = d.onVelocity(BOT, t(0.2));
		assertEquals(HitStamp.Reason.NO_HURT_ANIMATION, initial.reason());
		assertEquals(ATTACKER, initial.attackerId());
		d.onHurt(BOT, t(0.25));
		HitStamp updated = d.recheck(initial);
		assertEquals(HitStamp.Reason.SPRINT_HIT, updated.reason());
		assertEquals(t(0.25), updated.hurtNanos());
	}

	@Test
	void soundAfterVelocityRechecksToSprintHit() {
		d.onDamage(BOT, true, ATTACKER, t(0));
		d.onHurt(BOT, t(0.05));
		HitStamp initial = d.onVelocity(BOT, t(0.1));
		assertEquals(HitStamp.Reason.NO_KNOCKBACK_SOUND, initial.reason());
		sound(0.15);
		HitStamp updated = d.recheck(initial);
		assertEquals(HitStamp.Reason.SPRINT_HIT, updated.reason());
		assertEquals(t(0.15), updated.soundNanos());
	}

	@Test
	void critAfterVelocityStaysNoKnockbackSound() {
		HitStamp initial = d.onVelocity(BOT, t(0));
		assertEquals(HitStamp.Reason.NOT_A_HIT, initial.reason());
		d.onDamage(BOT, true, ATTACKER, t(0.05));
		d.onHurt(BOT, t(0.1));
		HitStamp updated = d.recheck(initial);
		assertEquals(HitStamp.Reason.NO_KNOCKBACK_SOUND, updated.reason());
		assertEquals(ATTACKER, updated.attackerId());
	}

	@Test
	void entitySoundMatchesAndNoDamageCancels() {
		d.onSoundEntity(SoundKind.KNOCKBACK, ATTACKER, t(0));
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		d.onHurt(BOT, t(0.2));
		HitStamp s = d.onVelocity(BOT, t(0.3));
		assertEquals(HitStamp.Reason.SPRINT_HIT, s.reason());
		assertEquals(ATTACKER, s.soundEntityId());
		assertTrue(Double.isNaN(s.soundX()));

		// Matching entity NO_DAMAGE cancels it; another entity's NO_DAMAGE does not.
		d.onSoundEntity(SoundKind.KNOCKBACK, ATTACKER, t(100));
		d.onSoundEntity(SoundKind.NO_DAMAGE, OTHER, t(100.05));
		assertEquals(Stage.SOUND, d.stage());
		d.onSoundEntity(SoundKind.NO_DAMAGE, ATTACKER, t(100.1));
		assertEquals(Stage.NONE, d.stage());
		d.onDamage(BOT, true, ATTACKER, t(100.15));
		d.onHurt(BOT, t(100.2));
		assertEquals(HitStamp.Reason.NO_KNOCKBACK_SOUND, d.onVelocity(BOT, t(100.25)).reason());
	}

	@Test
	void recheckDoesNotCrossIntoNewerVelocity() {
		HitStamp v1 = d.onVelocity(BOT, t(0));
		assertEquals(HitStamp.Reason.NOT_A_HIT, v1.reason());
		sound(0.1);
		d.onDamage(BOT, true, ATTACKER, t(0.2));
		d.onHurt(BOT, t(0.3));
		HitStamp v2 = d.onVelocity(BOT, t(0.4));
		assertEquals(HitStamp.Reason.SPRINT_HIT, v2.reason());
		assertEquals(HitStamp.Reason.NOT_A_HIT, d.recheck(v1).reason());
	}

	@Test
	void finishVelocityPreventsSignalReuseWithoutWipingNewerHit() {
		d.onDamage(BOT, true, ATTACKER, t(0));
		d.onHurt(BOT, t(0.1));
		HitStamp v1 = d.onVelocity(BOT, t(0.2));
		assertEquals(HitStamp.Reason.NO_KNOCKBACK_SOUND, v1.reason());
		d.finishVelocity(v1);
		assertEquals(HitStamp.Reason.NOT_A_HIT, d.onVelocity(BOT, t(1.0)).reason());

		// A NOT_A_HIT velocity finalised after a newer hit's signals arrived must NOT wipe the newer hit's signals.
		d.clear();
		HitStamp stray = d.onVelocity(BOT, t(100));
		assertEquals(HitStamp.Reason.NOT_A_HIT, stray.reason());
		d.onSound(SoundKind.KNOCKBACK, 2, 64, 0, t(115));
		d.onDamage(BOT, true, ATTACKER, t(115.1));
		d.onHurt(BOT, t(115.2));
		d.finishVelocity(stray);
		assertEquals(HitStamp.Reason.SPRINT_HIT, d.onVelocity(BOT, t(115.3)).reason());
	}

	@Test
	void soundAfterUnconsumedBotDamageStillTaggedForOtherDamage() {
		// Unconsumed earlier bot damage at t=0, then bot sprint-hits opponent at t=5 (sound + damage(opponent, bot)),
		// then opponent crits bot at t=8: sound must be tagged with otherCauseId=BOT, otherEntityId=ATTACKER.
		d.onDamage(BOT, true, ATTACKER, t(0));
		d.onSound(SoundKind.KNOCKBACK, 0, 64, 0, t(5));
		d.onDamage(ATTACKER, true, BOT, t(5.1));
		d.onDamage(BOT, true, ATTACKER, t(8));
		d.onHurt(BOT, t(8.1));
		HitStamp s = d.onVelocity(BOT, t(8.2));
		assertEquals(HitStamp.Reason.SPRINT_HIT, s.reason());
		assertEquals(BOT, s.soundOtherCauseId());
		assertEquals(ATTACKER, s.soundOtherEntityId());
	}

	@Test
	void completeBurstPrefersInSpanSoundOverOutOfSpanNewerSound() {
		// sound1=0, dmg=0.1, hurt=0.2, vel=15 all fit inside 20 ms; an unrelated sound2=22 (also within 20 ms of vel=15)
		// must not force a false TOO_SLOW when sound1 fits the full burst span.
		d.onSound(SoundKind.KNOCKBACK, 1, 64, 0, t(0));
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		d.onHurt(BOT, t(0.2));
		d.onSound(SoundKind.KNOCKBACK, 9, 64, 0, t(14));
		// Now push vel=15 -> sound2=14 fits too; test sound2 arriving AFTER vel at t=22 via pending recheck:
		d.clear();
		d.onSound(SoundKind.KNOCKBACK, 1, 64, 0, t(0));
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		HitStamp initial = d.onVelocity(BOT, t(15));
		assertEquals(HitStamp.Reason.NO_HURT_ANIMATION, initial.reason());
		d.onHurt(BOT, t(15.2));
		d.onSound(SoundKind.KNOCKBACK, 9, 64, 0, t(22));
		HitStamp updated = d.recheck(initial);
		assertEquals(HitStamp.Reason.SPRINT_HIT, updated.reason());
		assertEquals(1.0, updated.soundX());
	}

	@Test
	void noDamageSoundClearsDiagSound() {
		sound(0);
		d.onSound(SoundKind.NO_DAMAGE, 1.5, 64, -2.5, t(0.05));
		assertNull(d.diagnosticForUnmatched(t(10)));
	}

	@Test
	void totalSpanExceedingWindowIsTooSlow() {
		sound(0);
		HitStamp initial = d.onVelocity(BOT, t(15));
		assertEquals(HitStamp.Reason.NO_DAMAGE_EVENT, initial.reason());
		d.onDamage(BOT, true, ATTACKER, t(25));
		d.onHurt(BOT, t(25.1));
		// Each signal is <= 20 ms from velocity, but total span is 25.1 ms > 20 ms.
		assertEquals(HitStamp.Reason.TOO_SLOW, d.recheck(initial).reason());
	}

	@Test
	void diagnosticForUnmatchedReportsOutOfWindowCombat() {
		d.onDamage(BOT, true, ATTACKER, t(0));
		d.onHurt(BOT, t(0.1));
		HitStamp s = d.onVelocity(BOT, t(50));
		assertEquals(HitStamp.Reason.NOT_A_HIT, s.reason());
		String diag = d.diagnosticForUnmatched(t(50));
		assertNotNull(diag);
		assertTrue(diag.contains("damage -50.00"), diag);
		assertTrue(diag.contains("hurt -49.90"), diag);
		assertNull(d.diagnosticForUnmatched(t(500)));
	}

	@Test
	void hurtForOtherEntityChangesNothing() {
		sound(0);
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		d.onHurt(8, t(0.15));
		assertEquals(Stage.DAMAGE, d.stage());
		d.onHurt(BOT, t(0.2));
		assertEquals(Stage.HURT, d.stage());
		d.onHurt(8, t(0.25));
		assertEquals(Stage.HURT, d.stage());
	}

	@Test
	void velocityForOtherEntityIsIgnored() {
		sound(0);
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		d.onHurt(BOT, t(0.2));
		assertNull(d.onVelocity(8, t(0.25)));
		assertEquals(Stage.HURT, d.stage());
		assertEquals(HitStamp.Reason.SPRINT_HIT, d.onVelocity(BOT, t(0.3)).reason());
	}

	@Test
	void slowVelocityIsTooSlowUnlessWindowWidened() {
		sound(0);
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		d.onHurt(BOT, t(0.2));
		assertEquals(HitStamp.Reason.TOO_SLOW, d.onVelocity(BOT, t(25)).reason());
		d.setWindowMs(50);
		sound(100);
		d.onDamage(BOT, true, ATTACKER, t(100.1));
		d.onHurt(BOT, t(100.2));
		assertEquals(HitStamp.Reason.SPRINT_HIT, d.onVelocity(BOT, t(125)).reason());
	}

	@Test
	void slowDamageDoesNotPairWithOldSound() {
		sound(0);
		d.onDamage(BOT, true, ATTACKER, t(25));
		assertEquals(Stage.SOUND, d.stage());
		d.onHurt(BOT, t(25.1));
		assertEquals(HitStamp.Reason.NO_KNOCKBACK_SOUND, d.onVelocity(BOT, t(25.2)).reason());
	}

	@Test
	void noBotIdReturnsNull() {
		d.setBotEntityId(-1);
		sound(0);
		assertNull(d.onVelocity(-1, t(0.1)));
		assertNull(d.onVelocity(BOT, t(0.1)));
	}

	@Test
	void secondSoundRestartsBurst() {
		sound(0);
		d.onSound(SoundKind.KNOCKBACK, 5, 6, 7, t(30));
		d.onDamage(BOT, true, ATTACKER, t(30.1));
		d.onHurt(BOT, t(30.2));
		HitStamp s = d.onVelocity(BOT, t(30.3));
		assertEquals(HitStamp.Reason.SPRINT_HIT, s.reason());
		assertEquals(5, s.soundX());
		assertEquals(6, s.soundY());
		assertEquals(7, s.soundZ());
		assertEquals(t(30), s.soundNanos());
	}

	@Test
	void notSeenTimeDoesNotOverflow() {
		d.onDamage(BOT, true, ATTACKER, t(0));
		assertEquals(Stage.NONE, d.stage());
		d.onHurt(BOT, t(0.1));
		assertEquals(Stage.NONE, d.stage());
	}

	@Test
	void clearResetsAllState() {
		sound(0);
		d.onDamage(BOT, true, ATTACKER, t(0.1));
		d.onHurt(BOT, t(0.2));
		d.clear();
		assertEquals(Stage.NONE, d.stage());
		assertEquals(HitStamp.Reason.NOT_A_HIT, d.onVelocity(BOT, t(0.3)).reason());
		assertNull(d.diagnosticForUnmatched(t(0.3)));
	}
}
