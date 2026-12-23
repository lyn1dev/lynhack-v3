package dev.lyn1.mymod.bot.target;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.lyn1.mymod.bot.target.TargetTracker.Change;
import dev.lyn1.mymod.bot.target.TargetTracker.Observation;
import dev.lyn1.mymod.bot.target.TargetTracker.Source;
import dev.lyn1.mymod.bot.target.TargetTracker.Target;

class TargetTrackerTest {
	private static final UUID STEVE = new UUID(0, 57);
	private static final UUID ALEX = new UUID(0, 80);

	private TargetTracker tracker;

	@BeforeEach
	void setUp() {
		tracker = new TargetTracker();
	}

	// ---- choosing a target ----

	@Test
	void startsWithNoTarget() {
		assertNull(tracker.target());
		assertFalse(tracker.isTarget(57, STEVE));
	}

	@Test
	void hurtByWithNoTargetSetsTarget() {
		Change c = tracker.hurtBy(57, STEVE, "Steve", 10);

		assertNotNull(c);
		assertNull(c.before());
		assertEquals("Steve", c.after().name());
		assertEquals(Source.HURT_BOT, c.after().source());
		assertEquals(10, c.after().sinceTick());
		assertEquals("they hurt the bot", c.reason());
		assertTrue(tracker.isTarget(57, STEVE));
	}

	@Test
	void botHitWithNoTargetSetsTarget() {
		Change c = tracker.botHit(57, STEVE, "Steve", 11);

		assertNotNull(c);
		assertNull(c.before());
		assertEquals(Source.BOT_HIT, c.after().source());
		assertEquals("the bot hit them", c.reason());
		assertEquals(c.after(), tracker.target());
	}

	@Test
	void hurtByIsIgnoredWhileTargetSet() {
		tracker.botHit(57, STEVE, "Steve", 1);

		assertNull(tracker.hurtBy(80, ALEX, "Alex", 2));
		assertTrue(tracker.isTarget(57, STEVE));
		assertFalse(tracker.isTarget(80, ALEX));
	}

	@Test
	void hurtByFromTheCurrentTargetIsNull() {
		tracker.hurtBy(57, STEVE, "Steve", 1);

		assertNull(tracker.hurtBy(57, STEVE, "Steve", 2));
		assertEquals(1, tracker.target().sinceTick());
	}

	@Test
	void botHitOnAnotherPlayerSwitchesTarget() {
		tracker.hurtBy(57, STEVE, "Steve", 1);
		Change c = tracker.botHit(80, ALEX, "Alex", 2);

		assertNotNull(c);
		assertEquals("Steve", c.before().name());
		assertEquals("Alex", c.after().name());
		assertEquals(Source.BOT_HIT, c.after().source());
		assertTrue(tracker.isTarget(80, ALEX));
		assertFalse(tracker.isTarget(57, STEVE));
	}

	@Test
	void botHitOnCurrentTargetIsNoOp() {
		tracker.hurtBy(57, STEVE, "Steve", 1);
		Target before = tracker.target();

		assertNull(tracker.botHit(57, STEVE, "Steve", 5));
		assertEquals(before, tracker.target());
		assertEquals(Source.HURT_BOT, tracker.target().source());
	}

	@Test
	void sameIdWithDifferentUuidIsNotTheTarget() {
		tracker.botHit(57, STEVE, "Steve", 1);

		assertFalse(tracker.isTarget(57, ALEX));
		assertFalse(tracker.isTarget(58, STEVE));
		Change c = tracker.botHit(57, ALEX, "Alex", 2);
		assertNotNull(c);
		assertEquals(STEVE, c.before().uuid());
		assertEquals(ALEX, c.after().uuid());
	}

	@Test
	void sameUuidWithDifferentIdSwitchesTarget() {
		tracker.botHit(57, STEVE, "Steve", 1);

		Change c = tracker.botHit(58, STEVE, "Steve", 2);
		assertNotNull(c);
		assertEquals(57, c.before().entityId());
		assertEquals(58, c.after().entityId());
		assertTrue(tracker.isTarget(58, STEVE));
		assertFalse(tracker.isTarget(57, STEVE));
	}

