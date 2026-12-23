package dev.lyn1.mymod.bot.jumpreset.selftest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.mojang.authlib.GameProfile;
import dev.lyn1.mymod.bot.PvpBot;
import dev.lyn1.mymod.bot.fight.FightController;
import dev.lyn1.mymod.bot.fight.ServerSprintMirror;
import dev.lyn1.mymod.bot.jumpreset.HitStamp;
import dev.lyn1.mymod.bot.jumpreset.JumpPlanner;
import dev.lyn1.mymod.bot.jumpreset.JumpResetAttempt;
import dev.lyn1.mymod.bot.jumpreset.JumpResetController;
import dev.lyn1.mymod.bot.jumpreset.JumpResetLog;
import dev.lyn1.mymod.bot.jumpreset.JumpResetSettings;
import dev.lyn1.mymod.bot.jumpreset.ReachCheck;
import dev.lyn1.mymod.bot.target.BotTarget;
import dev.lyn1.mymod.bot.target.TargetTracker;
import dev.lyn1.mymod.config.BotConfig;
import dev.lyn1.mymod.input.ExternalInput;
import dev.lyn1.mymod.input.GameKeys;
import dev.lyn1.mymod.input.Keys;
import dev.lyn1.mymod.input.PressHandle;
import dev.lyn1.mymod.input.PressOpts;
import dev.lyn1.mymod.mixin.selftest.CreateWorldScreenInvoker;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.RunningOnDifferentThreadException;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Util;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * End-to-end check of the jump reset. Runs only with {@code -Dmymod.jumpreset.selftest=true}
 * ({@code ./gradlew runJumpResetSelfTest}): creates a temporary flat creative world, fakes sprint hits by feeding the
 * four packets of a hit through the real packet handler from a fake network thread, and checks every result. Writes
 * {@code <game dir>/mymod-jumpreset-selftest.txt} and quits.
 */
public final class JumpResetSelfTest {
	public static final boolean ENABLED = Boolean.getBoolean("mymod.jumpreset.selftest");

	private static final Logger LOGGER = LoggerFactory.getLogger("mymod/jumpreset-selftest");
	private static final String WORLD_NAME = "mymod-jumpreset-selftest";
	private static final String OWNER = "jrSelfTest";
	private static final int[] FRAME_RATES = {260, 144, 60, 30, 10};
	private static final int VALID_HITS = 12;
	private static final int NEGATIVE_HITS = 2;
	private static final long TIMEOUT_MS = 8 * 60_000;
	private static final long ATTEMPT_TIMEOUT_MS = 3000;
	private static final double DEFAULT_ATTACKER_DISTANCE = 2.5;

	private static final JumpResetSettings TEST_SETTINGS = new JumpResetSettings(true, 1.0, 1.0, 1, 50, 60, 70, 0, 20,
			3.0, true, 16.0 / 9.0, false, false, 2.85, true, true, true, false, 0.92, 0.20, 1, 35, 80, 120, 0.08, 0.0);
	private static final double[] ERRATIC_WAVE = {0.0, 0.28, 0.56, 0.28, 0.0, -0.28, -0.56, -0.28, 0.0, 0.28, 0.56,
			0.28};

	private enum Kind {
		VALID,
		LATE,
		MIXED,
		NO_SOUND,
		NODAMAGE_SOUND,
		ATTEMPT_ZERO,
		BEHIND,
		NOT_SPRINTING,
		SLOW_VELOCITY,
		DOWN_VELOCITY,
		STUN_SKIPPED,
		STUN_REACHABLE,
		STUN_CHECK_OFF,
		/** Vanilla order wrapped in ClientboundBundlePacket. */
		BUNDLED,
		/** Velocity before sound/damage/hurt inside a ClientboundBundlePacket (with target cleared first). */
		VELOCITY_FIRST_BUNDLED,
		/** Unbundled velocity -> damage -> hurt -> sound. */
		REORDERED_UNBUNDLED,
		/** Entity-attached knockback sound (ClientboundSoundEntityPacket). */
		ENTITY_SOUND,
		/** DamageTypes.GENERIC (ViaVersion-style) with an interleaved damage packet for another entity. */
		GENERIC_DAMAGE_OTHER_ENTITY,
		/** Bot sprint-hits attacker, then 5 ms later attacker crits bot (no knockback sound): must skip. */
		BOT_SPRINT_THEN_CRIT,
		/** Attacker sprint-hits a third entity, then 5 ms later crits bot (no knockback sound): must skip. */
		ATTACKER_HITS_OTHER_THEN_CRIT,
		/** Simulates attacking right before being hit: sprinting is false at arrival while W + Sprint are held. */
		POST_ATTACK_SPRINT_RESUME,
		/** W is released right before the hit arrives while player.isSprinting() is still true: must skip. */
		RELEASED_W_BEFORE_TICK,
		/** Steady straight-on visible approach with predictive timing enabled (0.60 base -> >= 0.85 effective). */
		PREDICTIVE_BEELINE,
		/** Erratic left-to-right A-D strafing in FOV with predictive timing enabled (0.60 base -> <= 0.40 effective). */
		PREDICTIVE_ERRATIC,
		/** Blindside pop-in with base success 0.0 and predictive timing enabled (forces 80..120 ms late presses). */
		PREDICTIVE_SURPRISE_LATE,
		/** Consistent 15-tick cadence boosts peripheral approach success rate. */
		PREDICTIVE_RHYTHM_BOOST,
		/** Deliberate delay after 3 consistent hits crashes success rate to ~8% with 80..120 ms late window. */
		PREDICTIVE_DELAY_BAIT,
		/** Stepping out of reach after 3 consistent hits does NOT false-trigger delay bait. */
		PREDICTIVE_SPACING_NO_DELAY,
		/** 4 consistent hits then a deliberate delay triggers an early bait-jump (5th hit lands in air). */
		PREDICTIVE_BAIT_JUMP,
		/** Hits from the second player while the first one is the target. */
		NOT_TARGET_B,
		/** Hits from the first player while the second one is the target. */
		NOT_TARGET_A
	}

	/** What a case must produce: a SKIPPED attempt with this hitReason, or with a reason starting with the prefix. */
	private record Expect(dev.lyn1.mymod.bot.jumpreset.HitStamp.@Nullable Reason hitReason, @Nullable String reasonPrefix) {
	}

	private record Case(String name, Kind kind, int hits, @Nullable Expect expect, @Nullable JumpResetSettings settings,
			double distance) {
		Case(String name, Kind kind, int hits, @Nullable Expect expect) {
			this(name, kind, hits, expect, null, DEFAULT_ATTACKER_DISTANCE);
		}

		boolean valid() {
			return kind == Kind.VALID;
		}

		/** True when the case's hits make jump presses (on time, late or both). */
		boolean presses() {
			return kind == Kind.VALID || kind == Kind.LATE || kind == Kind.MIXED || kind == Kind.STUN_REACHABLE
					|| kind == Kind.STUN_CHECK_OFF || kind == Kind.BUNDLED || kind == Kind.VELOCITY_FIRST_BUNDLED
					|| kind == Kind.REORDERED_UNBUNDLED || kind == Kind.ENTITY_SOUND
					|| kind == Kind.GENERIC_DAMAGE_OTHER_ENTITY || kind == Kind.POST_ATTACK_SPRINT_RESUME
					|| kind == Kind.PREDICTIVE_BEELINE || kind == Kind.PREDICTIVE_ERRATIC
					|| kind == Kind.PREDICTIVE_SURPRISE_LATE || kind == Kind.PREDICTIVE_RHYTHM_BOOST
					|| kind == Kind.PREDICTIVE_DELAY_BAIT || kind == Kind.PREDICTIVE_SPACING_NO_DELAY
					|| kind == Kind.PREDICTIVE_BAIT_JUMP;
		}

		boolean stun() {
			return kind == Kind.STUN_SKIPPED || kind == Kind.STUN_REACHABLE || kind == Kind.STUN_CHECK_OFF;
		}
	}

	private static @Nullable JumpResetSelfTest instance;

	public static void init() {
		if (!ENABLED) {
			return;
		}

		ExternalInput.setSuppressedForSelfTest(true);
		JumpResetSelfTest test = new JumpResetSelfTest();
		instance = test;
		ClientTickEvents.START_CLIENT_TICK.register(test::onTickStart);
		ClientTickEvents.END_CLIENT_TICK.register(test::onTickEnd);
		JumpResetController.addFinishListener(test::onAttempt);
		BotTarget.addListener(test::onTargetChange);
		LOGGER.info("Jump reset self-test enabled: it will create a temporary world, run, write a report and quit");
	}

	// ---------------------------------------------------------------- state

	private final ArrayDeque<Step> steps = new ArrayDeque<>();
	private @Nullable Step activeStep;
	private String stepName = "start";
	private final long startedMs = Util.getMillis();
	private boolean finished;
	private boolean built;

	private long tick;
	private boolean running;
	private double testYaw;
	private boolean behind;
	private double attackerDistance = DEFAULT_ATTACKER_DISTANCE;
	private double attackerLateral;
	private double extraLateral = 0.8;
	private int predictiveStep;
	private int baitJumpsBefore;
	private long lastHitTick = -1000;
	private long lastFlipTick = -1000;

	private @Nullable RemotePlayer attacker;
	/** The bot switch while the test runs (replaces Caps Lock). */
	private volatile boolean botOn = true;
	/** The second fake player of the targeting checks (snapped beside the first, null when absent). */
	private @Nullable RemotePlayer extra;
	private @Nullable ScheduledExecutorService network;
	private final List<PressHandle> holds = new ArrayList<>();
	private @Nullable CaseRun currentRun;

	private final List<String> failures = new ArrayList<>();
	private final List<String> caseLines = new ArrayList<>();
	private int failureCount;

	// What the targeting checks collect.
	private final List<TargetTracker.Change> targetChanges = new CopyOnWriteArrayList<>();
	/** Attempts that finished while no case was running (the bot-off hits must produce none). */
	private final List<JumpResetAttempt> strayAttempts = new CopyOnWriteArrayList<>();
	private final List<String> targetingResults = new ArrayList<>();
	private int changeMark;
	private int targetingStartFailures;
	private boolean targetingStarted;
	private boolean targetingReported;

	// What the fight-back checks collect.
	private final List<String> fightResults = new ArrayList<>();
	private int fightStartFailures;
	private boolean fightStarted;
	private boolean fightReported;
	private boolean savedFightConfig;
	private boolean savedFightEnabled;
	private boolean savedSprintHitsEnabled;
	private boolean savedCritHitsEnabled;
	private double savedMissChance;
	private double savedMissBand;

	// ---------------------------------------------------------------- ticks

	private void onTickStart(Minecraft mc) {
		if (finished) {
			return;
		}

		tick++;
		LocalPlayer player = mc.player;

		if (!running || player == null || mc.level == null) {
			return;
		}

		player.getAbilities().flying = false;
		player.setYRot((float) testYaw);
		player.setXRot(0f);

		CaseRun run = currentRun;

		if (run != null) {
			if (run.c.kind() == Kind.PREDICTIVE_BEELINE) {
				attackerDistance = 5.0 - Math.min(predictiveStep, 10) * 0.25;
				attackerLateral = 0.0;
				predictiveStep++;
			} else if (run.c.kind() == Kind.PREDICTIVE_ERRATIC) {
				attackerDistance = 2.3;
				attackerLateral = ERRATIC_WAVE[predictiveStep % ERRATIC_WAVE.length];
				predictiveStep++;
			} else if (run.c.kind() == Kind.PREDICTIVE_SPACING_NO_DELAY) {
				long since = tick - lastHitTick;
				attackerDistance = run.sent == 3 && since >= 1 && since <= 22 ? 5.5 : 2.3;
				attackerLateral = 0.0;
			}
		}

		snapFakes(player);
	}

	/** Puts the fake players in front of (or behind) the bot, at the current case's distance and lateral offset. */
	private void snapFakes(LocalPlayer player) {
		RemotePlayer fake = attacker;

		if (fake != null) {
			double rad = Math.toRadians(testYaw);
			double side = behind ? -attackerDistance : attackerDistance;
			double rightX = -Math.cos(rad);
			double rightZ = -Math.sin(rad);
			fake.snapTo(player.getX() + -Math.sin(rad) * side + rightX * attackerLateral, player.getY(),
					player.getZ() + Math.cos(rad) * side + rightZ * attackerLateral,
					(float) (behind ? testYaw : testYaw + 180), 0f);
			fake.setOldPosAndRot();
		}

		RemotePlayer other = extra;

		if (other != null) {
			double rad = Math.toRadians(testYaw);
			double side = DEFAULT_ATTACKER_DISTANCE;
			double off = extraLateral;
			other.snapTo(player.getX() + -Math.sin(rad) * side + Math.cos(rad) * off, player.getY(),
					player.getZ() + Math.cos(rad) * side + Math.sin(rad) * off, (float) (testYaw + 180), 0f);
			other.setOldPosAndRot();
		}
	}

