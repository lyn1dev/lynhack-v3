package dev.lyn1.mymod.bot.jumpreset;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

import dev.lyn1.mymod.MyModClient;
import dev.lyn1.mymod.bot.PvpBot;
import dev.lyn1.mymod.bot.target.BotTarget;
import dev.lyn1.mymod.input.GameKeys;
import dev.lyn1.mymod.input.InputScheduler;
import dev.lyn1.mymod.input.Keys;
import dev.lyn1.mymod.input.PressHandle;
import dev.lyn1.mymod.input.PressOpts;
import dev.lyn1.mymod.input.TickClock;
import dev.lyn1.mymod.input.VirtualKeyboard;
import dev.lyn1.mymod.mixin.jumpreset.GameRendererAccessor;
import dev.lyn1.mymod.mixin.jumpreset.LivingEntityAccessor;
import dev.lyn1.mymod.mixin.jumpreset.LocalPlayerAccessor;
import dev.lyn1.mymod.mixin.jumpreset.PlayerAccessor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import org.jspecify.annotations.Nullable;

/**
 * Connects the pieces of the jump reset: network-thread detection, the checks and plan on the game thread, the press
 * through the virtual keyboard, and the record of what happened. See {@link JumpResetAttempt} for the record.
 */
public final class JumpResetController {
	public static final String OWNER = "jumpReset";

	private static final long TIMEOUT_MS = 3000;
	private static final int MAX_BUNDLE_DEPTH = 8;
	/** Margin (blocks) by which a sound must be closer to another damage's cause to reject it as belonging to that hit. */
	private static final double OTHER_CAUSE_SOUND_MARGIN = 0.25;

	/** Vanilla damage types that are never a direct player melee hit. */
	private static final Set<ResourceKey<DamageType>> NON_MELEE_DAMAGE = Set.of(
			DamageTypes.IN_FIRE, DamageTypes.CAMPFIRE, DamageTypes.LIGHTNING_BOLT, DamageTypes.ON_FIRE,
			DamageTypes.LAVA, DamageTypes.HOT_FLOOR, DamageTypes.IN_WALL, DamageTypes.CRAMMING,
			DamageTypes.DROWN, DamageTypes.STARVE, DamageTypes.CACTUS, DamageTypes.FALL,
			DamageTypes.ENDER_PEARL, DamageTypes.FLY_INTO_WALL, DamageTypes.FELL_OUT_OF_WORLD,
			DamageTypes.MAGIC, DamageTypes.WITHER, DamageTypes.DRAGON_BREATH, DamageTypes.DRY_OUT,
			DamageTypes.SWEET_BERRY_BUSH, DamageTypes.FREEZE, DamageTypes.STALAGMITE,
			DamageTypes.FALLING_BLOCK, DamageTypes.FALLING_ANVIL, DamageTypes.FALLING_STALACTITE,
			DamageTypes.STING, DamageTypes.ARROW, DamageTypes.TRIDENT, DamageTypes.MOB_PROJECTILE,
			DamageTypes.SPIT, DamageTypes.WIND_CHARGE, DamageTypes.FIREWORKS, DamageTypes.FIREBALL,
			DamageTypes.UNATTRIBUTED_FIREBALL, DamageTypes.WITHER_SKULL, DamageTypes.THROWN,
			DamageTypes.INDIRECT_MAGIC, DamageTypes.THORNS, DamageTypes.EXPLOSION,
			DamageTypes.PLAYER_EXPLOSION, DamageTypes.SONIC_BOOM, DamageTypes.BAD_RESPAWN_POINT,
			DamageTypes.OUTSIDE_BORDER, DamageTypes.MOB_ATTACK, DamageTypes.MOB_ATTACK_NO_AGGRO,
			DamageTypes.GENERIC_KILL);

	/**
	 * A bot velocity packet whose combat signals were not all present (or whose damage event had not yet run on the
	 * game thread) when {@code handleSetEntityMotion} finished. Resolved as soon as follow-up packets complete the
	 * burst, or at the latest in {@link #onTickStart} before the target tick's input delivery phase.
	 */
	private static final class PendingVelocity {
		final HitStamp initialStamp;
		HitStamp stamp;
		final LocalPlayer player;
		final double vx;
		final double vy;
		final double vz;
		final double appliedMs;
		final long tickAtApply;
		final long targetTick;
		final int pendingTicksAtApply;
		final double msPerTick;
		final boolean onGround;
		int lastAppliedDamageCauseId = -1;

		PendingVelocity(HitStamp initialStamp, HitStamp stamp, LocalPlayer player, Vec3 motion, double appliedMs,
				long tickAtApply, long targetTick, int pendingTicksAtApply, double msPerTick, boolean onGround) {
			this.initialStamp = initialStamp;
			this.stamp = stamp;
			this.player = player;
			this.vx = motion.x;
			this.vy = motion.y;
			this.vz = motion.z;
			this.appliedMs = appliedMs;
			this.tickAtApply = tickAtApply;
			this.targetTick = targetTick;
			this.pendingTicksAtApply = pendingTicksAtApply;
			this.msPerTick = msPerTick;
			this.onGround = onGround;
		}
	}

	private static final SprintHitDetector DETECTOR = new SprintHitDetector();
	private static final ApproachTracker APPROACH_TRACKER = new ApproachTracker();
	private static final RhythmTracker RHYTHM_TRACKER = new RhythmTracker();
	private static final RandomGenerator RANDOM = new SplittableRandom();
	private static final List<Consumer<JumpResetAttempt>> FINISH_LISTENERS = new CopyOnWriteArrayList<>();

	private static boolean initialized;
	private static Supplier<JumpResetSettings> source = () -> JumpResetSettings.DEFAULTS;
	private static volatile @Nullable JumpResetSettings override;
	private static volatile JumpResetSettings settings = JumpResetSettings.DEFAULTS;
	private static @Nullable JumpResetLog log;
	private static @Nullable Level lastSampledLevel;
	private static @Nullable LocalPlayer lastSampledPlayer;
	private static long nextId = 1;

	private static volatile boolean netWarned;
	private static boolean gameWarned;

	// Pending velocity waiting for out-of-order follow-up packets (game thread only).
	private static @Nullable PendingVelocity pendingVelocity;

	// The active attempt (game thread only, except for activeAttempt()).
	private static volatile @Nullable JumpResetAttempt active;
	private static @Nullable PressHandle activeHandle;
	private static @Nullable LocalPlayer activePlayer;
	private static double vx0;
	private static double vz0;
	private static boolean inFirstJump;
	/** Arrival of the active attempt's velocity packet, for a late press planned when its target tick starts. */
	private static long activeArrivalNanos;

	// Running totals since joining the world (game thread).
	private static int totalEligible;
	private static int totalAttempts;
	private static int totalOk;
	private static int totalLate;
	private static int totalOther;
	private static int totalBaitJumps;

	private JumpResetController() {
	}

	// ---------------------------------------------------------------- API

