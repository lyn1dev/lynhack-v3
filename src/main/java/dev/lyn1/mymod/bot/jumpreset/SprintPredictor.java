package dev.lyn1.mymod.bot.jumpreset;

/**
 * Predicts whether {@code LocalPlayer.aiStep()} will have the player sprinting when {@code jumpFromGround()} runs on
 * the next client tick, mirroring Minecraft 1.21.11's {@code LocalPlayer.aiStep()} sprint block (which executes after
 * {@code KeyboardInput.tick()} and before {@code super.aiStep()} &rarr; {@code jumpFromGround()}).
 * <p>
 * Pure logic so it can be unit-tested without starting Minecraft.
 */
public final class SprintPredictor {
	/**
	 * Snapshot of the player's current sprint state and live key inputs.
	 *
	 * @param currentlySprinting       {@code player.isSprinting()}
	 * @param forwardKey               {@code mc.options.keyUp.isDown()}
	 * @param backwardKey              {@code mc.options.keyDown.isDown()}
	 * @param sprintKey                {@code mc.options.keySprint.isDown()} (true when Sprint is held or Toggle Sprint is active)
	 * @param shiftKey                 {@code mc.options.keyShift.isDown()}
	 * @param prevHadForward           {@code player.input.hasForwardImpulse()} from the previous tick
	 * @param prevShift                {@code player.isShiftKeyDown()} from the previous tick ({@code input.keyPresses.shift()})
	 * @param sprintTriggerTime        {@code LocalPlayer.sprintTriggerTime} (double-tap-W countdown)
	 * @param onGround                 {@code player.onGround()}
	 * @param flying                   {@code player.getAbilities().flying}
	 * @param sprintingPossible        {@code LocalPlayer.isSprintingPossible(player.getAbilities().flying)}
	 * @param sprintingPossibleInWater {@code LocalPlayer.isSprintingPossible(true)}
	 * @param slowDueToUsingItem       {@code LocalPlayer.isSlowDueToUsingItem()}
	 * @param passenger                {@code player.isPassenger()}
	 * @param sleeping                 {@code player.isSleeping()}
	 * @param canFitCrouching          {@code player.canPlayerFitWithinBlocksAndEntitiesWhen(Pose.CROUCHING)}
	 * @param canFitStanding           {@code player.canPlayerFitWithinBlocksAndEntitiesWhen(Pose.STANDING)}
	 * @param visuallyCrawling         {@code player.isVisuallyCrawling()}
	 * @param fallFlying               {@code player.isFallFlying()}
	 * @param underWater               {@code player.isUnderWater()}
	 * @param inWater                  {@code player.isInWater()}
	 * @param swimming                 {@code player.isSwimming()}
	 * @param horizontalCollision      {@code player.horizontalCollision}
	 * @param minorHorizontalCollision {@code player.minorHorizontalCollision}
	 */
	public record State(
			boolean currentlySprinting,
			boolean forwardKey,
			boolean backwardKey,
			boolean sprintKey,
			boolean shiftKey,
			boolean prevHadForward,
			boolean prevShift,
			int sprintTriggerTime,
			boolean onGround,
			boolean flying,
			boolean sprintingPossible,
			boolean sprintingPossibleInWater,
			boolean slowDueToUsingItem,
			boolean passenger,
			boolean sleeping,
			boolean canFitCrouching,
			boolean canFitStanding,
			boolean visuallyCrawling,
			boolean fallFlying,
			boolean underWater,
			boolean inWater,
			boolean swimming,
			boolean horizontalCollision,
			boolean minorHorizontalCollision) {
	}

	/**
	 * @param willSprint true if {@code isSprinting()} will be true when {@code jumpFromGround()} runs on the next tick
	 * @param resuming   true if {@code willSprint} is true while {@code currentlySprinting} was false (e.g. after attacking)
	 */
	public record Result(boolean willSprint, boolean resuming) {
	}

	private SprintPredictor() {
	}

	public static Result predict(State s) {
		int trigger = Math.max(0, s.sprintTriggerTime() - 1);
		boolean nextCrouching = !s.flying()
				&& !s.swimming()
				&& !s.passenger()
				&& s.canFitCrouching()
				&& (s.prevShift() || (!s.sleeping() && !s.canFitStanding()));
		boolean nextMovingSlowly = nextCrouching || s.visuallyCrawling();
		boolean hasForward = s.forwardKey() && !s.backwardKey();

		if (s.prevShift() || (s.slowDueToUsingItem() && !s.passenger()) || s.backwardKey()) {
			trigger = 0;
		}

		boolean sprinting = s.currentlySprinting();
		boolean canStart = !sprinting
				&& hasForward
				&& s.sprintingPossible()
				&& !s.slowDueToUsingItem()
				&& (!s.fallFlying() || s.underWater())
				&& (!nextMovingSlowly || s.underWater());

		if (canStart) {
			if (!s.prevHadForward() && trigger > 0) {
				sprinting = true;
			}

			if (s.sprintKey()) {
				sprinting = true;
			}
		}

		if (sprinting) {
			if (s.swimming()) {
				if (!s.sprintingPossibleInWater() || !s.inWater() || (!hasForward && !s.onGround() && !s.shiftKey())) {
					sprinting = false;
				}
			} else {
				if (!s.sprintingPossible() || !hasForward || (s.horizontalCollision() && !s.minorHorizontalCollision())) {
					sprinting = false;
				}
			}
		}

		return new Result(sprinting, sprinting && !s.currentlySprinting());
	}
}