	@Test
	void sanitizeTeleportDistanceClampsAndHandlesNonFinite() {
		assertEquals(TargetTracker.DEFAULT_TELEPORT_DISTANCE, TargetTracker.sanitizeTeleportDistance(Double.NaN));
		assertEquals(TargetTracker.DEFAULT_TELEPORT_DISTANCE, TargetTracker.sanitizeTeleportDistance(Double.POSITIVE_INFINITY));
		assertEquals(TargetTracker.DEFAULT_TELEPORT_DISTANCE, TargetTracker.sanitizeTeleportDistance(Double.NEGATIVE_INFINITY));
		assertEquals(TargetTracker.MIN_TELEPORT_DISTANCE, TargetTracker.sanitizeTeleportDistance(0.0));
		assertEquals(TargetTracker.MIN_TELEPORT_DISTANCE, TargetTracker.sanitizeTeleportDistance(-5.0));
		assertEquals(TargetTracker.MAX_TELEPORT_DISTANCE, TargetTracker.sanitizeTeleportDistance(100.0));
		assertEquals(12.5, TargetTracker.sanitizeTeleportDistance(12.5));
	}

	@Test
	void setIsManual() {
		Change c = tracker.set(57, STEVE, "Steve", 3);

		assertNotNull(c);
		assertEquals(Source.MANUAL, c.after().source());
		assertEquals("set by the bot", c.reason());
		assertTrue(tracker.isTarget(57, STEVE));
	}

	@Test
	void setOnCurrentTargetIsNull() {
		tracker.set(57, STEVE, "Steve", 3);

		assertNull(tracker.set(57, STEVE, "Steve", 4));
		assertEquals(3, tracker.target().sinceTick());
	}

	@Test
	void setSwitchesToAnotherPlayer() {
		tracker.botHit(57, STEVE, "Steve", 1);
		Change c = tracker.set(80, ALEX, "Alex", 2);

		assertNotNull(c);
		assertEquals(Source.MANUAL, c.after().source());
		assertTrue(tracker.isTarget(80, ALEX));
	}

	@Test
	void clearRemovesTarget() {
		tracker.botHit(57, STEVE, "Steve", 1);
		Change c = tracker.clear("the target died");

		assertNotNull(c);
		assertEquals("Steve", c.before().name());
		assertNull(c.after());
		assertEquals("the target died", c.reason());
		assertNull(tracker.target());
	}

	@Test
	void clearWithNoTargetIsNull() {
		assertNull(tracker.clear("anything"));

		tracker.botHit(57, STEVE, "Steve", 1);
		tracker.clear("x");
		assertNull(tracker.clear("again"));
	}

	@Test
	void targetsCanBeSetAgainAfterClear() {
		tracker.botHit(57, STEVE, "Steve", 1);
		tracker.clear("x");

		assertNotNull(tracker.hurtBy(80, ALEX, "Alex", 2));
		assertTrue(tracker.isTarget(80, ALEX));
	}

	// ---- describe ----

	@Test
	void describeSet() {
		assertEquals("set: Steve #57 (they hurt the bot)", tracker.hurtBy(57, STEVE, "Steve", 1).describe());
	}

	@Test
	void describeSwitched() {
		tracker.hurtBy(57, STEVE, "Steve", 1);

		assertEquals("switched: Steve #57 -> Alex #80 (the bot hit them)",
				tracker.botHit(80, ALEX, "Alex", 2).describe());
	}

	@Test
	void describeCleared() {
		tracker.botHit(57, STEVE, "Steve", 1);

		assertEquals("cleared: Steve #57 (the target died)", tracker.clear("the target died").describe());
	}

	// ---- clearReason ----

	private static final double TELEPORT = 10;
	private static final double RENDER = 128;

	/** A tick where nothing is wrong. */
	private static Observation ok() {
		return new Observation(false, false, 0, true, true, false, 0, 5, RENDER, TELEPORT);
	}

	private static Observation withBotChanged(Observation o, boolean v) {
		return new Observation(v, o.botDead(), o.botMoved(), o.targetPresent(), o.targetOnline(), o.targetDead(),
				o.targetMoved(), o.targetDistance(), o.renderDistance(), o.teleportDistance());
	}

	private static Observation withBotDead(Observation o, boolean v) {
		return new Observation(o.botChanged(), v, o.botMoved(), o.targetPresent(), o.targetOnline(), o.targetDead(),
				o.targetMoved(), o.targetDistance(), o.renderDistance(), o.teleportDistance());
	}

	private static Observation withBotMoved(Observation o, double v) {
		return new Observation(o.botChanged(), o.botDead(), v, o.targetPresent(), o.targetOnline(), o.targetDead(),
				o.targetMoved(), o.targetDistance(), o.renderDistance(), o.teleportDistance());
	}

	private static Observation withPresent(Observation o, boolean present, boolean online) {
		return new Observation(o.botChanged(), o.botDead(), o.botMoved(), present, online, o.targetDead(),
				o.targetMoved(), o.targetDistance(), o.renderDistance(), o.teleportDistance());
	}

	private static Observation withTargetDead(Observation o, boolean v) {
		return new Observation(o.botChanged(), o.botDead(), o.botMoved(), o.targetPresent(), o.targetOnline(), v,
				o.targetMoved(), o.targetDistance(), o.renderDistance(), o.teleportDistance());
	}

