package dev.lyn1.mymod.bot.jumpreset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SprintPredictorTest {
	private static SprintPredictor.State baseState() {
		return new SprintPredictor.State(
				false, // currentlySprinting
				true,  // forwardKey
				false, // backwardKey
				true,  // sprintKey
				false, // shiftKey
				true,  // prevHadForward
				false, // prevShift
				0,     // sprintTriggerTime
				true,  // onGround
				false, // flying
				true,  // sprintingPossible
				true,  // sprintingPossibleInWater
				false, // slowDueToUsingItem
				false, // passenger
				false, // sleeping
				true,  // canFitCrouching
				true,  // canFitStanding
				false, // visuallyCrawling
				false, // fallFlying
				false, // underWater
				false, // inWater
				false, // swimming
				false, // horizontalCollision
				false  // minorHorizontalCollision
		);
	}

	private static SprintPredictor.State with(SprintPredictor.State s, java.util.function.Function<Builder, Builder> fn) {
		return fn.apply(new Builder(s)).build();
	}

	private static final class Builder {
		boolean currentlySprinting;
		boolean forwardKey;
		boolean backwardKey;
		boolean sprintKey;
		boolean shiftKey;
		boolean prevHadForward;
		boolean prevShift;
		int sprintTriggerTime;
		boolean onGround;
		boolean flying;
		boolean sprintingPossible;
		boolean sprintingPossibleInWater;
		boolean slowDueToUsingItem;
		boolean passenger;
		boolean sleeping;
		boolean canFitCrouching;
		boolean canFitStanding;
		boolean visuallyCrawling;
		boolean fallFlying;
		boolean underWater;
		boolean inWater;
		boolean swimming;
		boolean horizontalCollision;
		boolean minorHorizontalCollision;

		Builder(SprintPredictor.State s) {
			this.currentlySprinting = s.currentlySprinting();
			this.forwardKey = s.forwardKey();
			this.backwardKey = s.backwardKey();
			this.sprintKey = s.sprintKey();
			this.shiftKey = s.shiftKey();
			this.prevHadForward = s.prevHadForward();
			this.prevShift = s.prevShift();
			this.sprintTriggerTime = s.sprintTriggerTime();
			this.onGround = s.onGround();
			this.flying = s.flying();
			this.sprintingPossible = s.sprintingPossible();
			this.sprintingPossibleInWater = s.sprintingPossibleInWater();
			this.slowDueToUsingItem = s.slowDueToUsingItem();
			this.passenger = s.passenger();
			this.sleeping = s.sleeping();
			this.canFitCrouching = s.canFitCrouching();
			this.canFitStanding = s.canFitStanding();
			this.visuallyCrawling = s.visuallyCrawling();
			this.fallFlying = s.fallFlying();
			this.underWater = s.underWater();
			this.inWater = s.inWater();
			this.swimming = s.swimming();
			this.horizontalCollision = s.horizontalCollision();
			this.minorHorizontalCollision = s.minorHorizontalCollision();
		}

		SprintPredictor.State build() {
			return new SprintPredictor.State(currentlySprinting, forwardKey, backwardKey, sprintKey, shiftKey,
					prevHadForward, prevShift, sprintTriggerTime, onGround, flying, sprintingPossible,
					sprintingPossibleInWater, slowDueToUsingItem, passenger, sleeping, canFitCrouching, canFitStanding,
					visuallyCrawling, fallFlying, underWater, inWater, swimming, horizontalCollision,
					minorHorizontalCollision);
		}
	}

	@Test
	void postAttackTradeResumesSprintWithForwardAndSprintKey() {
		SprintPredictor.Result r = SprintPredictor.predict(baseState());
		assertTrue(r.willSprint());
		assertTrue(r.resuming());
	}

	@Test
	void alreadySprintingKeepsSprintingWithoutSprintKey() {
		SprintPredictor.State s = with(baseState(), b -> {
			b.currentlySprinting = true;
			b.sprintKey = false;
			return b;
		});
		SprintPredictor.Result r = SprintPredictor.predict(s);
		assertTrue(r.willSprint());
		assertFalse(r.resuming());
	}

	@Test
	void alreadySprintingStopsWhenWReleasedOrSPressed() {
		SprintPredictor.State releasedW = with(baseState(), b -> {
			b.currentlySprinting = true;
			b.forwardKey = false;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(releasedW));

		SprintPredictor.State pressedS = with(baseState(), b -> {
			b.currentlySprinting = true;
			b.backwardKey = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(pressedS));
	}

	@Test
	void walkingWithoutSprintKeyOrDoubleTapDoesNotSprint() {
		SprintPredictor.State s = with(baseState(), b -> {
			b.sprintKey = false;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(s));
	}

	@Test
	void doubleTapWWindowBehavior() {
		// Active window (5 -> 4) with fresh forward press starts sprinting.
		SprintPredictor.State active = with(baseState(), b -> {
			b.sprintKey = false;
			b.prevHadForward = false;
			b.sprintTriggerTime = 5;
			return b;
		});
		assertEquals(new SprintPredictor.Result(true, true), SprintPredictor.predict(active));

		// Window of 1 decrements to 0 before checking -> does not start sprinting.
		SprintPredictor.State expiring = with(active, b -> {
			b.sprintTriggerTime = 1;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(expiring));

		// Already held forward on previous tick does not consume double-tap window.
		SprintPredictor.State alreadyForward = with(active, b -> {
			b.prevHadForward = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(alreadyForward));

		// Backward key clears trigger window and removes forward impulse.
		SprintPredictor.State backward = with(active, b -> {
			b.backwardKey = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(backward));

		// Previous-tick Shift clears trigger window even underwater where crouching does not block starting.
		SprintPredictor.State prevShiftUnderwater = with(active, b -> {
			b.prevShift = true;
			b.underWater = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(prevShiftUnderwater));
	}

	@Test
	void sneakingCrawlCeilingAndItemUseBehavior() {
		// Previous-tick Shift sets nextCrouching on land, blocking canStartSprinting().
		SprintPredictor.State prevShift = with(baseState(), b -> {
			b.prevShift = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(prevShift));

		// Pressing Shift for the first time on the hit tick does not yet set crouching in LocalPlayer.aiStep().
		SprintPredictor.State freshShift = with(baseState(), b -> {
			b.shiftKey = true;
			b.prevShift = false;
			return b;
		});
		assertEquals(new SprintPredictor.Result(true, true), SprintPredictor.predict(freshShift));

		// Flying, swimming, or riding prevents crouching even when prevShift is true.
		SprintPredictor.State flyingShift = with(prevShift, b -> {
			b.flying = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(true, true), SprintPredictor.predict(flyingShift));

		SprintPredictor.State swimmingShift = with(prevShift, b -> {
			b.swimming = true;
			b.inWater = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(true, true), SprintPredictor.predict(swimmingShift));

		SprintPredictor.State passengerShift = with(prevShift, b -> {
			b.passenger = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(true, true), SprintPredictor.predict(passengerShift));

		// Underwater crouching does not block starting sprint.
		SprintPredictor.State sneakingUnderwater = with(prevShift, b -> {
			b.underWater = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(true, true), SprintPredictor.predict(sneakingUnderwater));

		// Forced crouch under a low ceiling blocks starting sprint on land.
		SprintPredictor.State lowCeiling = with(baseState(), b -> {
			b.canFitStanding = false;
			b.canFitCrouching = true;
			b.sleeping = false;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(lowCeiling));

		// Sleeping ignores !canFitStanding.
		SprintPredictor.State sleepingLowCeiling = with(lowCeiling, b -> {
			b.sleeping = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(true, true), SprintPredictor.predict(sleepingLowCeiling));

		// Visually crawling blocks starting sprint on land.
		SprintPredictor.State crawling = with(baseState(), b -> {
			b.visuallyCrawling = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(crawling));

		// Item use slows and blocks starting sprint.
		SprintPredictor.State usingItem = with(baseState(), b -> {
			b.slowDueToUsingItem = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(usingItem));
	}

	@Test
	void wallCollisionStopsSprintUnlessMinor() {
		SprintPredictor.State wall = with(baseState(), b -> {
			b.horizontalCollision = true;
			b.minorHorizontalCollision = false;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(wall));

		SprintPredictor.State wallAlreadySprinting = with(wall, b -> {
			b.currentlySprinting = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(wallAlreadySprinting));

		SprintPredictor.State minor = with(wall, b -> {
			b.minorHorizontalCollision = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(true, true), SprintPredictor.predict(minor));
	}

	@Test
	void lowHungerOrShallowWaterBlocksSprint() {
		SprintPredictor.State noHunger = with(baseState(), b -> {
			b.sprintingPossible = false;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(noHunger));

		SprintPredictor.State noHungerAlreadySprinting = with(noHunger, b -> {
			b.currentlySprinting = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(noHungerAlreadySprinting));
	}

	@Test
	void fallFlyingBlocksOnLandButNotUnderwater() {
		SprintPredictor.State landGlide = with(baseState(), b -> {
			b.fallFlying = true;
			b.underWater = false;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(landGlide));

		SprintPredictor.State waterGlide = with(landGlide, b -> {
			b.underWater = true;
			return b;
		});
		assertEquals(new SprintPredictor.Result(true, true), SprintPredictor.predict(waterGlide));
	}

	@Test
	void swimmingUsesFullStopSwimSprintingRule() {
		// Mid-water (!onGround) with W and Shift released stops swim-sprinting.
		SprintPredictor.State midWaterNoInput = with(baseState(), b -> {
			b.currentlySprinting = true;
			b.swimming = true;
			b.inWater = true;
			b.onGround = false;
			b.sprintingPossible = false;
			b.sprintingPossibleInWater = true;
			b.forwardKey = false;
			b.shiftKey = false;
			return b;
		});
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(midWaterNoInput));

		// Holding forward, standing on ground, or holding shift keeps swim-sprinting in water.
		assertEquals(new SprintPredictor.Result(true, false), SprintPredictor.predict(with(midWaterNoInput, b -> {
			b.forwardKey = true;
			return b;
		})));
		assertEquals(new SprintPredictor.Result(true, false), SprintPredictor.predict(with(midWaterNoInput, b -> {
			b.onGround = true;
			return b;
		})));
		assertEquals(new SprintPredictor.Result(true, false), SprintPredictor.predict(with(midWaterNoInput, b -> {
			b.shiftKey = true;
			return b;
		})));

		// Leaving water stops swim-sprinting.
		assertEquals(new SprintPredictor.Result(false, false), SprintPredictor.predict(with(midWaterNoInput, b -> {
			b.forwardKey = true;
			b.inWater = false;
			return b;
		})));
	}
}