	public static synchronized void init(Supplier<JumpResetSettings> settingsSource) {
		if (initialized) {
			return;
		}

		initialized = true;
		source = settingsSource;
		var logsDir = FabricLoader.getInstance().getGameDir().resolve("logs");
		log = new JumpResetLog(logsDir.resolve("mymod-jumpreset.log"), logsDir.resolve("mymod-jumpreset.csv"),
				text -> MyModClient.LOGGER.info(text));
		ClientTickEvents.START_CLIENT_TICK.register(JumpResetController::onTickStart);
		ClientTickEvents.END_CLIENT_TICK.register(JumpResetController::onTickEnd);
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> handleConnectionChange(client));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> handleConnectionChange(client));
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			JumpResetLog current = log;

			if (current != null) {
				current.close();
			}
		});
		Keys.addListener(JumpResetController::onDeviceEvent);
	}

	/** Replaces the settings source with a fixed value (the self-test); null goes back to the source. */
	public static void setOverride(@Nullable JumpResetSettings value) {
		override = value;
		settings = (value != null ? value : JumpResetSettings.DEFAULTS).sanitized();
	}

	public static JumpResetSettings settings() {
		return settings;
	}

	public static SprintHitDetector detector() {
		return DETECTOR;
	}

	public static ApproachTracker approachTracker() {
		return APPROACH_TRACKER;
	}

	public static RhythmTracker rhythmTracker() {
		return RHYTHM_TRACKER;
	}

	public static int totalBaitJumps() {
		return totalBaitJumps;
	}

	public static void addFinishListener(Consumer<JumpResetAttempt> listener) {
		FINISH_LISTENERS.add(listener);
	}

	public static @Nullable JumpResetAttempt activeAttempt() {
		return active;
	}

	// ---------------------------------------------------------------- network thread

	public static void onNetBundle(ClientboundBundlePacket bundle) {
		try {
			dispatchBundle(bundle, 0);
		} catch (Throwable t) {
			netWarning(t);
		}
	}

	private static void dispatchBundle(ClientboundBundlePacket bundle, int depth) {
		if (depth >= MAX_BUNDLE_DEPTH) {
			return;
		}

		for (Packet<?> sub : bundle.subPackets()) {
			if (sub instanceof ClientboundBundlePacket nested) {
				dispatchBundle(nested, depth + 1);
			} else if (sub instanceof ClientboundSoundPacket p) {
				onNetSound(p);
			} else if (sub instanceof ClientboundSoundEntityPacket p) {
				onNetSoundEntity(p);
			} else if (sub instanceof ClientboundDamageEventPacket p) {
				onNetDamage(p);
			} else if (sub instanceof ClientboundHurtAnimationPacket p) {
				onNetHurt(p);
			} else if (sub instanceof ClientboundSetEntityMotionPacket p) {
				onNetVelocity(p);
			}
		}
	}

	public static void onNetSound(ClientboundSoundPacket p) {
		long nanos = Util.getNanos();

		try {
			SprintHitDetector.SoundKind kind = soundKind(p.getSound().value().location());

			if (kind != SprintHitDetector.SoundKind.OTHER) {
				DETECTOR.onSound(kind, p.getX(), p.getY(), p.getZ(), nanos);
			}
		} catch (Throwable t) {
			netWarning(t);
		}
	}

	public static void onNetSoundEntity(ClientboundSoundEntityPacket p) {
		long nanos = Util.getNanos();

		try {
			SprintHitDetector.SoundKind kind = soundKind(p.getSound().value().location());

			if (kind != SprintHitDetector.SoundKind.OTHER) {
				DETECTOR.onSoundEntity(kind, p.getId(), nanos);
			}
		} catch (Throwable t) {
			netWarning(t);
		}
	}

	private static SprintHitDetector.SoundKind soundKind(Identifier location) {
		if (location.equals(SoundEvents.PLAYER_ATTACK_KNOCKBACK.location())) {
			return SprintHitDetector.SoundKind.KNOCKBACK;
		}

		if (location.equals(SoundEvents.PLAYER_ATTACK_NODAMAGE.location())) {
			return SprintHitDetector.SoundKind.NO_DAMAGE;
		}

		return SprintHitDetector.SoundKind.OTHER;
	}

	public static void onNetDamage(ClientboundDamageEventPacket p) {
		long nanos = Util.getNanos();

		try {
			DETECTOR.onDamage(p.entityId(), isPlayerMeleeDamage(p), p.sourceCauseId(), nanos);
		} catch (Throwable t) {
			netWarning(t);
		}
	}

	static boolean isPlayerMeleeDamage(ClientboundDamageEventPacket p) {
		if (p.sourceCauseId() < 0) {
			return false;
		}

		if (p.sourceType().is(DamageTypes.PLAYER_ATTACK)) {
			return true;
		}

		// ViaVersion and custom PvP servers can emit GENERIC or custom damage types for melee hits.
		// Reject indirect hits (projectiles carry a distinct direct entity) and non-melee vanilla damage types.
		if (p.sourceDirectId() >= 0) {
			if (p.sourceDirectId() != p.sourceCauseId()) {
				return false;
			}
		} else if (!p.sourceType().is(DamageTypes.GENERIC)) {
			return false;
		}

		return p.sourceType().unwrapKey().map(key -> !NON_MELEE_DAMAGE.contains(key)).orElse(true);
	}

	public static void onNetHurt(ClientboundHurtAnimationPacket p) {
		long nanos = Util.getNanos();

		try {
			DETECTOR.onHurt(p.id(), nanos);
		} catch (Throwable t) {
			netWarning(t);
		}
	}

	public static void onNetVelocity(ClientboundSetEntityMotionPacket p) {
		long nanos = Util.getNanos();

		try {
			HitStamp s = DETECTOR.onVelocity(p.getId(), nanos);

			if (s != null) {
				((HitStampHolder) (Object) p).mymod$setHitStamp(s);
			}
		} catch (Throwable t) {
			netWarning(t);
		}
	}

	private static void netWarning(Throwable t) {
		if (!netWarned) {
			netWarned = true;

			try {
				MyModClient.LOGGER.warn("Jump reset: packet hook failed (further failures are not logged)", t);
			} catch (Throwable ignored) {
				// Nothing more can be done here.
			}
		}
	}

	// ---------------------------------------------------------------- game thread: ticks

	private static void onTickStart(Minecraft mc) {
		try {
			JumpResetSettings next = (override != null ? override : source.get()).sanitized();
			settings = next;
		} catch (Throwable t) {
			// Keep the old settings.
		}

		JumpResetSettings s = settings;
		LocalPlayer player = mc.player;
		DETECTOR.setWindowMs(s.burstWindowMs());
		DETECTOR.setBotEntityId(player != null ? player.getId() : -1);

		// Finalise any pending velocity before this tick delivers keys, so a velocity-before-damage hit can still
		// schedule its press for this very tick (and a late press can immediately run pressLate below).
		if (pendingVelocity != null) {
			try {
				tryResolvePending(mc, true);
			} catch (Throwable t) {
				gameWarning(t);
				clearPending();
			}
		}

		JumpResetAttempt a = active;

		if (a != null && player != null && VirtualKeyboard.clock().currentTick() == a.targetTick) {
			a.targetTickStartMs = Util.getNanos() / 1e6;
			a.snapOnGround = player.onGround();
			a.snapSprinting = player.isSprinting();
			a.snapNoJumpDelay = ((LivingEntityAccessor) player).mymod$getNoJumpDelay();
			a.snapVy = player.getDeltaMovement().y;

			if (a.plannedLate && activeHandle == null) {
				try {
					pressLate(a, s);
				} catch (Throwable t) {
					gameWarning(t);
				}
			}
		}
	}

	/**
	 * A late press is planned here, when its target tick has started but not read its input yet (this listener runs
	 * after the keyboard's clock phase and before its delivery phase). The boundary is then the exact one the keyboard
	 * uses for this tick, so a press 1 ms or more after it can never reach this tick, even if the boundary predicted when
	 * the knockback was applied was off (float noise, or ticks the game dropped after a freeze).
	 */
	private static void pressLate(JumpResetAttempt a, JumpResetSettings cfg) {
		TickClock clock = VirtualKeyboard.clock();
		int lateLo = a.lateMinMs >= 1 ? a.lateMinMs : cfg.lateMinMs();
		int lateHi = a.lateMaxMs >= lateLo ? a.lateMaxMs : Math.max(lateLo, cfg.lateMaxMs());
		JumpPlanner.Plan p = JumpPlanner.planLate(activeArrivalNanos, Util.getMillis(), a.targetTick,
				clock.currentBoundary(), clock.msPerTick(), cfg.holdMinMs(), cfg.holdMaxMs(), lateLo, lateHi, RANDOM);
		applyPlan(a, p);
		a.lateMinMs = lateLo;
		a.lateMaxMs = lateHi;
		activeHandle = Keys.pressAt(GameKeys.jump(), p.pressAtMs(), p.holdMs(), PressOpts.owner(OWNER).repeat(false));
	}

	private static void applyPlan(JumpResetAttempt a, JumpPlanner.Plan p) {
		a.targetTick = p.targetTick();
		a.boundaryMs = p.boundaryMs();
		a.windowLoMs = p.windowLoMs();
		a.windowHiMs = p.windowHiMs();
		a.pressAtMs = p.pressAtMs();
		a.holdMs = p.holdMs();
		a.mode = p.mode();
		a.msIntoTickAtArrival = p.msIntoTickAtArrival();
		a.msLeftAtArrival = p.msLeftAtArrival();
	}

	private static void onTickEnd(Minecraft mc) {
		try {
			sampleApproaches(mc);
			checkBaitJump(mc);
		} catch (Throwable t) {
			gameWarning(t);
		}

		JumpResetAttempt a = active;

		if (a == null) {
			return;
		}

		try {
			LocalPlayer player = mc.player;

			if (player == null || player != activePlayer) {
				abort("player changed (respawn or disconnect)");
				return;
			}

			TickClock clock = VirtualKeyboard.clock();
			long tick = clock.currentTick();

			if (a.result == JumpResetAttempt.Result.PENDING && tick == a.targetTick) {
				a.inputJumpAtTarget = player.input.keyPresses.jump();
				a.keyJumpDownAtTarget = mc.options.keyJump.isDown();

				if (a.plannedLate && activeHandle == null) {
					abort("the late press could not be scheduled");
					return;
				} else if (a.plannedLate) {
					if (a.jumpTick == a.targetTick) {
						a.result = JumpResetAttempt.Result.NOT_LATE;
						a.reason = "planned late press, but tick " + a.targetTick + " jumped";
					} else if (a.inputJumpAtTarget || a.keyJumpDownAtTarget) {
						a.result = JumpResetAttempt.Result.NOT_LATE;
						a.reason = "planned late press, but tick " + a.targetTick + " saw the jump key";
					} else {
						a.result = JumpResetAttempt.Result.LATE;
					}
				} else if (a.jumpTick == a.targetTick) {
					a.result = JumpResetAttempt.Result.OK;
				} else {
					a.result = JumpResetAttempt.Result.MISS;

					if (!a.inputJumpAtTarget) {
						a.reason = "the tick did not see the jump key (keyJump " + (a.keyJumpDownAtTarget ? "down" : "up") + ")";
					} else if (!a.snapOnGround) {
						a.reason = "not on the ground when the tick started";
					} else if (a.snapNoJumpDelay > 0) {
						a.reason = "jump cooldown (noJumpDelay " + a.snapNoJumpDelay + ")";
					} else {
						a.reason = "jump key seen but no jump";
					}
				}
			}

			if (a.result == JumpResetAttempt.Result.PENDING && tick > a.targetTick) {
				if (a.plannedLate) {
					abort("no verdict on the target tick");
					return;
				}

				a.result = JumpResetAttempt.Result.MISS;
				a.reason = "no verdict on the target tick";
			}

			PressHandle handle = activeHandle;

			if (a.result != JumpResetAttempt.Result.PENDING && (handle == null || handle.isFinished())) {
				if (a.result == JumpResetAttempt.Result.LATE && (handle == null || handle.downTick() < 0)) {
					// LATE only counts if the late press really reached the game.
					a.result = JumpResetAttempt.Result.ABORTED;
					a.reason = "the late press never went down (cancelled before the keyboard delivered it)";
				}

				finish(a);
			} else if (Util.getNanos() / 1e6 - a.appliedMs > TIMEOUT_MS) {
				abort("timed out");
			}
		} catch (Throwable t) {
			gameWarning(t);
			clearActive();
		}
	}

	private static void handleConnectionChange(Minecraft client) {
		// DISCONNECT can fire on a Netty IO thread; clear thread-safe detector state immediately and run game-thread
		// cleanup on the game thread.
		DETECTOR.setBotEntityId(-1);
		DETECTOR.clear();

		if (client.isSameThread()) {
			onConnectionChangeGameThread();
		} else {
			client.execute(JumpResetController::onConnectionChangeGameThread);
		}
	}

	private static void sampleApproaches(Minecraft mc) {
		if (mc.level == null || mc.player == null || mc.isPaused()) {
			return;
		}

		if (mc.level != lastSampledLevel || mc.player != lastSampledPlayer) {
			APPROACH_TRACKER.clear();
			RHYTHM_TRACKER.clear();
			lastSampledLevel = mc.level;
			lastSampledPlayer = mc.player;
		}

		LocalPlayer player = mc.player;
		long tick = VirtualKeyboard.clock().currentTick();
		double nowMs = Util.getNanos() / 1e6;
		double botX = player.getX();
		double botZ = player.getZ();
		APPROACH_TRACKER.beginTick(tick, botX, botZ);

		JumpResetSettings cfg = settings;
		Vec3 eye = player.getEyePosition();
		AABB botHitbox = player.getBoundingBox().inflate(player.getPickRadius());
		float yaw = player.getYRot();
		float pitch = player.getXRot();
		double fovDeg = computeFovDeg(mc, cfg, player);
		double aspect = computeAspect(mc, cfg);

		for (Player other : mc.level.players()) {
			if (other == player || other.isSpectator() || other.isDeadOrDying()) {
				continue;
			}

			double ox = other.getX();
			double oz = other.getZ();
			double dx = ox - botX;
			double dz = oz - botZ;

			if (dx * dx + dz * dz > ApproachTracker.MAX_TRACK_RANGE_SQ) {
				continue;
			}

			AABB box = other.getBoundingBox();
			boolean visible = FrustumCheck.test(eye.x, eye.y, eye.z, yaw, pitch, fovDeg, aspect,
					box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ).visible();
			APPROACH_TRACKER.recordPlayer(other.getId(), tick, ox, oz, botX, botZ, visible);

			Vec3 oppEye = other.getEyePosition();
			boolean inReach = distToBox(oppEye, botHitbox) <= RhythmTracker.REACH_MARGIN;
			boolean facingBot = isFacing(other, botX, botZ);
			RHYTHM_TRACKER.tickPlayer(other.getId(), nowMs, inReach, facingBot, other.isUsingItem(), visible,
					other.swinging, other.swingTime);
		}

		APPROACH_TRACKER.pruneStale(tick);
		RHYTHM_TRACKER.pruneStale(nowMs);
	}

	private static void checkBaitJump(Minecraft mc) {
		JumpResetSettings cfg = settings;

		if (active != null || pendingVelocity != null || !PvpBot.enabled() || !cfg.enabled()
				|| !cfg.predictiveEnabled() || !(cfg.baitJumpChance() > 0.0) || mc.level == null
				|| mc.player == null || mc.isPaused()) {
			return;
		}

		Player target = BotTarget.target();

		if (target == null || target.isRemoved() || target.isDeadOrDying() || target.isSpectator()
				|| mc.level.getEntity(target.getId()) != target) {
			return;
		}

		LocalPlayer player = mc.player;

		if (!player.onGround() || ((LivingEntityAccessor) player).mymod$getNoJumpDelay() != 0
				|| Keys.isHeld(GameKeys.jump()) || mc.options.keyJump.isDown()
				|| !predictSprint(mc, player).willSprint()) {
			return;
		}

		RhythmTracker.BaitJump bait = RHYTHM_TRACKER.checkBaitJump(target.getId(), Util.getNanos() / 1e6, RANDOM,
				cfg.baitJumpChance());

		if (bait == null) {
			return;
		}

		long holdMs = cfg.holdMinMs() + RANDOM.nextInt(cfg.holdMaxMs() - cfg.holdMinMs() + 1);
		Keys.pressAt(GameKeys.jump(), Util.getMillis(), holdMs, PressOpts.owner(OWNER).repeat(false));
		totalBaitJumps++;
		note(String.format(Locale.ROOT,
				"[JumpReset] bait-jump on %s #%d (streak %d hits, expected %.0f ms, elapsed %.0f ms, hes %.0f ms, roll %.4f < %.2f, hold %d ms)",
				target.getName().getString(), target.getId(), bait.streakHits(), bait.expectedIntervalMs(),
				bait.elapsedMs(), bait.hesitationMs(), bait.roll(), bait.chance(), holdMs));
	}

	private static double distToBox(Vec3 p, AABB box) {
		double cx = Mth.clamp(p.x, box.minX, box.maxX);
		double cy = Mth.clamp(p.y, box.minY, box.maxY);
		double cz = Mth.clamp(p.z, box.minZ, box.maxZ);
		return Math.sqrt(Math.pow(p.x - cx, 2) + Math.pow(p.y - cy, 2) + Math.pow(p.z - cz, 2));
	}

	private static boolean isFacing(Player other, double botX, double botZ) {
		double dx = botX - other.getX();
		double dz = botZ - other.getZ();
		double len = Math.hypot(dx, dz);

		if (len < 0.3) {
			return true;
		}

		Vec3 look = other.getLookAngle();
		double lookLen = Math.hypot(look.x, look.z);

		if (lookLen < 1e-4) {
			return true;
		}

		return (look.x * dx + look.z * dz) / (lookLen * len) >= RhythmTracker.FACING_MIN_DOT;
	}

	private static double computeFovDeg(Minecraft mc, JumpResetSettings cfg, LocalPlayer player) {
		if (cfg.useExactFov()) {
			GameRendererAccessor renderer = (GameRendererAccessor) mc.gameRenderer;
			float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
			return mc.options.fov().get()
					* (double) Mth.lerp(partial, renderer.mymod$getOldFovModifier(), renderer.mymod$getFovModifier());
		}

		float modifier = player.getFieldOfViewModifier(mc.options.getCameraType().isFirstPerson(),
				mc.options.fovEffectScale().get().floatValue());
		return mc.options.fov().get() * (double) Mth.clamp(modifier, 0.1f, 1.5f);
	}

	private static double computeAspect(Minecraft mc, JumpResetSettings cfg) {
		int width = mc.getWindow().getWidth();
		int height = mc.getWindow().getHeight();
		return width > 0 && height > 0 ? (double) width / height : cfg.aspectRatio();
	}

	private static void onConnectionChangeGameThread() {
		try {
			APPROACH_TRACKER.clear();
			RHYTHM_TRACKER.clear();
			lastSampledLevel = null;
			lastSampledPlayer = null;
			clearPending();

			if (active != null) {
				abort("disconnected");
			}

			Keys.cancelAll(OWNER);
			totalEligible = 0;
			totalAttempts = 0;
			totalOk = 0;
			totalLate = 0;
			totalOther = 0;
			totalBaitJumps = 0;
		} catch (Throwable t) {
			gameWarning(t);
			clearActive();
		}
	}

	// ---------------------------------------------------------------- game thread: the hit

	public static void onDamageApplied(ClientboundDamageEventPacket packet) {
		try {
			Minecraft mc = Minecraft.getInstance();
			LocalPlayer player = mc.player;

			if (player != null && packet.entityId() == player.getId() && packet.sourceCauseId() != player.getId()
					&& isPlayerMeleeDamage(packet) && mc.level != null
					&& mc.level.getEntity(packet.sourceCauseId()) instanceof Player) {
				RHYTHM_TRACKER.recordHit(packet.sourceCauseId(), Util.getNanos() / 1e6);
			}
		} catch (Throwable t) {
			gameWarning(t);
		}

		PendingVelocity pending = pendingVelocity;

		if (pending == null) {
			return;
		}

		try {
			Minecraft mc = Minecraft.getInstance();
			LocalPlayer player = mc.player;

			if (player != null && packet.entityId() == player.getId() && isPlayerMeleeDamage(packet)) {
				pending.lastAppliedDamageCauseId = packet.sourceCauseId();
				tryResolvePending(mc, false);
			}
		} catch (Throwable t) {
			gameWarning(t);
			clearPending();
		}
	}

	public static void onFollowupPacket() {
		if (pendingVelocity == null) {
			return;
		}

		try {
			tryResolvePending(Minecraft.getInstance(), false);
		} catch (Throwable t) {
			gameWarning(t);
			clearPending();
		}
	}

	public static void onVelocityApplied(ClientboundSetEntityMotionPacket packet) {
		try {
			handleVelocityApplied(packet);
		} catch (Throwable t) {
			gameWarning(t);
		}
	}

	private static void handleVelocityApplied(ClientboundSetEntityMotionPacket packet) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;

		if (player == null || packet.getId() != player.getId()) {
			return;
		}

		// Flush any older pending velocity before handling this new velocity packet.
		if (pendingVelocity != null) {
			tryResolvePending(mc, true);
		}

		HitStamp initial = ((HitStampHolder) (Object) packet).mymod$getHitStamp();

		if (initial == null) {
			// Fallback if the velocity packet bypassed the network thread (e.g. injected directly on the game thread).
			initial = DETECTOR.onVelocity(packet.getId(), Util.getNanos());

			if (initial == null) {
				return;
			}

			((HitStampHolder) (Object) packet).mymod$setHitStamp(initial);
		}

		JumpResetSettings cfg = settings;

		if (!PvpBot.enabled() || !cfg.enabled()) {
			DETECTOR.finishVelocity(initial);
			return;
		}

		TickClock clock = VirtualKeyboard.clock();
		double appliedMs = Util.getNanos() / 1e6;
		Vec3 motion = packet.getMovement();
		long tickAtApply = clock.currentTick();
		long targetTick = clock.nextTickIndex();
		int pendingTicksAtApply = clock.pendingTicks();
		double msPerTick = clock.msPerTick();
		boolean onGround = player.onGround();

		// Fast path: already a complete SPRINT_HIT or definitive TOO_SLOW when velocity arrived on the net thread.
		if (initial.sprintHit() || initial.reason() == HitStamp.Reason.TOO_SLOW) {
			SprintPredictor.Result sprint = predictSprint(mc, player);
			processResolvedHit(mc, cfg, player, initial, motion.x, motion.y, motion.z, appliedMs, tickAtApply, targetTick,
					pendingTicksAtApply, msPerTick, onGround, sprint.willSprint(), sprint.resuming(), false);
			return;
		}

		// Velocity arrived before one or more of sound/damage/hurt: check whether follow-up packets already arrived on
		// the network thread (e.g. inside the same bundle or TCP read).
		HitStamp updated = DETECTOR.recheck(initial);

		// TOO_SLOW is final; and if the same damage packet already arrived before velocity (so BotTarget.onDamageEvent
		// already ran) and the hit is now complete (e.g. hurt arrived right after velocity), resolve immediately.
		boolean sameDamageAlreadyApplied = initial.attackerId() >= 0 && updated.attackerId() == initial.attackerId()
				&& updated.damageNanos() == initial.damageNanos();

		if (updated.reason() == HitStamp.Reason.TOO_SLOW || (updated.sprintHit() && sameDamageAlreadyApplied)) {
			SprintPredictor.Result sprint = predictSprint(mc, player);
			processResolvedHit(mc, cfg, player, updated, motion.x, motion.y, motion.z, appliedMs, tickAtApply, targetTick,
					pendingTicksAtApply, msPerTick, onGround, sprint.willSprint(), sprint.resuming(), false);
			return;
		}

		// Otherwise keep this velocity pending until follow-up packets finish on the game thread (including
		// BotTarget.onDamageEvent) or until onTickStart fires right before the target tick reads input.
		pendingVelocity = new PendingVelocity(initial, updated, player, motion, appliedMs, tickAtApply, targetTick,
				pendingTicksAtApply, msPerTick, onGround);
	}

	private static void tryResolvePending(Minecraft mc, boolean force) {
		PendingVelocity pending = pendingVelocity;

		if (pending == null) {
			return;
		}

		LocalPlayer player = mc.player;

		if (player == null || player != pending.player) {
			clearPending();
			return;
		}

		JumpResetSettings cfg = settings;

		if (!PvpBot.enabled() || !cfg.enabled()) {
			clearPending();
			return;
		}

		pending.stamp = DETECTOR.recheck(pending.stamp);
		HitStamp s = pending.stamp;
		boolean damageChanged = pending.initialStamp.attackerId() < 0
				|| s.attackerId() != pending.initialStamp.attackerId()
				|| s.damageNanos() != pending.initialStamp.damageNanos();
		boolean waitingForDamageApply = damageChanged && s.attackerId() >= 0
				&& pending.lastAppliedDamageCauseId != s.attackerId();

		if (!force) {
			// Early resolution when TOO_SLOW (final), or when SPRINT_HIT AND its DamageEvent has already run on the
			// game thread (so BotTarget.onDamageEvent had a chance to set the target).
			if (s.reason() != HitStamp.Reason.TOO_SLOW && (!s.sprintHit() || waitingForDamageApply)) {
				return;
			}
		}

		pendingVelocity = null;
		DETECTOR.finishVelocity(s);

		if (s.reason() == HitStamp.Reason.NOT_A_HIT) {
			if (cfg.logRejections() && pending.vy > 0) {
				String diag = DETECTOR.diagnosticForUnmatched(s.velocityNanos());

				if (diag != null) {
					note(String.format(Locale.ROOT, "[JumpReset] unmatched upward velocity (vy %.3f): %s", pending.vy, diag));
				}
			}

			return;
		}

		SprintPredictor.Result sprint = predictSprint(mc, player);
		processResolvedHit(mc, cfg, player, s, pending.vx, pending.vy, pending.vz, pending.appliedMs, pending.tickAtApply,
				pending.targetTick, pending.pendingTicksAtApply, pending.msPerTick, pending.onGround, sprint.willSprint(),
				sprint.resuming(), waitingForDamageApply);
	}

	private static SprintPredictor.Result predictSprint(Minecraft mc, LocalPlayer player) {
		LocalPlayerAccessor acc = (LocalPlayerAccessor) player;
		PlayerAccessor playerAcc = (PlayerAccessor) player;
		boolean flying = player.getAbilities().flying;
		SprintPredictor.State state = new SprintPredictor.State(
				player.isSprinting(),
				mc.options.keyUp.isDown(),
				mc.options.keyDown.isDown(),
				mc.options.keySprint.isDown(),
				mc.options.keyShift.isDown(),
				player.input.hasForwardImpulse(),
				player.isShiftKeyDown(),
				acc.mymod$getSprintTriggerTime(),
				player.onGround(),
				flying,
				acc.mymod$isSprintingPossible(flying),
				acc.mymod$isSprintingPossible(true),
				acc.mymod$isSlowDueToUsingItem(),
				player.isPassenger(),
				player.isSleeping(),
				playerAcc.mymod$canFit(Pose.CROUCHING),
				playerAcc.mymod$canFit(Pose.STANDING),
				player.isVisuallyCrawling(),
				player.isFallFlying(),
				player.isUnderWater(),
				player.isInWater(),
				player.isSwimming(),
				player.horizontalCollision,
				player.minorHorizontalCollision);
		return SprintPredictor.predict(state);
	}

	private static void clearPending() {
		PendingVelocity pending = pendingVelocity;
		pendingVelocity = null;

		if (pending != null) {
			DETECTOR.finishVelocity(pending.stamp);
		}
	}

	private static void processResolvedHit(Minecraft mc, JumpResetSettings cfg, LocalPlayer player, HitStamp s,
			double vx, double vy, double vz, double appliedMs, long tickAtApply, long targetTick, int pendingTicksAtApply,
			double msPerTick, boolean onGround, boolean sprinting, boolean sprintingResuming,
			boolean damagePendingOnGameThread) {
		if (s.reason() == HitStamp.Reason.NOT_A_HIT) {
			return;
		}

		TickClock clock = VirtualKeyboard.clock();
		JumpResetAttempt a = new JumpResetAttempt(nextId++);
		a.hitReason = s.reason();
		a.attackerId = s.attackerId();
		// Resolved before the checks so that every skip line names the attacker.
		Entity entity = a.attackerId >= 0 && mc.level != null ? mc.level.getEntity(a.attackerId) : null;

		if (entity != null) {
			a.attackerName = entity.getName().getString();
		}

		a.soundX = s.soundX();
		a.soundY = s.soundY();
		a.soundZ = s.soundZ();
		a.soundMs = toMs(s.soundNanos());
		a.damageMs = toMs(s.damageNanos());
		a.hurtMs = toMs(s.hurtNanos());
		a.velocityMs = toMs(s.velocityNanos());
		a.appliedMs = appliedMs;
		a.tickAtApply = tickAtApply;
		a.pendingTicksAtApply = pendingTicksAtApply;
		a.msPerTick = msPerTick;
		a.vx = vx;
		a.vy = vy;
		a.vz = vz;
		a.onGround = onGround;
		a.sprinting = sprinting;
		a.sprintingResuming = sprintingResuming;
		a.attemptChance = cfg.attemptChance();
		a.successChance = cfg.successChance();
		a.lateMinMs = cfg.lateMinMs();
		a.lateMaxMs = cfg.lateMaxMs();

		if (!s.sprintHit()) {
			skip(a, "not a sprint hit: " + s.reason().description());
			return;
		}

		JumpResetAttempt running = active;

		if (running != null) {
			skip(a, "a jump reset is already running (#" + running.id + ")");
			return;
		}

		if (!a.onGround) {
			skip(a, "already in the air");
			return;
		}

		if (a.vy <= 0) {
			skip(a, String.format(Locale.ROOT, "the knockback did not launch the bot (vy %.3f)", a.vy));
			return;
		}

		if (!a.sprinting) {
			skip(a, "not sprinting");
			return;
		}

		if (!(entity instanceof Player attacker) || attacker.isDeadOrDying()) {
			skip(a, "attacker #" + a.attackerId + " not found, not a player or dead");
			return;
		}

		// If DamageEvent arrived after velocity on the network thread and has not yet been applied on the game thread
		// (resolved at onTickStart), let BotTarget acquire the attacker if no target is currently set.
		if (damagePendingOnGameThread) {
			BotTarget.onDamageFrom(attacker);
		}

		// Only the target's hits (a player who hits a bot without a target became the target at the damage event).
		if (!BotTarget.isTarget(attacker)) {
			skip(a, "not the target (" + BotTarget.describe() + ")");
			return;
		}

		// Measured for every hit from a player (for the log); it only skips the hit further down, if skipStunHits is on.
		Vec3 eye = player.getEyePosition();
		AABB box = attacker.getBoundingBox();
		measureReach(a, player, eye, box.inflate(attacker.getPickRadius()), cfg.stunHitDistance());

		Vec3 attackerPos = attacker.position();

		if (!checkKnockbackSound(mc, cfg, player, attacker, attackerPos, s, a)) {
			return;
		}

		double fovDeg = computeFovDeg(mc, cfg, player);
		double aspect = computeAspect(mc, cfg);
		FrustumCheck.Result fov = FrustumCheck.test(eye.x, eye.y, eye.z, player.getYRot(), player.getXRot(), fovDeg, aspect,
				box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
		a.fovChecked = true;
		a.fovVisible = fov.visible();
		a.fovPlane = fov.failedPlane();
		a.fovAngleDeg = fov.angleToCenterDeg();
		a.fovYawOffsetDeg = fov.yawOffsetDeg();
		a.fovDeg = fovDeg;
		a.aspect = aspect;

		ApproachTracker.Score approach = APPROACH_TRACKER.evaluate(attacker.getId(), clock.currentTick(), attackerPos.x,
				attackerPos.z, player.getX(), player.getZ(), fov.visible(), fov.yawOffsetDeg());
		RhythmTracker.Score rhythm = RHYTHM_TRACKER.recordHit(attacker.getId(), Util.getNanos() / 1e6);
		double visFactor = fov.visible() ? Math.min(1.0, approach.visibleTicks() / 6.0) : 0.0;
		PredictiveModifier.Effective eff = PredictiveModifier.compute(cfg, approach.predictability(), visFactor, rhythm);
		a.predictChecked = true;
		a.predictiveApplied = eff.applied();
		a.predictability = eff.predictability();
		a.predictLabel = rhythm.baitSeverity() >= 0.35 ? "delay-bait" : approach.label();
		a.predictLatDegPerTick = approach.lateralDegPerTick();
		a.predictOscDegPerTick = approach.oscillationDegPerTick();
		a.predictReversals = approach.reversals();
		a.predictVisibleTicks = approach.visibleTicks();
		a.baseSuccessChance = eff.baseSuccessChance();
		a.successChance = eff.effectiveSuccessChance();
		a.lateMinMs = eff.effectiveLateMinMs();
		a.lateMaxMs = eff.effectiveLateMaxMs();
		a.rhythmChecked = true;
		a.rhythmLabel = rhythm.label();
		a.rhythmIntervalMs = rhythm.intervalMs();
		a.rhythmExpectedMs = rhythm.expectedIntervalMs();
		a.rhythmHesitationMs = rhythm.hesitationMs();
		a.rhythmBaitSeverity = rhythm.baitSeverity();

		if (!fov.visible()) {
			skip(a, String.format(Locale.ROOT, "attacker outside the FOV (plane %s, %.1f deg off centre)", fov.failedPlane(),
					fov.angleToCenterDeg()));
			return;
		}

		if (cfg.useLineOfSight()) {
			a.losChecked = true;
			a.losClear = player.hasLineOfSight(attacker);

			if (!a.losClear) {
				skip(a, "no line of sight to the attacker");
				return;
			}
		}

		if (cfg.skipStunHits() && a.stunHit()) {
			a.stunSkipped = true;
			skip(a, stunReason(a));
			return;
		}

		// Determine the target tick's boundary: either we are before START_CLIENT_TICK (nextTickIndex == targetTick)
		// or we are resolving a pending velocity inside START_CLIENT_TICK of targetTick itself (before key delivery).
		boolean inTargetTickStart = VirtualKeyboard.inTickStart() && clock.currentTick() == targetTick;
		double boundaryMs;

		if (inTargetTickStart) {
			boundaryMs = clock.currentBoundary();
		} else if (clock.nextTickIndex() == targetTick) {
			boundaryMs = clock.nextTickBoundary();
		} else {
			skip(a, "target tick " + targetTick + " already passed before follow-up packets arrived");
			return;
		}

		// Every check passed: roll whether to attempt at all, then whether the attempt is on time or a little late.
		totalEligible++;
		a.attemptRoll = RANDOM.nextDouble();

		if (a.attemptRoll >= a.attemptChance) {
			skip(a, String.format(Locale.ROOT, "attempt roll %.4f >= %.2f", a.attemptRoll, a.attemptChance));
			return;
		}

		a.successRoll = RANDOM.nextDouble();
		a.plannedLate = a.successRoll >= a.successChance;
		PressHandle handle = null;

		if (a.plannedLate) {
			// Planned and pressed when the target tick starts (pressLate); if we are already in onTickStart of
			// targetTick, onTickStart calls pressLate right after tryResolvePending returns.
			a.targetTick = targetTick;
			a.boundaryMs = boundaryMs;
			a.mode = JumpPlanner.Mode.LATE;
		} else {
			JumpPlanner.Plan p = JumpPlanner.plan(s.velocityNanos(), Util.getMillis(), targetTick, boundaryMs,
					clock.msPerTick(), cfg.holdMinMs(), cfg.holdMaxMs(), cfg.extraMarginMs(), RANDOM);
			applyPlan(a, p);
			// Forced into the target tick if its moment already passed.
			handle = Keys.pressAt(GameKeys.jump(), p.pressAtMs(), p.holdMs(),
					PressOpts.owner(OWNER).seenByTick(p.targetTick()).repeat(false));
		}

		active = a;
		activeHandle = handle;
		activePlayer = player;
		activeArrivalNanos = s.velocityNanos();
		inFirstJump = false;
	}

	/**
	 * Verifies that the knockback sound belonged to {@code attacker}'s hit on {@code player} (supports both positional
	 * {@code ClientboundSoundPacket} and entity-attached {@code ClientboundSoundEntityPacket}, and rejects a sound
	 * claimed by another attack that is closer to that attack's cause than to {@code attacker}).
	 */
	private static boolean checkKnockbackSound(Minecraft mc, JumpResetSettings cfg, LocalPlayer player, Player attacker,
			Vec3 attackerPos, HitStamp s, JumpResetAttempt a) {
		// If the attacker already damaged another entity right after this knockback sound, this sound belonged to that
		// other hit (e.g. attacker sprint-hit a third player, then critted or spam-hit the bot within the burst window).
		if (s.soundOtherCauseId() == attacker.getId()) {
			a.hitReason = HitStamp.Reason.NO_KNOCKBACK_SOUND;
			skip(a, "not a sprint hit: knockback sound belonged to attacker's hit on entity #" + s.soundOtherEntityId());
			return false;
		}

		if (s.soundEntityId() >= 0) {
			if ((s.soundOtherCauseId() >= 0 && s.soundEntityId() == s.soundOtherCauseId())
					|| (s.soundOtherEntityId() >= 0 && s.soundEntityId() == s.soundOtherEntityId())) {
				a.hitReason = HitStamp.Reason.NO_KNOCKBACK_SOUND;
				skip(a, "not a sprint hit: entity knockback sound belonged to another attack (#" + s.soundOtherCauseId() + ")");
				return false;
			}

			Entity soundEntity = mc.level != null ? mc.level.getEntity(s.soundEntityId()) : null;

			if (soundEntity != null) {
				Vec3 sp = soundEntity.position();
				a.soundX = sp.x;
				a.soundY = sp.y;
				a.soundZ = sp.z;
				a.soundToAttacker = sp.distanceTo(attackerPos);
			}

			// Entity-attached sound on the attacker or directly on the bot itself is valid even across ping desync.
			if (s.soundEntityId() == attacker.getId() || s.soundEntityId() == player.getId()) {
				return true;
			}

			if (soundEntity != null && s.soundOtherCauseId() >= 0 && mc.level != null) {
				Entity otherCause = mc.level.getEntity(s.soundOtherCauseId());

				if (otherCause != null) {
					double soundToOther = otherCause.position().distanceTo(soundEntity.position());

					if (soundToOther + OTHER_CAUSE_SOUND_MARGIN < a.soundToAttacker) {
						a.hitReason = HitStamp.Reason.NO_KNOCKBACK_SOUND;
						skip(a, String.format(Locale.ROOT,
								"not a sprint hit: entity knockback sound belonged to %s #%d (%.2f blocks vs %.2f from attacker)",
								otherCause.getName().getString(), otherCause.getId(), soundToOther, a.soundToAttacker));
						return false;
					}
				}
			}

			if (!(a.soundToAttacker <= cfg.soundMaxDistance())) {
				skip(a, String.format(Locale.ROOT, "knockback sound %.2f blocks from the attacker (max %.2f)",
						a.soundToAttacker, cfg.soundMaxDistance()));
				return false;
			}

			return true;
		}

		a.soundToAttacker = Math.sqrt(Math.pow(attackerPos.x - a.soundX, 2) + Math.pow(attackerPos.y - a.soundY, 2)
				+ Math.pow(attackerPos.z - a.soundZ, 2));

		if (s.soundOtherCauseId() >= 0 && mc.level != null) {
			Entity otherCause = mc.level.getEntity(s.soundOtherCauseId());

			if (otherCause != null) {
				double soundToOther = otherCause.position().distanceTo(new Vec3(a.soundX, a.soundY, a.soundZ));

				if (soundToOther + OTHER_CAUSE_SOUND_MARGIN < a.soundToAttacker) {
					a.hitReason = HitStamp.Reason.NO_KNOCKBACK_SOUND;
					skip(a, String.format(Locale.ROOT,
							"not a sprint hit: knockback sound belonged to %s #%d (%.2f blocks vs %.2f from attacker)",
							otherCause.getName().getString(), otherCause.getId(), soundToOther, a.soundToAttacker));
					return false;
				}
			}
		}

		if (!(a.soundToAttacker <= cfg.soundMaxDistance())) {
			skip(a, String.format(Locale.ROOT, "knockback sound %.2f blocks from the attacker (max %.2f)", a.soundToAttacker,
					cfg.soundMaxDistance()));
			return false;
		}

		return true;
	}

	/**
	 * The stun-hit check: could the bot hit the attacker back right now with perfect aim? Uses the attacker's hitbox where
	 * this client shows it (ping and interpolation delay included: that is what the bot can aim at) and the bot's eye
	 * before the knockback moves it, which is the best moment it gets. The reach is the stun-hit distance setting, capped
	 * at the bot's real reach (the entity interaction range, 3.0 in survival). See {@link ReachCheck}.
	 */
	private static void measureReach(JumpResetAttempt a, LocalPlayer player, Vec3 eye, AABB hitbox, double distance) {
		double reach = Math.min(distance, player.entityInteractionRange());
		ReachCheck.Result result = reachFrom(player.level(), player, eye, hitbox, reach);
		a.reachChecked = true;
		a.reachVerdict = result.verdict();
		a.reachDistance = result.distance();
		a.reach = result.reach();
		a.reachAimDistance = result.aimDistance();
		a.reachRays = result.raysTried();
	}

	/**
	 * {@link ReachCheck} against this level's blocks: block outlines, no fluids, like the attack's block raycast
	 * (Entity.pick). Public for the self-test.
	 */
	public static ReachCheck.Result reachFrom(Level level, Entity viewer, Vec3 eye, AABB hitbox, double reach) {
		ReachCheck.BlockRay blocks = (x, y, z) -> {
			BlockHitResult hit = level.clip(new ClipContext(eye, new Vec3(x, y, z), ClipContext.Block.OUTLINE,
					ClipContext.Fluid.NONE, viewer));
			return hit.getType() == HitResult.Type.MISS ? Double.POSITIVE_INFINITY : hit.getLocation().distanceTo(eye);
		};
		return ReachCheck.test(eye.x, eye.y, eye.z, hitbox.minX, hitbox.minY, hitbox.minZ, hitbox.maxX, hitbox.maxY,
				hitbox.maxZ, reach, blocks);
	}

	static String stunReason(JumpResetAttempt a) {
		if (a.reachVerdict == ReachCheck.Verdict.BLOCKED) {
			return String.format(Locale.ROOT,
					"stun hit: blocks stop every aim line to the attacker (hitbox %.2f blocks away, stun-hit distance %.2f)",
					a.reachDistance, a.reach);
		}

		return String.format(Locale.ROOT, "stun hit: attacker's hitbox %.2f blocks away, beyond the stun-hit distance %.2f",
				a.reachDistance, a.reach);
	}

	private static double toMs(long nanos) {
		return nanos == HitStamp.NOT_SEEN ? Double.NaN : nanos / 1e6;
	}

	// ---------------------------------------------------------------- keyboard and jump hooks

	private static void onDeviceEvent(InputScheduler.DeviceEvent event) {
		JumpResetAttempt a = active;
		PressHandle handle = activeHandle;

		if (a == null || handle == null || event.handle() != handle) {
			return;
		}

		double now = Util.getNanos() / 1e6;

		if (event.action() == InputScheduler.Action.PRESS) {
			a.downMs = handle.downMs();
			a.downDeliveredMs = now;
			a.downTick = event.tick();
			a.downForced = event.forced();
			a.downAtTickStart = event.atTickStart();
			a.downLate = event.late();
		} else if (event.action() == InputScheduler.Action.RELEASE) {
			a.upMs = event.timeMs();
			a.upDeliveredMs = now;
			a.upTick = event.tick();
		}
	}

	public static void onJumpFromGround(LivingEntity entity, boolean head) {
		JumpResetAttempt a = active;

		if (a == null || entity != Minecraft.getInstance().player) {
			return;
		}

		try {
			if (head) {
				if (a.jumpTick != -1) {
					inFirstJump = false;
					return;
				}

				inFirstJump = true;
				long tick = VirtualKeyboard.clock().currentTick();
				Vec3 motion = entity.getDeltaMovement();
				a.jumpTick = tick;
				a.jumpMs = Util.getNanos() / 1e6;
				a.jumpVyBefore = motion.y;
				a.jumpOnGround = entity.onGround();
				a.jumpSprinting = entity.isSprinting();
				a.jumpNoJumpDelay = ((LivingEntityAccessor) entity).mymod$getNoJumpDelay();
				vx0 = motion.x;
				vz0 = motion.z;

				if (a.result == JumpResetAttempt.Result.MISS) {
					a.result = JumpResetAttempt.Result.WRONG_TICK;
					a.reason = "jumped on tick " + tick + " instead of tick " + a.targetTick;
				}
			} else if (inFirstJump) {
				inFirstJump = false;
				Vec3 motion = entity.getDeltaMovement();
				a.jumpVyAfter = motion.y;
				a.jumpBoost = Math.hypot(motion.x - vx0, motion.z - vz0);
			}
		} catch (Throwable t) {
			gameWarning(t);
		}
	}

	// ---------------------------------------------------------------- finishing

	private static void clearActive() {
		active = null;
		activeHandle = null;
		activePlayer = null;
		inFirstJump = false;
	}

	private static void finish(JumpResetAttempt a) {
		clearActive();
		totalAttempts++;

		switch (a.result) {
			case OK -> totalOk++;
			case LATE -> totalLate++;
			default -> totalOther++;
		}

		a.totalEligible = totalEligible;
		a.totalAttempts = totalAttempts;
		a.totalOk = totalOk;
		a.totalLate = totalLate;
		a.totalOther = totalOther;
		JumpResetLog current = log;

		if (current != null) {
			current.attempt(a, settings.logToFile());
		}

		if (settings.logToChat()) {
			chat(JumpResetLog.chatLine(a));
		}

		notifyListeners(a);
	}

	private static void abort(String reason) {
		JumpResetAttempt a = active;

		if (a == null) {
			return;
		}

		if (a.result == JumpResetAttempt.Result.PENDING) {
			a.result = JumpResetAttempt.Result.ABORTED;
			a.reason = reason;
		} else {
			// The target tick already gave its verdict: keep it, note why the release was not seen.
			a.reason = (a.reason.isEmpty() ? "" : a.reason + "; ") + reason + " before the release";
		}

		Keys.cancelAll(OWNER);
		finish(a);
	}

	/** The bot was switched off: stop a running jump reset and let go of its key. */
	public static void onBotTurnedOff() {
		try {
			clearPending();
			abort("the bot was turned off");
			Keys.cancelAll(OWNER);
		} catch (Throwable t) {
			gameWarning(t);
			clearActive();
		}
	}

	/** Writes a plain line to the jump-reset log (console, and the file if logToFile), and to chat if logToChat. */
	public static void note(String line) {
		JumpResetSettings cfg = settings;
		JumpResetLog current = log;

		if (current != null) {
			current.note(line, cfg.logToFile());
		} else {
			MyModClient.LOGGER.info(line);
		}

		if (cfg.logToChat()) {
			chat(line);
		}
	}

	private static void skip(JumpResetAttempt a, String reason) {
		a.result = JumpResetAttempt.Result.SKIPPED;
		a.reason = reason;

		if (settings.logRejections()) {
			JumpResetLog current = log;

			if (current != null) {
				current.skip(a, settings.logToFile());
			}

			if (settings.logToChat()) {
				chat(JumpResetLog.chatLine(a));
			}
		}

		notifyListeners(a);
	}

	private static void chat(String line) {
		LocalPlayer player = Minecraft.getInstance().player;

		if (player != null) {
			player.displayClientMessage(Component.literal(line), false);
		}
	}

	private static void notifyListeners(JumpResetAttempt a) {
		for (Consumer<JumpResetAttempt> listener : FINISH_LISTENERS) {
			try {
				listener.accept(a);
			} catch (Throwable t) {
				gameWarning(t);
			}
		}
	}

	private static void gameWarning(Throwable t) {
		if (!gameWarned) {
			gameWarned = true;
			MyModClient.LOGGER.warn("Jump reset failed (further failures are not logged)", t);
		}
	}
}