	private static Observation withTargetMoved(Observation o, double v) {
		return new Observation(o.botChanged(), o.botDead(), o.botMoved(), o.targetPresent(), o.targetOnline(),
				o.targetDead(), v, o.targetDistance(), o.renderDistance(), o.teleportDistance());
	}

	private static Observation withDistance(Observation o, double v) {
		return new Observation(o.botChanged(), o.botDead(), o.botMoved(), o.targetPresent(), o.targetOnline(),
				o.targetDead(), o.targetMoved(), v, o.renderDistance(), o.teleportDistance());
	}

	@Test
	void nothingWrongKeepsTarget() {
		assertNull(TargetTracker.clearReason(ok()));
	}

	@Test
	void botChanged() {
		assertEquals("the bot respawned or changed world", TargetTracker.clearReason(withBotChanged(ok(), true)));
	}

	@Test
	void botDead() {
		assertEquals("the bot died", TargetTracker.clearReason(withBotDead(ok(), true)));
	}

	@Test
	void botTeleported() {
		assertEquals("the bot was teleported (25.0 blocks in one tick)",
				TargetTracker.clearReason(withBotMoved(ok(), 25)));
	}

	@Test
	void targetLeftRenderDistanceWhenStillOnline() {
		assertEquals("the target left the bot's render distance",
				TargetTracker.clearReason(withPresent(ok(), false, true)));
	}

	@Test
	void targetLeftServerWhenOffline() {
		assertEquals("the target left the server", TargetTracker.clearReason(withPresent(ok(), false, false)));
	}

	@Test
	void targetDead() {
		assertEquals("the target died", TargetTracker.clearReason(withTargetDead(ok(), true)));
	}

	@Test
	void targetTeleported() {
		assertEquals("the target was teleported (12.5 blocks in one tick)",
				TargetTracker.clearReason(withTargetMoved(ok(), 12.5)));
	}

	@Test
	void targetBeyondRenderDistance() {
		assertEquals("the target left the bot's render distance (200 blocks away, render distance 128)",
				TargetTracker.clearReason(withDistance(ok(), 200)));
	}

	@Test
	void teleportComparisonsAreStrict() {
		assertNull(TargetTracker.clearReason(withBotMoved(ok(), TELEPORT)));
		assertNotNull(TargetTracker.clearReason(withBotMoved(ok(), Math.nextUp(TELEPORT))));
		assertNull(TargetTracker.clearReason(withTargetMoved(ok(), TELEPORT)));
		assertNotNull(TargetTracker.clearReason(withTargetMoved(ok(), Math.nextUp(TELEPORT))));
	}

	@Test
	void renderDistanceComparisonIsStrict() {
		assertNull(TargetTracker.clearReason(withDistance(ok(), RENDER)));
		assertNotNull(TargetTracker.clearReason(withDistance(ok(), Math.nextUp(RENDER))));
	}

	@Test
	void nanDistanceNeverTriggersRenderDistance() {
		assertNull(TargetTracker.clearReason(withDistance(ok(), Double.NaN)));
	}

	@Test
	void precedenceBotChangedFirst() {
		Observation o = new Observation(true, true, 99, false, false, true, 99, 999, RENDER, TELEPORT);

		assertEquals("the bot respawned or changed world", TargetTracker.clearReason(o));
	}

	@Test
	void precedenceBotDeadBeforeBotTeleport() {
		Observation o = new Observation(false, true, 99, false, false, true, 99, 999, RENDER, TELEPORT);

		assertEquals("the bot died", TargetTracker.clearReason(o));
	}

	@Test
	void precedenceBotTeleportBeforeTargetGone() {
		Observation o = new Observation(false, false, 99, false, false, true, 99, 999, RENDER, TELEPORT);

		assertTrue(TargetTracker.clearReason(o).startsWith("the bot was teleported"));
	}

	@Test
	void precedenceTargetGoneBeforeTargetDead() {
		Observation o = new Observation(false, false, 0, false, false, true, 99, 999, RENDER, TELEPORT);

		assertEquals("the target left the server", TargetTracker.clearReason(o));
	}

	@Test
	void precedenceTargetDeadBeforeTargetTeleport() {
		Observation o = new Observation(false, false, 0, true, true, true, 99, 999, RENDER, TELEPORT);

		assertEquals("the target died", TargetTracker.clearReason(o));
	}

	@Test
	void precedenceTargetTeleportBeforeRenderDistance() {
		Observation o = new Observation(false, false, 0, true, true, false, 99, 999, RENDER, TELEPORT);

		assertTrue(TargetTracker.clearReason(o).startsWith("the target was teleported"));
	}
}