	private void onTickEnd(Minecraft mc) {
		if (finished) {
			return;
		}

		runSteps(mc);
	}

	private void onAttempt(JumpResetAttempt a) {
		CaseRun run = currentRun;

		if (run == null) {
			strayAttempts.add(a);
			return;
		}

		run.received(a);
	}

	private void onTargetChange(TargetTracker.Change change) {
		targetChanges.add(change);
	}

	// ---------------------------------------------------------------- steps

	private interface Step {
		/** Runs once per tick until it returns true. */
		boolean tick(Minecraft mc);
	}

	private void runSteps(Minecraft mc) {
		if (!built) {
			built = true;
			buildSteps();
		}

		if (Util.getMillis() - startedMs > TIMEOUT_MS) {
			fail("TIMEOUT", "the self-test took longer than " + TIMEOUT_MS / 1000 + " s (in step '" + stepName + "')");
			finish(mc);
			return;
		}

		try {
			while (true) {
				if (activeStep == null) {
					activeStep = steps.poll();

					if (activeStep == null) {
						finish(mc);
						return;
					}
				}

				if (!activeStep.tick(mc)) {
					return;
				}

				activeStep = null;
			}
		} catch (Throwable t) {
			LOGGER.error("Jump reset self-test step '{}' failed", stepName, t);
			fail("ERROR", "step '" + stepName + "' threw " + t);
			finish(mc);
		}
	}

	private Step action(String name, Consumer<Minecraft> body) {
		return mc -> {
			stepName = name;
			LOGGER.info("[self-test] {}", name);
			body.accept(mc);
			return true;
		};
	}

	private Step waitTicks(int ticks) {
		int[] left = {ticks};
		return mc -> --left[0] <= 0;
	}

	private Step waitUntil(String what, Predicate<Minecraft> condition, int timeoutTicks) {
		int[] waited = {0};
		return mc -> {
			stepName = "wait: " + what;

			if (condition.test(mc)) {
				return true;
			}

			if (++waited[0] > timeoutTicks) {
				throw new IllegalStateException("timed out waiting for " + what);
			}

			return false;
		};
	}

	private void buildSteps() {
		steps.add(waitUntil("the title screen", mc -> mc.getOverlay() == null && mc.level == null && mc.screen != null, 20 * 180));
		steps.add(waitTicks(20));
		steps.add(action("configure options", this::configureOptions));
		steps.add(action("create world", this::createWorld));
		steps.add(waitUntil("the world to load",
				mc -> mc.level != null && mc.player != null && mc.screen == null && mc.getOverlay() == null, 20 * 180));
		steps.add(waitTicks(60));
		steps.add(action("set up", this::setUp));
		steps.add(action("reach raycast against blocks", this::reachRaycastTest));

		for (int fps : FRAME_RATES) {
			steps.add(action("set " + fps + " fps", mc -> mc.options.framerateLimit().set(fps)));
			steps.add(waitTicks(40));
			steps.add(caseStep(new Case("valid hits at " + fps + " fps", Kind.VALID, VALID_HITS, null)));
		}

		steps.add(action("set 144 fps", mc -> mc.options.framerateLimit().set(144)));
		steps.add(waitTicks(40));
		steps.add(caseStep(new Case("late presses at 144 fps", Kind.LATE, 12, null)));
		steps.add(action("set 10 fps", mc -> mc.options.framerateLimit().set(10)));
		steps.add(waitTicks(40));
		steps.add(caseStep(new Case("late presses at 10 fps", Kind.LATE, 8, null)));
		steps.add(action("set 60 fps", mc -> mc.options.framerateLimit().set(60)));
		steps.add(waitTicks(40));
		steps.add(caseStep(new Case("mixed (50% success) at 60 fps", Kind.MIXED, 12, null)));
		steps.add(action("set 144 fps", mc -> mc.options.framerateLimit().set(144)));
		steps.add(waitTicks(40));
		JumpResetSettings stunOn = TEST_SETTINGS.withStunHits(true, 2.85);
		steps.add(caseStep(new Case("stun hit skipped (attacker 4.0 blocks away)", Kind.STUN_SKIPPED, NEGATIVE_HITS,
				new Expect(null, "stun hit"), stunOn, 4.0)));
		steps.add(caseStep(new Case("reachable hit with the stun check on (attacker 2.5 blocks away)", Kind.STUN_REACHABLE, 6,
				null, stunOn, 2.5)));
		steps.add(caseStep(new Case("stun hit attempted with the check off (attacker 4.0 blocks away)", Kind.STUN_CHECK_OFF, 6,
				null, TEST_SETTINGS, 4.0)));
		steps.add(caseStep(new Case("no knockback sound", Kind.NO_SOUND, NEGATIVE_HITS,
				new Expect(HitStamp.Reason.NO_KNOCKBACK_SOUND, null))));
		steps.add(caseStep(new Case("knockback sound cancelled by the no-damage sound", Kind.NODAMAGE_SOUND, NEGATIVE_HITS,
				new Expect(HitStamp.Reason.NO_KNOCKBACK_SOUND, null))));
		steps.add(caseStep(new Case("attempt chance 0", Kind.ATTEMPT_ZERO, NEGATIVE_HITS, new Expect(null, "attempt roll"))));
		steps.add(caseStep(new Case("attacker behind the player", Kind.BEHIND, NEGATIVE_HITS,
				new Expect(null, "attacker outside the FOV"))));
		steps.add(caseStep(new Case("not sprinting", Kind.NOT_SPRINTING, NEGATIVE_HITS, new Expect(null, "not sprinting"))));
		steps.add(caseStep(new Case("velocity 30 ms after the hurt animation", Kind.SLOW_VELOCITY, NEGATIVE_HITS,
				new Expect(HitStamp.Reason.TOO_SLOW, null))));
		steps.add(caseStep(new Case("downward velocity", Kind.DOWN_VELOCITY, NEGATIVE_HITS,
				new Expect(null, "the knockback did not launch"))));
		steps.add(caseStep(new Case("bundled sprint hits (ClientboundBundlePacket)", Kind.BUNDLED, 4, null)));
		steps.add(action("clear target before velocity-first bundle test", mc -> BotTarget.clear("self-test reset")));
		steps.add(caseStep(new Case("bundled velocity-first sprint hits (V -> S -> D -> H)", Kind.VELOCITY_FIRST_BUNDLED, 4,
				null)));
		steps.add(caseStep(new Case("unbundled reordered sprint hits (V -> D -> H -> S)", Kind.REORDERED_UNBUNDLED, 4,
				null)));
		steps.add(caseStep(new Case("entity-attached knockback sound (ClientboundSoundEntityPacket)", Kind.ENTITY_SOUND, 4,
				null)));
		steps.add(caseStep(new Case("GENERIC damage with interleaved other-entity damage", Kind.GENERIC_DAMAGE_OTHER_ENTITY,
				4, null)));
		steps.add(caseStep(new Case("bot sprint-hit followed 5 ms later by attacker crit", Kind.BOT_SPRINT_THEN_CRIT,
				NEGATIVE_HITS, new Expect(HitStamp.Reason.NO_KNOCKBACK_SOUND, null))));
		steps.add(caseStep(new Case("attacker hits third entity then crits bot 5 ms later",
				Kind.ATTACKER_HITS_OTHER_THEN_CRIT, NEGATIVE_HITS,
				new Expect(HitStamp.Reason.NO_KNOCKBACK_SOUND, null))));
		steps.add(caseStep(new Case("post-attack sprint resume (W + Sprint held, sprinting false at arrival)",
				Kind.POST_ATTACK_SPRINT_RESUME, 4, null)));
		steps.add(caseStep(new Case("W released right before hit while sprinting", Kind.RELEASED_W_BEFORE_TICK,
				NEGATIVE_HITS, new Expect(null, "not sprinting"))));
		JumpResetSettings predictiveMix = TEST_SETTINGS.withChances(1.0, 0.60)
				.withPredictive(true, 0.92, 0.20, 1, 35, 80, 120);
		JumpResetSettings predictiveSurprisedLate = TEST_SETTINGS.withChances(1.0, 0.0)
				.withPredictive(true, 0.92, 0.20, 1, 35, 80, 120);
		steps.add(caseStep(new Case("predictive steady straight-on (beeline)", Kind.PREDICTIVE_BEELINE, 4, null,
				predictiveMix, 5.0)));
		steps.add(caseStep(new Case("predictive erratic A-D strafing in FOV", Kind.PREDICTIVE_ERRATIC, 4, null,
				predictiveMix, 2.3)));
		steps.add(caseStep(new Case("predictive blindside surprise (80..120 ms late)", Kind.PREDICTIVE_SURPRISE_LATE,
				4, null, predictiveSurprisedLate, 2.5)));
		steps.add(caseStep(new Case("predictive rhythm boost (4 hits, 35 deg offset)", Kind.PREDICTIVE_RHYTHM_BOOST,
				4, null, predictiveMix, 2.3)));
		steps.add(caseStep(new Case("predictive delay bait (3 hits then 23-tick hold)", Kind.PREDICTIVE_DELAY_BAIT,
				4, null, predictiveMix, 2.3)));
		steps.add(caseStep(new Case("predictive spacing gap is not a delay bait", Kind.PREDICTIVE_SPACING_NO_DELAY,
				4, null, predictiveMix, 2.3)));
		JumpResetSettings predictiveBaitJump = predictiveMix.withRhythm(0.08, 1.0);
		steps.add(caseStep(new Case("predictive early bait-jump (4 hits then delay)", Kind.PREDICTIVE_BAIT_JUMP,
				5, null, predictiveBaitJump, 2.3)));
		buildTargetingSteps();
		buildFightSteps();
	}

	private Step caseStep(Case c) {
		CaseRun[] run = {null};
		return mc -> {
			if (run[0] == null) {
				stepName = c.name();
				LOGGER.info("[self-test] {}", c.name());
				run[0] = new CaseRun(c);
				currentRun = run[0];
				run[0].begin(mc);
			}

			if (run[0].tick(mc)) {
				currentRun = null;
				return true;
			}

			return false;
		};
	}

	// ---------------------------------------------------------------- setup

	private int savedFps;
	private boolean savedVsync;
	private boolean savedPauseOnLostFocus;
	private boolean savedToggleCrouch;
	private boolean savedToggleSprint;
	private boolean optionsSaved;

	private void configureOptions(Minecraft mc) {
		Options options = mc.options;
		savedFps = options.framerateLimit().get();
		savedVsync = options.enableVsync().get();
		savedPauseOnLostFocus = options.pauseOnLostFocus;
		savedToggleCrouch = options.toggleCrouch().get();
		savedToggleSprint = options.toggleSprint().get();
		optionsSaved = true;
		// The game pauses when its window loses focus; the test must keep ticking.
		options.pauseOnLostFocus = false;
		options.enableVsync().set(false);
		options.framerateLimit().set(260);
		options.toggleCrouch().set(false);
		options.toggleSprint().set(false);
	}

	private void createWorld(Minecraft mc) {
		Path saves = mc.getLevelSource().getBaseDir();

		try (Stream<Path> old = Files.list(saves)) {
			// Only this test's own world: the exact name, or a vanilla duplicate of it ("name (2)").
			Pattern own = Pattern.compile(Pattern.quote(WORLD_NAME) + "( \\(\\d+\\))?");

			for (Path dir : old.filter(p -> own.matcher(p.getFileName().toString()).matches()).toList()) {
				deleteTree(dir);
			}
		} catch (IOException e) {
			LOGGER.warn("Could not delete old self-test worlds", e);
		}

		var previous = mc.screen;
		CreateWorldScreen.openFresh(mc, () -> mc.setScreen(previous));

		if (!(mc.screen instanceof CreateWorldScreen screen)) {
			throw new IllegalStateException("CreateWorldScreen did not open");
		}

		WorldCreationUiState state = screen.getUiState();
		state.setName(WORLD_NAME);
		state.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
		Holder<WorldPreset> flat = state.getSettings().worldgenLoadContext().lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT);
		state.setWorldType(new WorldCreationUiState.WorldTypeEntry(flat));
		state.setSeed("1");
		state.setGenerateStructures(false);
		state.getGameRules().set(GameRules.ADVANCE_TIME, false, null);
		state.getGameRules().set(GameRules.ADVANCE_WEATHER, false, null);
		state.getGameRules().set(GameRules.SPAWN_MOBS, false, null);
		((CreateWorldScreenInvoker) screen).mymod$onCreate();
	}

	private static void deleteTree(Path dir) throws IOException {
		try (Stream<Path> walk = Files.walk(dir)) {
			for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(path);
			}
		}
	}

	private void setUp(Minecraft mc) {
		LocalPlayer player = mc.player;
		player.getAbilities().flying = false;
		testYaw = 0;
		BotConfig cfg = BotConfig.get();
		savedFightEnabled = cfg.fightEnabled;
		savedSprintHitsEnabled = cfg.sprintHitsEnabled;
		savedCritHitsEnabled = cfg.critHitsEnabled;
		savedMissChance = cfg.missChance;
		savedMissBand = cfg.missBand;
		savedFightConfig = true;
		cfg.fightEnabled = false;
		JumpResetController.setOverride(TEST_SETTINGS);
		// The real switch is Caps Lock: check it could be read, then let the test drive it.
		String capsSource = PvpBot.source();
		caseLines.add("bot switch before the test: " + capsSource);

		if (capsSource.contains("not readable")) {
			fail("bot switch", "Caps Lock could not be read: " + capsSource);
		}

		botOn = true;
		PvpBot.setTestSource(() -> botOn);
		network = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread thread = new Thread(r, "JR-fake-network");
			thread.setDaemon(true);
			return thread;
		});
		RemotePlayer fake = new RemotePlayer(mc.level,
				new GameProfile(UUID.nameUUIDFromBytes("JRTestAttacker".getBytes(StandardCharsets.UTF_8)), "JRTestAttacker"));
		fake.snapTo(player.getX(), player.getY(), player.getZ() + attackerDistance, 180f, 0f);
		fake.setOldPosAndRot();
		mc.level.addEntity(fake);
		attacker = fake;
		running = true;
		holdKeys();
	}

	private void holdKeys() {
		if (!holds.isEmpty()) {
			return;
		}

		holds.add(Keys.hold(GameKeys.forward(), PressOpts.owner(OWNER).repeat(false)));
		holds.add(Keys.hold(GameKeys.sprint(), PressOpts.owner(OWNER).repeat(false)));
	}

	private void releaseKeys() {
		for (PressHandle handle : holds) {
			handle.release();
		}

		holds.clear();
	}

	// ---------------------------------------------------------------- one case

	private final class CaseRun {
		final Case c;
		final List<JumpResetAttempt> attempts = new ArrayList<>();
		int sent;
		int lost;
		long lastSendMs;
		long watchUntilTick = -1;
		boolean watching;
		int calmTicks;
		final Map<JumpResetAttempt.Result, Integer> byResult = new EnumMap<>(JumpResetAttempt.Result.class);
		final Map<JumpPlanner.Mode, Integer> byMode = new EnumMap<>(JumpPlanner.Mode.class);
		final List<String> myFailures = new ArrayList<>();

		CaseRun(Case c) {
			this.c = c;
		}

		void begin(Minecraft mc) {
			behind = c.kind() == Kind.BEHIND || c.kind() == Kind.PREDICTIVE_SURPRISE_LATE;
			attackerDistance = c.distance();
			attackerLateral = c.kind() == Kind.PREDICTIVE_RHYTHM_BOOST ? 1.61 : 0.0;
			predictiveStep = 0;

			if (isRhythmKind(c.kind()) || c.kind() == Kind.PREDICTIVE_BEELINE
					|| c.kind() == Kind.PREDICTIVE_ERRATIC || c.kind() == Kind.PREDICTIVE_SURPRISE_LATE) {
				JumpResetController.rhythmTracker().clear();
				baitJumpsBefore = JumpResetController.totalBaitJumps();
			}

			// Move the attacker now: a hit sent before the next tick start would otherwise see the old distance.
			if (mc.player != null) {
				snapFakes(mc.player);
			}

			if (c.settings() != null) {
				JumpResetController.setOverride(c.settings());
			} else if (c.kind() == Kind.ATTEMPT_ZERO) {
				JumpResetController.setOverride(TEST_SETTINGS.withChances(0.0, 1.0));
			} else if (c.kind() == Kind.LATE) {
				JumpResetController.setOverride(TEST_SETTINGS.withChances(1.0, 0.0));
			} else if (c.kind() == Kind.MIXED) {
				JumpResetController.setOverride(TEST_SETTINGS.withChances(1.0, 0.5));
			}

			if (c.kind() == Kind.NOT_SPRINTING) {
				releaseKeys();
			}
		}

		void received(JumpResetAttempt a) {
			if (attempts.size() + lost >= sent) {
				myFailures.add(describe(a, "an attempt that no hit of this case caused"));
				return;
			}

			attempts.add(a);
			byResult.merge(a.result, 1, Integer::sum);

			if (a.mode != null) {
				byMode.merge(a.mode, 1, Integer::sum);
			}

			if (!c.presses()) {
				watchUntilTick = tick + 10;
			}

			if (c.kind() == Kind.RELEASED_W_BEFORE_TICK) {
				holdKeys();
			} else if (c.kind() == Kind.PREDICTIVE_SURPRISE_LATE) {
				JumpResetController.rhythmTracker().clear();
				behind = true;
				attackerDistance = 2.5;
				attackerLateral = 0.0;
			} else if (c.kind() == Kind.PREDICTIVE_BEELINE) {
				JumpResetController.rhythmTracker().clear();
				predictiveStep = 0;
				attackerDistance = 5.0;
				attackerLateral = 0.0;
			} else if (c.kind() == Kind.PREDICTIVE_ERRATIC) {
				JumpResetController.rhythmTracker().clear();
				predictiveStep = 0;
				attackerLateral = 0.0;
			}

			// Turn round so the bot runs back where it came from (skip mid-case flips for continuous rhythm cases).
			if (!isRhythmKind(c.kind())) {
				testYaw += 180;
				lastFlipTick = tick;
			}
		}

		boolean ready(LocalPlayer player) {
			if (c.kind() == Kind.PREDICTIVE_BAIT_JUMP && sent == 4) {
				boolean baited = JumpResetController.totalBaitJumps() > baitJumpsBefore && !player.onGround();
				return JumpResetController.activeAttempt() == null && (baited || tick - lastHitTick >= 35);
			}

			boolean ground = player.onGround();
			boolean state = c.kind() == Kind.NOT_SPRINTING ? calmTicks >= 10 : player.isSprinting();
			boolean predictReady = (c.kind() != Kind.PREDICTIVE_BEELINE && c.kind() != Kind.PREDICTIVE_ERRATIC)
					|| predictiveStep >= 10;
			long minGap = 25;

			if (isRhythmKind(c.kind())) {
				if (sent == 0) {
					minGap = 15;
				} else if ((c.kind() == Kind.PREDICTIVE_DELAY_BAIT || c.kind() == Kind.PREDICTIVE_SPACING_NO_DELAY)
						&& sent == 3) {
					minGap = 23;
				} else {
					minGap = 15;
				}
			}

			return ground && state && predictReady && JumpResetController.activeAttempt() == null
					&& tick - lastHitTick >= minGap && tick - lastFlipTick >= 10;
		}

		boolean tick(Minecraft mc) {
			LocalPlayer player = mc.player;

			if (player == null) {
				throw new IllegalStateException("no player");
			}

			calmTicks = player.onGround() && !player.isSprinting() ? calmTicks + 1 : 0;

			if (watching && !c.presses() && Keys.isHeld(GameKeys.jump())) {
				myFailures.add("the jump key was pressed after a hit that must not be jump-reset (hit " + sent + ")");
				watching = false;
			}

			if (watching && tick > watchUntilTick && watchUntilTick >= 0) {
				watching = false;
			}

			int done = attempts.size() + lost;

			if (sent > done && Util.getMillis() - lastSendMs > ATTEMPT_TIMEOUT_MS) {
				lost++;
				myFailures.add("no attempt finished within 3 s of hit " + sent);
				done++;

				if (c.kind() == Kind.RELEASED_W_BEFORE_TICK) {
					holdKeys();
				} else if (c.kind() == Kind.PREDICTIVE_SURPRISE_LATE) {
					behind = true;
					attackerDistance = 2.5;
					attackerLateral = 0.0;
				} else if (c.kind() == Kind.PREDICTIVE_BEELINE) {
					predictiveStep = 0;
					attackerDistance = 5.0;
					attackerLateral = 0.0;
				} else if (c.kind() == Kind.PREDICTIVE_ERRATIC) {
					predictiveStep = 0;
					attackerLateral = 0.0;
				}
			}

			if (sent == c.hits() && done == sent && !watching) {
				end();
				return true;
			}

			if (sent < c.hits() && done == sent && ready(player)) {
				if (c.kind() == Kind.PREDICTIVE_SURPRISE_LATE) {
					behind = false;
					attackerDistance = 2.0;
					attackerLateral = 0.0;
					snapFakes(player);
				}

				sendHit(mc, c.kind(), c.kind() == Kind.NOT_TARGET_B ? extra : attacker);
				sent++;
				lastSendMs = Util.getMillis();
				lastHitTick = tick;
				watching = !c.presses();
				watchUntilTick = -1;
			}

			return false;
		}

		void end() {
			BotConfig cfg = BotConfig.get();
		savedFightEnabled = cfg.fightEnabled;
		savedSprintHitsEnabled = cfg.sprintHitsEnabled;
		savedCritHitsEnabled = cfg.critHitsEnabled;
		savedMissChance = cfg.missChance;
		savedMissBand = cfg.missBand;
		savedFightConfig = true;
		cfg.fightEnabled = false;
		JumpResetController.setOverride(TEST_SETTINGS);
			behind = false;
			attackerDistance = DEFAULT_ATTACKER_DISTANCE;
			attackerLateral = 0.0;
			predictiveStep = 0;

			if (isRhythmKind(c.kind())) {
				testYaw += 180;
				lastFlipTick = tick;
			}

			if (c.kind() == Kind.NOT_SPRINTING || c.kind() == Kind.RELEASED_W_BEFORE_TICK) {
				holdKeys();
			}

			for (int i = 0; i < attempts.size(); i++) {
				checkAttempt(attempts.get(i), i + 1, myFailures);
			}

			StringBuilder line = new StringBuilder();
			line.append(c.name()).append(": hits sent ").append(sent).append(", attempts ").append(attempts.size());

			if (lost > 0) {
				line.append(" (").append(lost).append(" missing)");
			}

			line.append(", results ").append(byResult).append(", plan modes ").append(byMode);
			caseLines.add(line.toString());

			if (c.presses()) {
				List<JumpResetAttempt> ok = attempts.stream().filter(a -> a.result == JumpResetAttempt.Result.OK).toList();
				caseLines.add("    margin before boundary (ms): " + stats(ok, JumpResetAttempt::marginBeforeBoundaryMs));
				caseLines.add("    applied - velocity packet (ms): " + stats(ok, a -> a.appliedMs - a.velocityMs));
				caseLines.add("    press delivered - press time (ms): " + stats(ok, a -> a.downDeliveredMs - a.downMs));
				List<JumpResetAttempt> late = attempts.stream().filter(a -> a.result == JumpResetAttempt.Result.LATE).toList();

				if (!late.isEmpty()) {
					caseLines.add("    lateness after the boundary (ms): " + stats(late, a -> -a.marginBeforeBoundaryMs()));
				}
			}

			if (c.stun()) {
				caseLines.add("    stun check: results " + byResult + ", reach distance (eye to nearest hitbox point): "
						+ stats(attempts.stream().filter(a -> a.reachChecked).toList(), a -> a.reachDistance));
			}

			if (c.kind() == Kind.PREDICTIVE_BEELINE || c.kind() == Kind.PREDICTIVE_ERRATIC
					|| c.kind() == Kind.PREDICTIVE_SURPRISE_LATE || isRhythmKind(c.kind())) {
				List<JumpResetAttempt> checked = attempts.stream().filter(a -> a.predictChecked).toList();
				caseLines.add("    predict score: " + stats(checked, a -> a.predictability)
						+ ", eff success: " + stats(checked, a -> a.successChance));
			}

			if (c.kind() == Kind.PREDICTIVE_BAIT_JUMP) {
				int delta = JumpResetController.totalBaitJumps() - baitJumpsBefore;
				caseLines.add("    bait-jumps triggered: " + delta);

				if (delta != 1) {
					myFailures.add("expected 1 bait-jump, saw " + delta);
				}
			}

			// The mixed case must really mix (12 hits at 50%: all one kind happens about once in 2000 runs).
			if (c.kind() == Kind.MIXED && (byResult.getOrDefault(JumpResetAttempt.Result.OK, 0) == 0
					|| byResult.getOrDefault(JumpResetAttempt.Result.LATE, 0) == 0)) {
				myFailures.add("the mixed case did not produce both OK and LATE results: " + byResult);
			}

			for (String failure : myFailures) {
				failureCount++;
				failures.add("[" + c.name() + "] " + failure);
			}
		}

		void checkAttempt(JumpResetAttempt a, int hit, List<String> out) {
			List<String> bad = new ArrayList<>();

			if (c.kind() == Kind.PREDICTIVE_BAIT_JUMP && hit == 5) {
				if (a.result != JumpResetAttempt.Result.SKIPPED || !a.reason.startsWith("already in the air")) {
					bad.add("hit 5 result is " + a.result + " (" + a.reason + "), expected SKIPPED 'already in the air'");
				}
			} else if (c.kind() == Kind.LATE || c.kind() == Kind.PREDICTIVE_SURPRISE_LATE
					|| ((c.kind() == Kind.MIXED || c.kind() == Kind.PREDICTIVE_BEELINE
							|| c.kind() == Kind.PREDICTIVE_ERRATIC || isRhythmKind(c.kind())) && a.plannedLate)) {
				checkLate(a, bad);
				checkPredictive(c, a, bad);
				checkRhythm(c, a, hit, attempts, bad);
			} else if (c.presses()) {
				checkValid(a, bad);
				checkStun(c, a, bad);
				checkPredictive(c, a, bad);
				checkRhythm(c, a, hit, attempts, bad);

				if (c.kind() == Kind.POST_ATTACK_SPRINT_RESUME && !a.sprintingResuming) {
					bad.add("sprintingResuming is false, expected true");
				}
			} else {
				Expect expect = c.expect();

				if (a.result != JumpResetAttempt.Result.SKIPPED) {
					bad.add("result is " + a.result + ", expected SKIPPED");
				} else if (expect != null && expect.hitReason() != null && a.hitReason != expect.hitReason()) {
					bad.add("hitReason is " + a.hitReason + ", expected " + expect.hitReason());
				} else if (expect != null && expect.reasonPrefix() != null && !a.reason.startsWith(expect.reasonPrefix())) {
					bad.add("reason '" + a.reason + "' does not start with '" + expect.reasonPrefix() + "'");
				}

				checkStun(c, a, bad);
			}

			for (String check : bad) {
				out.add("hit " + hit + ": " + check + "\n" + describe(a, null));
			}
		}
	}

	private static boolean isRhythmKind(Kind kind) {
		return kind == Kind.PREDICTIVE_RHYTHM_BOOST || kind == Kind.PREDICTIVE_DELAY_BAIT
				|| kind == Kind.PREDICTIVE_SPACING_NO_DELAY || kind == Kind.PREDICTIVE_BAIT_JUMP;
	}

	/** Extra rhythm/delay expectations for Signal #2 self-test cases. */
	private void checkRhythm(Case c, JumpResetAttempt a, int hit, List<JumpResetAttempt> all, List<String> bad) {
		if (!isRhythmKind(c.kind()) || hit != 4) {
			return;
		}

		if (!a.rhythmChecked) {
			bad.add("rhythmChecked is false on hit 4");
			return;
		}

		if (c.kind() == Kind.PREDICTIVE_RHYTHM_BOOST) {
			double hit1Chance = all.get(0).successChance;

			if (!"locked".equals(a.rhythmLabel)) {
				bad.add("rhythmLabel '" + a.rhythmLabel + "', expected 'locked'");
			}

			if (!(a.successChance > hit1Chance + 0.08)) {
				bad.add("hit 4 successChance " + a.successChance + " did not boost > +0.08 over hit 1 " + hit1Chance);
			}
		} else if (c.kind() == Kind.PREDICTIVE_DELAY_BAIT) {
			if (!"delay-bait".equals(a.rhythmLabel)) {
				bad.add("rhythmLabel '" + a.rhythmLabel + "', expected 'delay-bait'");
			}

			if (!(a.rhythmBaitSeverity >= 0.90)) {
				bad.add("rhythmBaitSeverity " + a.rhythmBaitSeverity + " < 0.90");
			}

			if (!(a.successChance <= 0.12)) {
				bad.add("effective successChance " + a.successChance + " > 0.12");
			}

			if (a.lateMinMs < 75 || a.lateMaxMs < 115) {
				bad.add("late window " + a.lateMinMs + ".." + a.lateMaxMs + " ms, expected >=75..>=115");
			}
		} else if (c.kind() == Kind.PREDICTIVE_SPACING_NO_DELAY) {
			if (!(a.rhythmHesitationMs <= 150.0)) {
				bad.add("rhythmHesitationMs " + a.rhythmHesitationMs + " > 150.0 (false delay on spacing gap)");
			}

			if (!(a.rhythmBaitSeverity == 0.0)) {
				bad.add("rhythmBaitSeverity " + a.rhythmBaitSeverity + " != 0.0");
			}

			if (!(a.successChance >= 0.80)) {
				bad.add("effective successChance " + a.successChance + " < 0.80");
			}
		}
	}

	/** Extra predictive-timing expectations for Signal #1 self-test cases. */
	private void checkPredictive(Case c, JumpResetAttempt a, List<String> bad) {
		if (c.kind() != Kind.PREDICTIVE_BEELINE && c.kind() != Kind.PREDICTIVE_ERRATIC
				&& c.kind() != Kind.PREDICTIVE_SURPRISE_LATE) {
			return;
		}

		if (!a.predictChecked || !a.predictiveApplied) {
			bad.add("predictChecked=" + a.predictChecked + " predictiveApplied=" + a.predictiveApplied
					+ ", expected both true");
			return;
		}

		if (c.kind() == Kind.PREDICTIVE_BEELINE) {
			if (!(a.predictability >= 0.85)) {
				bad.add("predictability " + a.predictability + " < 0.85");
			}

			if (!"beeline".equals(a.predictLabel)) {
				bad.add("predictLabel '" + a.predictLabel + "', expected 'beeline'");
			}

			if (!(a.successChance >= 0.82)) {
				bad.add("effective successChance " + a.successChance + " < 0.82");
			}

			if (a.lateMinMs != 1 || a.lateMaxMs > 40) {
				bad.add("effective late window " + a.lateMinMs + ".." + a.lateMaxMs + " ms, expected 1..<=40");
			}
		} else if (c.kind() == Kind.PREDICTIVE_ERRATIC) {
			if (!(a.predictability <= 0.25)) {
				bad.add("predictability " + a.predictability + " > 0.25");
			}

			if (!"erratic".equals(a.predictLabel)) {
				bad.add("predictLabel '" + a.predictLabel + "', expected 'erratic'");
			}

			if (a.predictVisibleTicks < 6) {
				bad.add("predictVisibleTicks " + a.predictVisibleTicks + " < 6");
			}

			if (a.predictReversals < 2) {
				bad.add("predictReversals " + a.predictReversals + " < 2");
			}

			if (!(a.successChance <= 0.40)) {
				bad.add("effective successChance " + a.successChance + " > 0.40");
			}

			if (a.lateMinMs < 45 || a.lateMaxMs < 90) {
				bad.add("effective late window " + a.lateMinMs + ".." + a.lateMaxMs + " ms, expected >=45..>=90");
			}
		} else {
			if (!(a.predictability <= 0.05)) {
				bad.add("predictability " + a.predictability + " > 0.05");
			}

			if (!"surprised".equals(a.predictLabel)) {
				bad.add("predictLabel '" + a.predictLabel + "', expected 'surprised'");
			}

			if (a.lateMinMs != 80 || a.lateMaxMs != 120) {
				bad.add("effective late window " + a.lateMinMs + ".." + a.lateMaxMs + " ms, expected 80..120");
			}
		}
	}

	/** The extra reach-check expectations of the stun cases (the attempt's result is checked elsewhere). */
	private void checkStun(Case c, JumpResetAttempt a, List<String> bad) {
		if (!c.stun()) {
			return;
		}

		if (!a.reachChecked) {
			bad.add("the reach check did not run");
			return;
		}

		if (c.kind() == Kind.STUN_SKIPPED) {
			if (a.reachVerdict != ReachCheck.Verdict.OUT_OF_RANGE) {
				bad.add("reachVerdict is " + a.reachVerdict + ", expected OUT_OF_RANGE");
			}

			if (!a.stunSkipped) {
				bad.add("stunSkipped is false, expected true");
			}

			if (!(Math.abs(a.reach - 2.85) < 1e-9)) {
				bad.add("reach " + a.reach + " is not 2.85");
			}

			if (!(a.reachDistance >= 3.0 && a.reachDistance <= 3.85)) {
				bad.add("reachDistance " + a.reachDistance + " not in [3.0, 3.85]");
			}
		} else if (c.kind() == Kind.STUN_REACHABLE) {
			if (a.reachVerdict != ReachCheck.Verdict.NEAREST_POINT) {
				bad.add("reachVerdict is " + a.reachVerdict + ", expected NEAREST_POINT");
			}

			if (a.stunHit()) {
				bad.add("stunHit() is true, expected false");
			}
		} else {
			if (!a.stunHit()) {
				bad.add("stunHit() is false, expected true (reachVerdict " + a.reachVerdict + ")");
			}

			if (a.stunSkipped) {
				bad.add("stunSkipped is true, expected false with the check off");
			}
		}
	}

	// ---------------------------------------------------------------- reach raycast against real blocks

	private static final double RAY_EPS = 1e-6;

	private void reachRaycastTest(Minecraft mc) {
		LocalPlayer player = mc.player;
		ClientLevel level = mc.level;
		BlockPos p = player.blockPosition().above(20);
		List<BlockPos> used = new ArrayList<>();
		used.add(p);
		used.add(p.offset(0, 1, 2));

		for (int dx = -1; dx <= 1; dx++) {
			for (int dy = -1; dy <= 3; dy++) {
				used.add(p.offset(dx, dy, 2));
			}
		}

		for (BlockPos pos : used) {
			if (!level.getBlockState(pos).isAir()) {
				fail("reach raycast", "test spot not clear: " + pos.toShortString() + " is " + level.getBlockState(pos));
				caseLines.add("reach raycast against blocks: skipped (test spot not clear)");
				return;
			}
		}

		Vec3 eye = new Vec3(p.getX() + 0.5, p.getY() + 1.62, p.getZ() + 0.5);
		List<String> summary = new ArrayList<>();
		int failuresBefore = failureCount;
		Map<BlockPos, BlockState> saved = new java.util.LinkedHashMap<>();

		try {
			// a. No blocks, 2.5 away.
			ReachCheck.Result a = JumpResetController.reachFrom(level, player, eye, rayBox(p, 2.5), 3.0);
			expectRay("a", a, ReachCheck.Verdict.NEAREST_POINT, 2.2, 2.2, 1, summary);

			// b. No blocks, 3.2 away: out of range at 2.85, reachable at 3.0.
			ReachCheck.Result b1 = JumpResetController.reachFrom(level, player, eye, rayBox(p, 3.2), 2.85);
			expectRay("b1", b1, ReachCheck.Verdict.OUT_OF_RANGE, 2.9, Double.NaN, 0, summary);
			ReachCheck.Result b2 = JumpResetController.reachFrom(level, player, eye, rayBox(p, 3.2), 3.0);
			expectRay("b2", b2, ReachCheck.Verdict.NEAREST_POINT, 2.9, Double.NaN, -1, summary);

			// c. One stone in the way of the nearest point: another aim line gets around it.
			setStone(level, p.offset(0, 1, 2), saved);
			ReachCheck.Result c = JumpResetController.reachFrom(level, player, eye, rayBox(p, 2.8), 3.0);
			expectRay("c", c, ReachCheck.Verdict.AROUND_BLOCK, 2.5, Double.NaN, -1, summary);

			if (!(c.aimDistance() > 2.5 && c.aimDistance() < 3.0)) {
				fail("reach raycast", "c: aimDistance " + c.aimDistance() + " not strictly between 2.5 and 3.0");
			}

			if (!(c.raysTried() > 1)) {
				fail("reach raycast", "c: raysTried " + c.raysTried() + " not > 1");
			}

			// d. A wall: every aim line is blocked.
			for (int dx = -1; dx <= 1; dx++) {
				for (int dy = -1; dy <= 3; dy++) {
					setStone(level, p.offset(dx, dy, 2), saved);
				}
			}

			ReachCheck.Result d = JumpResetController.reachFrom(level, player, eye, rayBox(p, 2.8), 3.0);
			expectRay("d", d, ReachCheck.Verdict.BLOCKED, 2.5, Double.NaN, -1, summary);

			if (!Double.isNaN(d.aimDistance())) {
				fail("reach raycast", "d: aimDistance " + d.aimDistance() + " is not NaN");
			}
		} finally {
			for (Map.Entry<BlockPos, BlockState> entry : saved.entrySet()) {
				level.setBlock(entry.getKey(), entry.getValue(), 3);
			}
		}

		caseLines.add("reach raycast against blocks: " + (failureCount == failuresBefore ? "ok" : "FAILED") + " - "
				+ String.join("; ", summary));
	}

	private static AABB rayBox(BlockPos p, double d) {
		return new AABB(p.getX() + 0.2, p.getY(), p.getZ() + 0.5 + d - 0.3, p.getX() + 0.8, p.getY() + 1.8,
				p.getZ() + 0.5 + d + 0.3);
	}

	private static void setStone(ClientLevel level, BlockPos pos, Map<BlockPos, BlockState> saved) {
		saved.putIfAbsent(pos.immutable(), level.getBlockState(pos));
		level.setBlock(pos, Blocks.STONE.defaultBlockState(), 3);
	}

	/** Checks a result's verdict and distance; aimDistance and raysTried are checked when given (NaN skips aim, -1 skips rays). */
	private void expectRay(String name, ReachCheck.Result r, ReachCheck.Verdict verdict, double distance, double aim,
			int rays, List<String> summary) {
		summary.add(name + " " + r.verdict() + " d=" + String.format(Locale.ROOT, "%.3f", r.distance()) + " aim="
				+ String.format(Locale.ROOT, "%.3f", r.aimDistance()) + " rays=" + r.raysTried());

		if (r.verdict() != verdict) {
			fail("reach raycast", name + ": verdict " + r.verdict() + ", expected " + verdict);
		}

		if (!(Math.abs(r.distance() - distance) < RAY_EPS)) {
			fail("reach raycast", name + ": distance " + r.distance() + ", expected " + distance);
		}

		if (!Double.isNaN(aim) && !(Math.abs(r.aimDistance() - aim) < RAY_EPS)) {
			fail("reach raycast", name + ": aimDistance " + r.aimDistance() + ", expected " + aim);
		}

		if (rays >= 0 && r.raysTried() != rays) {
			fail("reach raycast", name + ": raysTried " + r.raysTried() + ", expected " + rays);
		}
	}

	private void checkLate(JumpResetAttempt a, List<String> bad) {
		if (a.result != JumpResetAttempt.Result.LATE) {
			bad.add("result is " + a.result + " (" + a.reason + "), expected LATE");
			return;
		}

		if (a.mode != JumpPlanner.Mode.LATE) {
			bad.add("mode is " + a.mode + ", expected LATE");
		}

		if (a.inputJumpAtTarget || a.keyJumpDownAtTarget) {
			bad.add("the target tick saw the jump key (input.jump " + a.inputJumpAtTarget + ", keyJump " + a.keyJumpDownAtTarget + ")");
		}

		if (a.jumpTick != -1) {
			bad.add("jumpTick " + a.jumpTick + ", expected no jump at all");
		}

		if (a.targetTick != a.tickAtApply + 1) {
			bad.add("targetTick " + a.targetTick + " != tickAtApply + 1 (" + (a.tickAtApply + 1) + ")");
		}

		long floorB = (long) Math.floor(a.boundaryMs);

		if (a.pressAtMs < floorB + a.lateMinMs || a.pressAtMs > floorB + a.lateMaxMs) {
			bad.add("pressAtMs " + a.pressAtMs + " not in [floor(boundary)+lateMinMs, floor(boundary)+lateMaxMs] = ["
					+ (floorB + a.lateMinMs) + ", " + (floorB + a.lateMaxMs) + "]");
		}

		if (a.downMs != a.pressAtMs) {
			bad.add("downMs " + a.downMs + " != pressAtMs " + a.pressAtMs);
		}

		if (a.downForced) {
			bad.add("the late press was forced into a tick");
		}

		double lateness = a.downMs - a.boundaryMs;
		long minDownTick = a.targetTick + Math.max(1L, (long) Math.ceil((lateness - 1e-3) / a.msPerTick));
		long maxDownTick = a.targetTick + Math.max(1L, (long) Math.ceil((lateness + 1e-3) / a.msPerTick));

		if (a.downTick < minDownTick || a.downTick > maxDownTick) {
			bad.add("downTick " + a.downTick + " not in [" + minDownTick + ", " + maxDownTick + "] for lateness "
					+ lateness + " ms");
		}

		if (!(lateness > a.lateMinMs - 1 && lateness <= a.lateMaxMs)) {
			bad.add("press is " + lateness + " ms after the boundary, expected " + (a.lateMinMs - 1) + " < x <= "
					+ a.lateMaxMs);
		}

		if (a.holdMs < 60 || a.holdMs > 70) {
			bad.add("holdMs " + a.holdMs + " not in [60, 70]");
		}

		if (a.upMs - a.downMs != a.holdMs) {
			bad.add("upMs - downMs = " + (a.upMs - a.downMs) + " != holdMs " + a.holdMs);
		}

		if (!(a.upTick > a.downTick)) {
			bad.add("upTick " + a.upTick + " is not after downTick " + a.downTick);
		}
	}

	private void checkValid(JumpResetAttempt a, List<String> bad) {
		if (a.result != JumpResetAttempt.Result.OK) {
			bad.add("result is " + a.result + " (" + a.reason + "), expected OK");
			return;
		}

		if (a.jumpTick != a.targetTick) {
			bad.add("jumpTick " + a.jumpTick + " != targetTick " + a.targetTick);
		}

		if (a.targetTick != a.tickAtApply + 1) {
			bad.add("targetTick " + a.targetTick + " != tickAtApply + 1 (" + (a.tickAtApply + 1) + ")");
		}

		if (!(Math.abs(a.jumpVyBefore - 0.4) < 1e-3)) {
			bad.add("jumpVyBefore " + a.jumpVyBefore + " is not 0.4");
		}

		if (!(Math.abs(a.jumpVyAfter - 0.42) < 1e-3)) {
			bad.add("jumpVyAfter " + a.jumpVyAfter + " is not 0.42");
		}

		if (!(Math.abs(a.jumpBoost - 0.2) < 0.01)) {
			bad.add("jumpBoost " + a.jumpBoost + " is not 0.2");
		}

		if (!a.jumpSprinting) {
			bad.add("not sprinting when the jump ran");
		}

		if (a.downTick != a.targetTick) {
			bad.add("downTick " + a.downTick + " != targetTick " + a.targetTick);
		}

		if (!a.downForced) {
			if (a.downMs != a.pressAtMs) {
				bad.add("downMs " + a.downMs + " != pressAtMs " + a.pressAtMs);
			}

			if (!(a.downMs <= a.boundaryMs + 1e-3)) {
				bad.add("downMs " + a.downMs + " is after the boundary " + a.boundaryMs);
			}
		} else if (!(a.mode == JumpPlanner.Mode.ASAP || a.pressAtMs > a.boundaryMs)) {
			bad.add("press was forced but mode is " + a.mode + " and pressAtMs " + a.pressAtMs + " <= boundary " + a.boundaryMs);
		}

		if (a.holdMs < 60 || a.holdMs > 70) {
			bad.add("holdMs " + a.holdMs + " not in [60, 70]");
		}

		if (a.upMs - a.downMs != a.holdMs) {
			bad.add("upMs - downMs = " + (a.upMs - a.downMs) + " != holdMs " + a.holdMs);
		}

		if (!(a.upTick > a.targetTick)) {
			bad.add("upTick " + a.upTick + " is not after targetTick " + a.targetTick);
		}

		if (!(a.velocityMs <= a.appliedMs)) {
			bad.add("velocityMs " + a.velocityMs + " is after appliedMs " + a.appliedMs);
		}

		if (!(a.downDeliveredMs <= a.jumpMs)) {
			bad.add("downDeliveredMs " + a.downDeliveredMs + " is after jumpMs " + a.jumpMs);
		}
	}

	// ---------------------------------------------------------------- sending a hit

	private void sendHit(Minecraft mc, Kind kind, @Nullable RemotePlayer from) {
		LocalPlayer player = mc.player;
		RemotePlayer fake = from;
		ClientPacketListener listener = mc.getConnection();

		if (fake == null || listener == null || network == null) {
			throw new IllegalStateException("the test is not set up");
		}

		int botId = player.getId();
		int attackerId = fake.getId();
		Vec3 ap = fake.position();
		Vec3 away = player.position().subtract(ap);
		double len = Math.hypot(away.x, away.z);
		Vec3 dir = len > 1e-6 ? new Vec3(away.x / len, 0, away.z / len) : new Vec3(0, 0, 1);
		double vy = kind == Kind.DOWN_VELOCITY ? -0.1 : 0.4;

		Holder<SoundEvent> kbHolder = BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.PLAYER_ATTACK_KNOCKBACK);
		Holder<SoundEvent> noDamageHolder = BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.PLAYER_ATTACK_NODAMAGE);
		Holder<DamageType> attackHolder = mc.level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE)
				.getOrThrow(DamageTypes.PLAYER_ATTACK);
		Holder<DamageType> genericHolder = mc.level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE)
				.getOrThrow(DamageTypes.GENERIC);

		ClientboundSoundPacket soundPkt = new ClientboundSoundPacket(kbHolder, SoundSource.PLAYERS, ap.x, ap.y, ap.z, 1f, 1f,
				0L);
		ClientboundDamageEventPacket dmgPkt = new ClientboundDamageEventPacket(botId,
				kind == Kind.GENERIC_DAMAGE_OTHER_ENTITY ? genericHolder : attackHolder, attackerId, attackerId,
				Optional.empty());
		ClientboundHurtAnimationPacket hurtPkt = new ClientboundHurtAnimationPacket(botId, 0f);
		ClientboundSetEntityMotionPacket velPkt = new ClientboundSetEntityMotionPacket(botId,
				new Vec3(dir.x * 0.7, vy, dir.z * 0.7));

		List<Runnable> actions = new ArrayList<>();

		if (kind == Kind.BUNDLED) {
			List<Packet<? super ClientGamePacketListener>> sub = List.of(soundPkt, dmgPkt, hurtPkt, velPkt);
			actions.add(handler(new ClientboundBundlePacket(sub), listener));
		} else if (kind == Kind.VELOCITY_FIRST_BUNDLED) {
			List<Packet<? super ClientGamePacketListener>> sub = List.of(velPkt, soundPkt, dmgPkt, hurtPkt);
			actions.add(handler(new ClientboundBundlePacket(sub), listener));
		} else if (kind == Kind.REORDERED_UNBUNDLED) {
			actions.add(handler(velPkt, listener));
			actions.add(handler(dmgPkt, listener));
			actions.add(handler(hurtPkt, listener));
			actions.add(handler(soundPkt, listener));
		} else if (kind == Kind.ENTITY_SOUND) {
			actions.add(handler(new ClientboundSoundEntityPacket(kbHolder, SoundSource.PLAYERS, fake, 1f, 1f, 0L), listener));
			actions.add(handler(dmgPkt, listener));
			actions.add(handler(hurtPkt, listener));
			actions.add(handler(velPkt, listener));
		} else if (kind == Kind.GENERIC_DAMAGE_OTHER_ENTITY) {
			// Interleave another entity's damage packet between the knockback sound and the bot's damage packet.
			actions.add(handler(soundPkt, listener));
			actions.add(handler(new ClientboundDamageEventPacket(attackerId, attackHolder, botId, botId, Optional.empty()),
					listener));
			actions.add(handler(dmgPkt, listener));
			actions.add(handler(hurtPkt, listener));
			actions.add(handler(velPkt, listener));
		} else if (kind == Kind.BOT_SPRINT_THEN_CRIT) {
			// Bot sprint-hits the attacker (sound at bot's position + damage on attacker caused by bot), then 5 ms later
			// the attacker crits the bot (no knockback sound). Must not reuse the bot's own sound.
			Vec3 bp = player.position();
			actions.add(handler(new ClientboundSoundPacket(kbHolder, SoundSource.PLAYERS, bp.x, bp.y, bp.z, 1f, 1f, 0L),
					listener));
			actions.add(handler(new ClientboundDamageEventPacket(attackerId, attackHolder, botId, botId, Optional.empty()),
					listener));
			actions.add(() -> {
				try {
					Thread.sleep(5);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			});
			actions.add(handler(dmgPkt, listener));
			actions.add(handler(hurtPkt, listener));
			actions.add(handler(velPkt, listener));
		} else if (kind == Kind.ATTACKER_HITS_OTHER_THEN_CRIT) {
			// Attacker sprint-hits a third entity (#999999), then 5 ms later crits the bot (no knockback sound).
			actions.add(handler(soundPkt, listener));
			actions.add(handler(new ClientboundDamageEventPacket(999_999, attackHolder, attackerId, attackerId,
					Optional.empty()), listener));
			actions.add(() -> {
				try {
					Thread.sleep(5);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			});
			actions.add(handler(dmgPkt, listener));
			actions.add(handler(hurtPkt, listener));
			actions.add(handler(velPkt, listener));
		} else {
			if (kind != Kind.NO_SOUND) {
				actions.add(handler(soundPkt, listener));
			}

			if (kind == Kind.NODAMAGE_SOUND) {
				actions.add(handler(new ClientboundSoundPacket(noDamageHolder, SoundSource.PLAYERS, ap.x, ap.y, ap.z, 1f, 1f,
						0L), listener));
			}

			actions.add(handler(dmgPkt, listener));
			actions.add(handler(hurtPkt, listener));

			if (kind == Kind.SLOW_VELOCITY) {
				actions.add(() -> {
					try {
						Thread.sleep(30);
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					}
				});
			}

			actions.add(handler(velPkt, listener));
		}

		if (kind == Kind.POST_ATTACK_SPRINT_RESUME || kind == Kind.RELEASED_W_BEFORE_TICK
				|| kind == Kind.PREDICTIVE_BEELINE || kind == Kind.PREDICTIVE_ERRATIC
				|| kind == Kind.PREDICTIVE_SURPRISE_LATE || isRhythmKind(kind)) {
			if (kind == Kind.POST_ATTACK_SPRINT_RESUME) {
				player.setSprinting(false);
			} else if (kind == Kind.RELEASED_W_BEFORE_TICK) {
				releaseKeys();
				mc.options.keyUp.setDown(false);
			}

			// Submit synchronously on the fake network thread so all 4 packets are queued before END_CLIENT_TICK returns,
			// guaranteeing the next frame processes velPkt before the next tick's LocalPlayer.aiStep().
			try {
				network.submit(() -> {
					for (Runnable action : actions) {
						action.run();
					}
				}).get(500, TimeUnit.MILLISECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				fail("sendHit", "interrupted waiting for fake network thread in " + kind);
			} catch (Exception e) {
				LOGGER.error("Fake network thread failed in {}", kind, e);
				fail("sendHit", "fake network thread failed in " + kind + ": " + e);
			}

			return;
		}

		long delayMs = ThreadLocalRandom.current().nextLong(0, 61);
		network.schedule(() -> {
			for (Runnable action : actions) {
				action.run();
			}
		}, delayMs, TimeUnit.MILLISECONDS);
	}

	/** Runs the real network-thread path: the handler's hooks run, then the game queues the packet and throws. */
	private static <T extends Packet<ClientGamePacketListener>> Runnable handler(T packet, ClientPacketListener listener) {
		return () -> {
			try {
				packet.handle(listener);
			} catch (RunningOnDifferentThreadException expected) {
				// The packet is queued for the game thread.
			} catch (Throwable t) {
				LOGGER.error("Fake network thread failed", t);
			}
		};
	}

	// ---------------------------------------------------------------- targeting and the on/off switch

	private static final String NOT_TARGET = "not the target";

	private void buildTargetingSteps() {
		steps.add(action("targeting: start", mc -> {
			targetingStarted = true;
			targetingStartFailures = failureCount;
			changeMark = targetChanges.size();
			strayAttempts.clear();
		}));

		// 0. The target left over from the earlier cases.
		steps.add(expectWithin("0 left over: attacker A, HURT_BOT", 0,
				mc -> targetIs(attacker, TargetTracker.Source.HURT_BOT), JumpResetSelfTest::targetText));

		// 1. Hits from a second player are skipped.
		steps.add(action("targeting: add the second player", this::addExtra));
		steps.add(waitTicks(3));
		addTargetingCase("1 hits from B skipped, target stays A",
				new Case("targeting: hits from a player who is not the target (B)", Kind.NOT_TARGET_B, NEGATIVE_HITS,
						new Expect(null, NOT_TARGET)),
				mc -> targetIs(attacker, TargetTracker.Source.HURT_BOT));

		// 2. The bot attacks B: the target switches.
		steps.add(action("targeting: the bot attacks B", mc -> {
			changeMark = targetChanges.size();
			mc.gameMode.attack(mc.player, extra);
		}));
		steps.add(expectWithin("2a attack on B makes B the target (BOT_HIT)", 3,
				mc -> targetIs(extra, TargetTracker.Source.BOT_HIT), JumpResetSelfTest::targetText));
		steps.add(expectWithin("2b the switch is reported", 0,
				mc -> changeSince(c -> c.before() != null && c.after() != null && c.describe().startsWith("switched: ")),
				this::changesText));
		steps.add(waitTicks(20));
		steps.add(settle("sprinting on the ground again", 100, JumpResetSelfTest::sprintingOnGround));

		// 3. Hits from the old target are skipped.
		addTargetingCase("3 hits from A skipped, target stays B",
				new Case("targeting: hits from a player who is not the target (A)", Kind.NOT_TARGET_A, NEGATIVE_HITS,
						new Expect(null, NOT_TARGET)),
				mc -> targetIs(extra, TargetTracker.Source.BOT_HIT));

		// 4. The target dies.
		steps.add(action("targeting: B dies", mc -> {
			changeMark = targetChanges.size();
			extra.setHealth(0f);
		}));
		steps.add(expectWithin("4 dead target clears", 3,
				mc -> BotTarget.info() == null && changeSince(c -> c.after() == null && c.reason().equals("the target died")),
				this::changesText));
		steps.add(action("targeting: B is alive again", mc -> extra.setHealth(20f)));

		// 5. No target: a hit from A sets it and is jump-reset.
		addTargetingCase("5 hits from A with no target set A (HURT_BOT)",
				new Case("targeting: hits from A with no target", Kind.VALID, 6, null),
				mc -> targetIs(attacker, TargetTracker.Source.HURT_BOT));

		// 6. The target is teleported.
		steps.add(action("targeting: teleport A", mc -> {
			changeMark = targetChanges.size();
			RemotePlayer a = attacker;
			ClientboundEntityPositionSyncPacket packet = new ClientboundEntityPositionSyncPacket(a.getId(),
					new PositionMoveRotation(a.position().add(30, 0, 0), Vec3.ZERO, a.getYRot(), a.getXRot()), false);
			packet.handle(mc.getConnection());
		}));
		steps.add(expectWithin("6 teleported target clears", 3,
				mc -> BotTarget.info() == null
						&& changeSince(c -> c.after() == null && c.reason().startsWith("the target was teleported")),
				this::changesText));

		// 7. The target leaves the server (its entity is removed).
		steps.add(action("targeting: the bot attacks B again", mc -> {
			changeMark = targetChanges.size();
			mc.gameMode.attack(mc.player, extra);
		}));
		steps.add(expectWithin("7a attack on B makes B the target (BOT_HIT)", 3,
				mc -> targetIs(extra, TargetTracker.Source.BOT_HIT), JumpResetSelfTest::targetText));
		steps.add(action("targeting: remove B", mc -> {
			changeMark = targetChanges.size();
			RemotePlayer gone = extra;
			extra = null;
			mc.level.removeEntity(gone.getId(), Entity.RemovalReason.DISCARDED);
		}));
		steps.add(expectWithin("7b removed target clears", 3,
				mc -> BotTarget.info() == null
						&& changeSince(c -> c.after() == null && c.reason().equals("the target left the server")),
				this::changesText));

		// 8. The bot switch.
		addTargetingCase("8a bot on: a hit from A sets A",
				new Case("targeting: one hit from A before turning the bot off", Kind.VALID, 1, null),
				mc -> targetIs(attacker, TargetTracker.Source.HURT_BOT));
		steps.add(action("targeting: turn the bot off", mc -> {
			changeMark = targetChanges.size();
			strayAttempts.clear();
			botOn = false;
		}));
		steps.add(expectWithin("8b turning off clears the target", 3,
				mc -> BotTarget.info() == null
						&& changeSince(c -> c.after() == null && c.reason().equals("the bot was turned off")),
				this::changesText));
		steps.add(settle("ready for the hits while off", 200, mc -> sprintingOnGround(mc) && tick - lastHitTick >= 25));
		steps.add(action("targeting: hit 1 while the bot is off", mc -> {
			sendHit(mc, Kind.VALID, attacker);
			lastHitTick = tick;
		}));
		steps.add(waitTicks(30));
		steps.add(action("targeting: hit 2 while the bot is off", mc -> {
			sendHit(mc, Kind.VALID, attacker);
			lastHitTick = tick;
		}));
		steps.add(waitTicks(40));
		steps.add(expectWithin("8c bot off: no attempt, no target", 0,
				mc -> strayAttempts.isEmpty() && BotTarget.info() == null,
				() -> strayAttempts.size() + " attempts arrived while off"
						+ (strayAttempts.isEmpty() ? "" : " (first: " + describe(strayAttempts.get(0), null) + ")") + "; "
						+ targetText()));
		steps.add(action("targeting: turn the bot on", mc -> {
			botOn = true;
			BotConfig cfg = BotConfig.get();
		savedFightEnabled = cfg.fightEnabled;
		savedSprintHitsEnabled = cfg.sprintHitsEnabled;
		savedCritHitsEnabled = cfg.critHitsEnabled;
		savedMissChance = cfg.missChance;
		savedMissBand = cfg.missBand;
		savedFightConfig = true;
		cfg.fightEnabled = false;
		JumpResetController.setOverride(TEST_SETTINGS);
		}));
		steps.add(expectWithin("8c2 the bot is on again", 3, mc -> PvpBot.enabled(), JumpResetSelfTest::targetText));
		addTargetingCase("8d bot on again: a hit from A sets A",
				new Case("targeting: one hit from A after turning the bot on", Kind.VALID, 1, null),
				mc -> PvpBot.enabled() && targetIs(attacker, TargetTracker.Source.HURT_BOT));

		// 9. The bot is teleported.
		steps.add(action("targeting: teleport the bot 20 blocks", mc -> {
			changeMark = targetChanges.size();
			LocalPlayer p = mc.player;
			p.setPos(p.getX() + 20, p.getY(), p.getZ());
		}));
		steps.add(expectWithin("9 teleported bot clears the target", 3,
				mc -> BotTarget.info() == null
						&& changeSince(c -> c.after() == null && c.reason().startsWith("the bot was teleported")),
				this::changesText));
		steps.add(waitTicks(5));
		steps.add(action("targeting: report", mc -> {
			targetingReported = true;
			boolean ok = failureCount == targetingStartFailures;
			caseLines.add("targeting: " + (ok ? "ok" : "FAILED") + " - " + String.join("; ", targetingResults));
		}));
	}

	// ---------------------------------------------------------------- fight-back checks

	private void buildFightSteps() {
		int[] clicksBefore = {0};
		int[] attacksBefore = {0};
		float[] minCharge = {1.0F};
		int[] waited = {0};
		boolean[] sawAttack = {false};

		steps.add(action("fight: start", mc -> {
			fightStarted = true;
			fightStartFailures = failureCount;
			BotConfig cfg = BotConfig.get();
			cfg.fightEnabled = true;
			cfg.sprintHitsEnabled = true;
			cfg.critHitsEnabled = true;
			cfg.missChance = savedMissChance;
			cfg.missBand = savedMissBand;
			botOn = true;
			behind = false;
			attackerDistance = DEFAULT_ATTACKER_DISTANCE;
			attackerLateral = 0.0;
			extraLateral = 0.8;
			releaseKeys();
			BotTarget.clear("self-test fight start");
			if (mc.player != null) {
				snapFakes(mc.player);
			}
		}));

		// F1: crit pickup (no target, not sprinting, jump -> CRIT, target becomes A)
		steps.add(action("fight F1: prepare", mc -> {
			BotTarget.clear("self-test F1");
			releaseKeys();
			behind = false;
			attackerDistance = 2.5;
			attackerLateral = 0.0;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
		}));
		steps.add(waitUntil("F1 ground, not sprinting, full charge",
				mc -> mc.player != null && mc.player.onGround() && !mc.player.isSprinting()
						&& !ServerSprintMirror.serverSprinting(mc.player)
						&& mc.player.getAttackStrengthScale(0.5F) > 0.9F,
				20 * 10));
		steps.add(action("fight F1: jump", mc -> {
			attacksBefore[0] = FightController.attacks();
			waited[0] = 0;
			pressJump();
		}));
		steps.add(fightCheck("F1 crit pickup", mc -> {
			if (FightController.attacks() > attacksBefore[0]) {
				String line = FightController.lastAttackLine();
				boolean isCrit = line != null && line.contains("CRIT");
				boolean targetIsA = BotTarget.target() == attacker;
				if (isCrit && targetIsA) {
					return Boolean.TRUE;
				}
				fightResults.add("F1 crit pickup FAILED");
				fail("fight", "F1 crit pickup: got line='" + line + "', target=" + targetText());
				return Boolean.TRUE;
			}
			if (++waited[0] > 35) {
				fightResults.add("F1 crit pickup FAILED");
				fail("fight", "F1 crit pickup: no attack within 35 ticks (clicks=" + FightController.clicks()
						+ ", last=" + FightController.lastAttackLine() + ")");
				return Boolean.TRUE;
			}
			return Boolean.FALSE;
		}));

		// F6: first hit, no sprint hit mid-air: sprint-jump at A with no target; A comes into reach while the bot is
		// rising (server sprinting, full charge). No attack until the bot lands, then a first-hit SPRINT HIT.
		steps.add(waitUntil("F6 land on ground", mc -> mc.player != null && mc.player.onGround(), 20 * 5));
		steps.add(action("fight F6: prepare sprint", mc -> {
			BotTarget.clear("self-test F6");
			behind = false;
			attackerDistance = 6.0;
			attackerLateral = 0.0;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
			holdKeys();
		}));
		steps.add(waitUntil("F6 sprinting on ground with full charge",
				mc -> mc.player != null && mc.player.onGround() && ServerSprintMirror.serverSprinting(mc.player)
						&& mc.player.getAttackStrengthScale(0.5F) > 0.9F,
				20 * 10));
		steps.add(action("fight F6: jump", mc -> pressJump()));
		steps.add(waitUntil("F6 rising",
				mc -> mc.player != null && !mc.player.onGround() && mc.player.getDeltaMovement().y > 0.1, 20 * 2));
		steps.add(action("fight F6: bring A into reach mid-air", mc -> {
			attacksBefore[0] = FightController.attacks();
			waited[0] = 0;
			attackerDistance = 2.5;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
		}));
		steps.add(fightCheck("F6a no sprint hit mid-air on the first hit", mc -> {
			if (FightController.attacks() != attacksBefore[0]) {
				fightResults.add("F6a no sprint hit mid-air on the first hit FAILED");
				fail("fight", "F6a: attack while in the air: " + FightController.lastAttackLine());
				return Boolean.TRUE;
			}
			if (mc.player != null && mc.player.onGround()) {
				return Boolean.TRUE;
			}
			if (++waited[0] > 40) {
				fightResults.add("F6a no sprint hit mid-air on the first hit FAILED");
				fail("fight", "F6a: the bot did not land within 40 ticks");
				return Boolean.TRUE;
			}
			return Boolean.FALSE;
		}));
		steps.add(action("fight F6b: wait for the ground sprint hit", mc -> waited[0] = 0));
		steps.add(fightCheck("F6b first-hit sprint hit from the ground", mc -> {
			if (FightController.attacks() > attacksBefore[0]) {
				String line = FightController.lastAttackLine();
				if (line != null && line.contains("SPRINT HIT") && line.contains("[first hit]")) {
					return Boolean.TRUE;
				}
				fightResults.add("F6b first-hit sprint hit from the ground FAILED");
				fail("fight", "F6b: line='" + line + "'");
				return Boolean.TRUE;
			}
			if (++waited[0] > 35) {
				fightResults.add("F6b first-hit sprint hit from the ground FAILED");
				fail("fight", "F6b: no attack within 35 ticks of landing");
				return Boolean.TRUE;
			}
			return Boolean.FALSE;
		}));
		steps.add(action("fight F6: release keys to resync", mc -> {
			attackerDistance = 6.0;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
			releaseKeys();
		}));
		steps.add(waitUntil("F6 sprint stopped",
				mc -> mc.player != null && !mc.player.isSprinting() && !ServerSprintMirror.serverSprinting(mc.player),
				20 * 5));

		// F7: a planned click is cancelled (not whiffed) when the crosshair leaves the target before it is sent.
		// Sprint reactions are set to 200 ms so the hold lasts ~4 ticks; A steps 3 blocks sideways after 1 tick.
		int[] savedReactions = new int[4];
		int[] holdsBefore = {0};
		int[] f7ClicksBefore = {0};
		steps.add(waitUntil("F7 land on ground", mc -> mc.player != null && mc.player.onGround(), 20 * 5));
		steps.add(action("fight F7: prepare sprint with a 200 ms reaction", mc -> {
			BotConfig cfg = BotConfig.get();
			savedReactions[0] = cfg.approachReactionMinMs;
			savedReactions[1] = cfg.approachReactionMaxMs;
			savedReactions[2] = cfg.sprintReactionMinMs;
			savedReactions[3] = cfg.sprintReactionMaxMs;
			cfg.approachReactionMinMs = 200;
			cfg.approachReactionMaxMs = 200;
			cfg.sprintReactionMinMs = 200;
			cfg.sprintReactionMaxMs = 200;
			BotTarget.clear("self-test F7");
			behind = false;
			attackerDistance = 6.0;
			attackerLateral = 0.0;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
			holdKeys();
		}));
		steps.add(waitUntil("F7 sprinting on ground with full charge",
				mc -> mc.player != null && mc.player.onGround() && ServerSprintMirror.serverSprinting(mc.player)
						&& mc.player.getAttackStrengthScale(0.5F) > 0.9F,
				20 * 10));
		steps.add(action("fight F7: bring A into reach", mc -> {
			holdsBefore[0] = FightController.holdsBroken();
			f7ClicksBefore[0] = FightController.clicks();
			attacksBefore[0] = FightController.attacks();
			waited[0] = 0;
			attackerDistance = 2.5;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
		}));
		steps.add(waitTicks(2));
		steps.add(action("fight F7: A steps out of the crosshair", mc -> {
			attackerLateral = 3.0;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
		}));
		steps.add(fightCheck("F7a hold cancelled, no click, no attack", mc -> {
			if (++waited[0] < 10) {
				return Boolean.FALSE;
			}
			int broken = FightController.holdsBroken() - holdsBefore[0];
			int clicked = FightController.clicks() - f7ClicksBefore[0];
			int attacked = FightController.attacks() - attacksBefore[0];
			if (broken < 1 || clicked != 0 || attacked != 0) {
				fightResults.add("F7a hold cancelled, no click, no attack FAILED");
				fail("fight", "F7a: holds broken " + broken + ", clicks " + clicked + ", attacks " + attacked);
			}
			return Boolean.TRUE;
		}));
		steps.add(action("fight F7b: A back in the crosshair", mc -> {
			attacksBefore[0] = FightController.attacks();
			waited[0] = 0;
			attackerLateral = 0.0;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
		}));
		steps.add(fightCheck("F7b held for the full reaction, then a sprint hit", mc -> {
			if (FightController.attacks() > attacksBefore[0]) {
				String line = FightController.lastAttackLine();
				if (line == null || !line.contains("SPRINT HIT") || waited[0] < 4) {
					fightResults.add("F7b held for the full reaction, then a sprint hit FAILED");
					fail("fight", "F7b: after " + waited[0] + " ticks, line='" + line + "'");
				}
				return Boolean.TRUE;
			}
			if (++waited[0] > 40) {
				fightResults.add("F7b held for the full reaction, then a sprint hit FAILED");
				fail("fight", "F7b: no attack within 40 ticks");
				return Boolean.TRUE;
			}
			return Boolean.FALSE;
		}));
		steps.add(action("fight F7: restore reactions, release keys to resync", mc -> {
			BotConfig cfg = BotConfig.get();
			cfg.approachReactionMinMs = savedReactions[0];
			cfg.approachReactionMaxMs = savedReactions[1];
			cfg.sprintReactionMinMs = savedReactions[2];
			cfg.sprintReactionMaxMs = savedReactions[3];
			attackerDistance = 6.0;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
			releaseKeys();
		}));
		steps.add(waitUntil("F7 sprint stopped",
				mc -> mc.player != null && !mc.player.isSprinting() && !ServerSprintMirror.serverSprinting(mc.player),
				20 * 5));

		// F2: sprint hit + desync
		steps.add(waitUntil("F2 land on ground", mc -> mc.player != null && mc.player.onGround(), 20 * 5));
		steps.add(action("fight F2: prepare sprint", mc -> {
			BotTarget.clear("self-test F2");
			behind = false;
			attackerDistance = 6.0;
			attackerLateral = 0.0;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
			holdKeys();
		}));
		steps.add(waitUntil("F2 sprinting on ground with full charge",
				mc -> mc.player != null && mc.player.onGround() && ServerSprintMirror.serverSprinting(mc.player)
						&& mc.player.getAttackStrengthScale(0.5F) > 0.9F,
				20 * 10));
		steps.add(action("fight F2: bring A into reach", mc -> {
			attacksBefore[0] = FightController.attacks();
			waited[0] = 0;
			attackerDistance = 2.5;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
		}));
		steps.add(fightCheck("F2a first sprint hit + desync", mc -> {
			if (FightController.attacks() > attacksBefore[0]) {
				String line = FightController.lastAttackLine();
				boolean isSprint = line != null && line.contains("SPRINT HIT");
				boolean desynced = mc.player != null && ServerSprintMirror.desynced(mc.player);
				if (isSprint && desynced) {
					return Boolean.TRUE;
				}
				fightResults.add("F2a first sprint hit + desync FAILED");
				fail("fight", "F2a: line='" + line + "', desynced=" + desynced);
				return Boolean.TRUE;
			}
			if (++waited[0] > 35) {
				fightResults.add("F2a first sprint hit + desync FAILED");
				fail("fight", "F2a: no attack within 35 ticks");
				return Boolean.TRUE;
			}
			return Boolean.FALSE;
		}));
		steps.add(waitUntil("F2b charge refilled while desynced",
				mc -> mc.player != null && mc.player.getAttackStrengthScale(0.5F) > 0.9F, 20 * 5));
		steps.add(action("fight F2b: watch desync hold", mc -> {
			attacksBefore[0] = FightController.attacks();
			waited[0] = 0;
		}));
		steps.add(fightCheck("F2b no attack while desynced", mc -> {
			if (FightController.attacks() != attacksBefore[0]) {
				fightResults.add("F2b no attack while desynced FAILED");
				fail("fight", "F2b: unexpected attack while desynced: " + FightController.lastAttackLine());
				return Boolean.TRUE;
			}
			return ++waited[0] >= 30 ? Boolean.TRUE : Boolean.FALSE;
		}));
		steps.add(action("fight F2c: release keys to resync", mc -> {
			attackerDistance = 6.0;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
			releaseKeys();
		}));
		steps.add(waitUntil("F2c sprint stopped",
				mc -> mc.player != null && !mc.player.isSprinting() && !ServerSprintMirror.serverSprinting(mc.player),
				20 * 5));
		steps.add(waitTicks(3));
		steps.add(action("fight F2c: re-press forward + sprint", mc -> holdKeys()));
		steps.add(waitUntil("F2c sprinting again with full charge",
				mc -> mc.player != null && mc.player.onGround() && ServerSprintMirror.serverSprinting(mc.player)
						&& mc.player.getAttackStrengthScale(0.5F) > 0.9F,
				20 * 10));
		steps.add(action("fight F2c: bring A into reach", mc -> {
			attacksBefore[0] = FightController.attacks();
			waited[0] = 0;
			attackerDistance = 2.5;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
		}));
		steps.add(fightCheck("F2c sprint hit after resync", mc -> {
			if (FightController.attacks() > attacksBefore[0]) {
				String line = FightController.lastAttackLine();
				boolean isSprint = line != null && line.contains("SPRINT HIT");
				if (isSprint) {
					return Boolean.TRUE;
				}
				fightResults.add("F2c sprint hit after resync FAILED");
				fail("fight", "F2c: line='" + line + "'");
				return Boolean.TRUE;
			}
			if (++waited[0] > 35) {
				fightResults.add("F2c sprint hit after resync FAILED");
				fail("fight", "F2c: no attack within 35 ticks");
				return Boolean.TRUE;
			}
			return Boolean.FALSE;
		}));

		// F3: target only (target is A off to the side, B under crosshair -> no clicks, target stays A)
		steps.add(action("fight F3: prepare", mc -> {
			releaseKeys();
			if (extra == null) {
				addExtra(mc);
			}
			behind = false;
			attackerDistance = 2.5;
			attackerLateral = 2.0;
			extraLateral = 0.0;
			BotTarget.set(attacker);
			if (mc.player != null) {
				snapFakes(mc.player);
			}
		}));
		steps.add(waitUntil("F3 ground, not sprinting, full charge",
				mc -> mc.player != null && mc.player.onGround() && !mc.player.isSprinting()
						&& !ServerSprintMirror.serverSprinting(mc.player)
						&& mc.player.getAttackStrengthScale(0.5F) > 0.9F,
				20 * 10));
		steps.add(action("fight F3: jump", mc -> {
			clicksBefore[0] = FightController.clicks();
			waited[0] = 0;
			pressJump();
		}));
		steps.add(fightCheck("F3 target only", mc -> {
			if (FightController.clicks() != clicksBefore[0]) {
				fightResults.add("F3 target only FAILED");
				fail("fight", "F3: clicked non-target B under crosshair (clicks " + clicksBefore[0] + " -> "
						+ FightController.clicks() + ")");
				return Boolean.TRUE;
			}
			if (BotTarget.target() != attacker) {
				fightResults.add("F3 target only FAILED");
				fail("fight", "F3: target changed to " + targetText());
				return Boolean.TRUE;
			}
			return ++waited[0] >= 30 ? Boolean.TRUE : Boolean.FALSE;
		}));
		steps.add(action("fight F3: remove extra", mc -> {
			RemotePlayer gone = extra;
			extra = null;
			extraLateral = 0.8;
			attackerLateral = 0.0;
			if (gone != null && mc.level != null && mc.level.getEntity(gone.getId()) != null) {
				mc.level.removeEntity(gone.getId(), Entity.RemovalReason.DISCARDED);
			}
		}));

		// F4: reach-sense (missChance = 1.0 clicks once with no attack and resets charge; missChance = 0.0 does not click)
		steps.add(waitUntil("F4 land on ground", mc -> mc.player != null && mc.player.onGround(), 20 * 5));
		steps.add(action("fight F4a: prepare missChance=1.0", mc -> {
			BotTarget.clear("self-test F4a");
			BotConfig cfg = BotConfig.get();
			cfg.missChance = 1.0;
			cfg.missBand = 0.2;
			behind = false;
			attackerLateral = 0.0;
			if (mc.player != null && attacker != null) {
				attackerDistance = mc.player.entityInteractionRange() + attacker.getBbWidth() * 0.5
						+ attacker.getPickRadius() + 0.1;
				snapFakes(mc.player);
			}
		}));
		steps.add(waitUntil("F4a ground, not sprinting, full charge",
				mc -> mc.player != null && mc.player.onGround() && !mc.player.isSprinting()
						&& !ServerSprintMirror.serverSprinting(mc.player)
						&& mc.player.getAttackStrengthScale(0.5F) > 0.9F,
				20 * 10));
		steps.add(action("fight F4a: jump", mc -> {
			clicksBefore[0] = FightController.clicks();
			attacksBefore[0] = FightController.attacks();
			minCharge[0] = 1.0F;
			waited[0] = 0;
			sawAttack[0] = false;
			pressJump();
		}));
		steps.add(fightCheck("F4a reach-sense missChance=1.0", mc -> {
			if (mc.player != null) {
				minCharge[0] = Math.min(minCharge[0], mc.player.getAttackStrengthScale(0.5F));
			}
			if (FightController.attacks() != attacksBefore[0]) {
				sawAttack[0] = true;
			}
			if (++waited[0] < 30) {
				return Boolean.FALSE;
			}
			int dc = FightController.clicks() - clicksBefore[0];
			if (dc == 1 && !sawAttack[0] && minCharge[0] < 0.9F) {
				return Boolean.TRUE;
			}
			fightResults.add("F4a reach-sense missChance=1.0 FAILED");
			fail("fight", "F4a: clicksDelta=" + dc + " (expected 1), sawAttack=" + sawAttack[0]
					+ ", minCharge=" + minCharge[0]);
			return Boolean.TRUE;
		}));

		steps.add(waitUntil("F4b land on ground", mc -> mc.player != null && mc.player.onGround(), 20 * 5));
		steps.add(action("fight F4b: prepare missChance=0.0", mc -> {
			BotConfig.get().missChance = 0.0;
			if (mc.player != null && attacker != null) {
				attackerDistance = mc.player.entityInteractionRange() + attacker.getBbWidth() * 0.5
						+ attacker.getPickRadius() + 0.1;
				snapFakes(mc.player);
			}
		}));
		steps.add(waitUntil("F4b ground, not sprinting, full charge",
				mc -> mc.player != null && mc.player.onGround() && !mc.player.isSprinting()
						&& !ServerSprintMirror.serverSprinting(mc.player)
						&& mc.player.getAttackStrengthScale(0.5F) > 0.9F,
				20 * 10));
		steps.add(action("fight F4b: jump", mc -> {
			clicksBefore[0] = FightController.clicks();
			waited[0] = 0;
			pressJump();
		}));
		steps.add(fightCheck("F4b reach-sense missChance=0.0", mc -> {
			if (FightController.clicks() != clicksBefore[0]) {
				fightResults.add("F4b reach-sense missChance=0.0 FAILED");
				fail("fight", "F4b: clicked with missChance=0.0");
				return Boolean.TRUE;
			}
			return ++waited[0] >= 30 ? Boolean.TRUE : Boolean.FALSE;
		}));
		steps.add(action("fight F4: restore missChance", mc -> {
			BotConfig.get().missChance = savedMissChance;
			BotConfig.get().missBand = savedMissBand;
		}));

		// F5: bot off (no clicks even with A hittable and a crit possible)
		steps.add(waitUntil("F5 land on ground", mc -> mc.player != null && mc.player.onGround(), 20 * 5));
		steps.add(action("fight F5: prepare bot off", mc -> {
			BotTarget.clear("self-test F5");
			attackerDistance = 2.5;
			attackerLateral = 0.0;
			if (mc.player != null) {
				snapFakes(mc.player);
			}
			botOn = false;
		}));
		steps.add(waitUntil("F5 ground, not sprinting, full charge",
				mc -> mc.player != null && mc.player.onGround() && !mc.player.isSprinting()
						&& !ServerSprintMirror.serverSprinting(mc.player)
						&& mc.player.getAttackStrengthScale(0.5F) > 0.9F && !PvpBot.enabled(),
				20 * 10));
		steps.add(action("fight F5: jump", mc -> {
			clicksBefore[0] = FightController.clicks();
			waited[0] = 0;
			pressJump();
		}));
		steps.add(fightCheck("F5 bot off", mc -> {
			if (FightController.clicks() != clicksBefore[0]) {
				fightResults.add("F5 bot off FAILED");
				fail("fight", "F5: clicked while bot was off");
				return Boolean.TRUE;
			}
			return ++waited[0] >= 30 ? Boolean.TRUE : Boolean.FALSE;
		}));

		steps.add(action("fight: report", mc -> {
			botOn = true;
			restoreFightConfig();
			fightReported = true;
			boolean ok = failureCount == fightStartFailures;
			caseLines.add("fight: " + (ok ? "ok" : "FAILED") + " - " + String.join("; ", fightResults));
		}));
	}

	private Step fightCheck(String name, Predicate<Minecraft> check) {
		return mc -> {
			stepName = "fight: " + name;
			int before = failureCount;
			boolean done = check.test(mc);
			if (done && failureCount == before) {
				fightResults.add(name + " ok");
			}
			return done;
		};
	}

	private static void pressJump() {
		Keys.pressAt(GameKeys.jump(), Keys.now(), 60, PressOpts.owner(OWNER).repeat(false));
	}

	private void restoreFightConfig() {
		if (!savedFightConfig) {
			return;
		}
		BotConfig cfg = BotConfig.get();
		cfg.fightEnabled = savedFightEnabled;
		cfg.sprintHitsEnabled = savedSprintHitsEnabled;
		cfg.critHitsEnabled = savedCritHitsEnabled;
		cfg.missChance = savedMissChance;
		cfg.missBand = savedMissBand;
	}

	/** Runs a case, then passes when the case recorded no failure and the condition holds. */
	private void addTargetingCase(String name, Case c, Predicate<Minecraft> after) {
		int[] mark = {0};
		steps.add(action("targeting: " + name, mc -> {
			mark[0] = failureCount;
			changeMark = targetChanges.size();
		}));
		steps.add(caseStep(c));
		steps.add(expectWithin(name, 0, mc -> failureCount == mark[0] && after.test(mc),
				() -> (failureCount == mark[0] ? "" : "the case recorded failures; ") + targetText()));
	}

	/** A check that must hold within the given number of ticks; the result goes into the "targeting" line. */
	private Step expectWithin(String name, int ticks, Predicate<Minecraft> condition, Supplier<String> actual) {
		int[] waited = {0};
		return mc -> {
			stepName = "targeting: " + name;

			if (condition.test(mc)) {
				targetingResults.add(name + " ok");
				return true;
			}

			if (++waited[0] > ticks) {
				targetingResults.add(name + " FAILED");
				fail("targeting", name + ": not met" + (ticks > 0 ? " within " + ticks + " ticks" : "") + "; " + actual.get());
				return true;
			}

			return false;
		};
	}

	/** Waits for a condition but carries on silently when it never comes. */
	private Step settle(String what, int timeoutTicks, Predicate<Minecraft> condition) {
		int[] waited = {0};
		return mc -> {
			stepName = "settle: " + what;
			return condition.test(mc) || ++waited[0] > timeoutTicks;
		};
	}

	private static boolean sprintingOnGround(Minecraft mc) {
		return mc.player != null && mc.player.onGround() && mc.player.isSprinting();
	}

	private void addExtra(Minecraft mc) {
		LocalPlayer player = mc.player;
		RemotePlayer fake = new RemotePlayer(mc.level,
				new GameProfile(UUID.nameUUIDFromBytes("JRTestAttacker2".getBytes(StandardCharsets.UTF_8)), "JRTestAttacker2"));
		fake.snapTo(player.getX() + 0.8, player.getY(), player.getZ() + DEFAULT_ATTACKER_DISTANCE, 180f, 0f);
		fake.setOldPosAndRot();
		mc.level.addEntity(fake);
		extra = fake;
	}

	private boolean targetIs(@Nullable RemotePlayer who, TargetTracker.Source source) {
		TargetTracker.Target t = BotTarget.info();
		return who != null && t != null && t.entityId() == who.getId() && t.uuid().equals(who.getUUID())
				&& t.source() == source;
	}

	private static String targetText() {
		TargetTracker.Target t = BotTarget.info();
		return t == null ? "no target" : "the target is " + t.label() + " (" + t.source() + ")";
	}

	private boolean changeSince(Predicate<TargetTracker.Change> test) {
		for (int i = changeMark; i < targetChanges.size(); i++) {
			if (test.test(targetChanges.get(i))) {
				return true;
			}
		}

		return false;
	}

	private String changesText() {
		StringBuilder text = new StringBuilder(targetText()).append("; changes since the step:");

		if (changeMark >= targetChanges.size()) {
			return text.append(" none").toString();
		}

		for (int i = changeMark; i < targetChanges.size(); i++) {
			text.append(" [").append(targetChanges.get(i).describe()).append(']');
		}

		return text.toString();
	}

	// ---------------------------------------------------------------- report

	private void fail(String what, String text) {
		failureCount++;
		failures.add("[" + what + "] " + text);
	}

	private static String describe(JumpResetAttempt a, @Nullable String note) {
		String text;

		try {
			text = a.result == JumpResetAttempt.Result.SKIPPED ? JumpResetLog.formatSkip(a) : JumpResetLog.formatBlock(a);
		} catch (Throwable t) {
			text = "attempt #" + a.id + " " + a.result + " " + a.reason + " (log format failed: " + t + ")";
		}

		return note == null ? text : note + "\n" + text;
	}

	private interface Metric {
		double of(JumpResetAttempt a);
	}

	private static String stats(List<JumpResetAttempt> attempts, Metric metric) {
		double min = Double.POSITIVE_INFINITY;
		double max = Double.NEGATIVE_INFINITY;
		double sum = 0;
		int n = 0;

		for (JumpResetAttempt a : attempts) {
			double v = metric.of(a);

			if (Double.isNaN(v)) {
				continue;
			}

			min = Math.min(min, v);
			max = Math.max(max, v);
			sum += v;
			n++;
		}

		return n == 0 ? "no data" : String.format(Locale.ROOT, "min %.3f, mean %.3f, max %.3f (n %d)", min, sum / n, max, n);
	}

	private List<String> buildReport() {
		List<String> report = new ArrayList<>();
		report.add(failureCount == 0 ? "PASS" : "FAIL (" + failureCount + " failures)");
		report.addAll(caseLines);

		if (!failures.isEmpty()) {
			report.add("");
			report.add("Failures:");

			for (String failure : failures) {
				report.addAll(List.of(failure.split("\n")));
			}
		}

		return report;
	}

	private void finish(Minecraft mc) {
		if (finished) {
			return;
		}

		finished = true;
		running = false;
		currentRun = null;
		Keys.releaseEverything();
		JumpResetController.setOverride(null);

		try {
			RemotePlayer fake = attacker;

			if (fake != null && mc.level != null) {
				mc.level.removeEntity(fake.getId(), Entity.RemovalReason.DISCARDED);
			}
		} catch (Throwable t) {
			LOGGER.warn("Could not remove the fake attacker", t);
		}

		try {
			RemotePlayer other = extra;
			extra = null;

			if (other != null && mc.level != null && mc.level.getEntity(other.getId()) != null) {
				mc.level.removeEntity(other.getId(), Entity.RemovalReason.DISCARDED);
			}
		} catch (Throwable t) {
			LOGGER.warn("Could not remove the second fake player", t);
		}

		try {
			// Back to Caps Lock.
			PvpBot.setTestSource(null);
		} catch (Throwable t) {
			LOGGER.warn("Could not give the bot switch back to Caps Lock", t);
		}

		if (targetingStarted && !targetingReported) {
			targetingReported = true;
			caseLines.add("targeting: FAILED - aborted in step '" + stepName + "'; " + String.join("; ", targetingResults));
		}

		if (fightStarted && !fightReported) {
			fightReported = true;
			caseLines.add("fight: FAILED - aborted in step '" + stepName + "'; " + String.join("; ", fightResults));
		}

		restoreFightConfig();

		if (network != null) {
			network.shutdownNow();
		}

		List<String> report = buildReport();
		Path file = mc.gameDirectory.toPath().resolve("mymod-jumpreset-selftest.txt");

		try {
			Files.write(file, report, StandardCharsets.UTF_8);
		} catch (IOException e) {
			LOGGER.error("Could not write {}", file, e);
		}

		for (String line : report) {
			LOGGER.info("[self-test] {}", line);
		}

		if (optionsSaved) {
			mc.options.pauseOnLostFocus = savedPauseOnLostFocus;
			mc.options.enableVsync().set(savedVsync);
			mc.options.framerateLimit().set(savedFps);
			mc.options.toggleCrouch().set(savedToggleCrouch);
			mc.options.toggleSprint().set(savedToggleSprint);
			mc.options.save();
		}

		mc.stop();
	}
}
