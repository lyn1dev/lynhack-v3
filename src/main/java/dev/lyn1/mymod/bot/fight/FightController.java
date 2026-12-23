package dev.lyn1.mymod.bot.fight;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Random;
import java.util.function.Supplier;

import dev.lyn1.mymod.MyModClient;
import dev.lyn1.mymod.bot.PvpBot;
import dev.lyn1.mymod.bot.fight.FightRules.BotState;
import dev.lyn1.mymod.bot.fight.FightRules.HitType;
import dev.lyn1.mymod.bot.jumpreset.ApproachTracker;
import dev.lyn1.mymod.bot.jumpreset.JumpResetController;
import dev.lyn1.mymod.bot.target.BotTarget;
import dev.lyn1.mymod.input.GameKeys;
import dev.lyn1.mymod.input.Keys;
import dev.lyn1.mymod.input.PressHandle;
import dev.lyn1.mymod.input.PressOpts;
import dev.lyn1.mymod.input.VirtualKeyboard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import org.jspecify.annotations.Nullable;

/**
 * Fights back: sprint hits and crits on the target, with human reaction times and rare reach-sense misses.
 *
 * <p>Runs at the end of every client tick, after the tick has moved everything. A click pressed now is read at the
 * start of the next tick, before anything moves, so what is checked here is what the attack will see: the crosshair
 * ray ({@code LocalPlayer.raycastHitResult}, exactly what the game's own pick uses), the attack charge, the server's
 * view of the bot's sprint ({@link ServerSprintMirror}), the vertical velocity and fall distance.
 *
 * <p>Targeting: with no target, the first player under the crosshair while a hit is possible gets attacked, and the
 * attack makes it the target ({@link BotTarget#onBotAttack}). With a target, the bot only clicks when the crosshair is
 * on the target; it never switches by itself.
 *
 * <p>Game thread only.
 */
public final class FightController {
	public static final String OWNER = "fight";

	private static final Random RANDOM = new Random();
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

	private static Supplier<FightSettings> settingsSource = () -> FightSettings.DEFAULTS;
	private static @Nullable PressHandle pending;
	private static @Nullable String pendingDesc;
	private static boolean pendingAttacked;
	private static int hittableIdLastTick = -1;
	private static int bandRolledId = -1;
	/** Entity id of the player the bot last landed a hit on, or -1: the first hit on the target is still to come. */
	private static int landedOnId = -1;
	/** The planned click whose conditions are being held (its press is {@link #pending}, still scheduled). */
	private static @Nullable Hold hold;
	private static @Nullable BufferedWriter fileLog;
	private static boolean fileLogFailed;

	/** Counters for the self-test. */
	private static int clicks;
	private static int attacks;
	private static int holdsBroken;
	private static @Nullable HitType lastClickType;
	private static @Nullable String lastAttackLine;

	private FightController() {
	}

	public static void init(Supplier<FightSettings> settings) {
		settingsSource = settings;
		ClientTickEvents.END_CLIENT_TICK.register(FightController::onTickEnd);
		VirtualKeyboard.addFrameListener(FightController::onFrame);
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
			onBotTurnedOff();
			ServerSprintMirror.reset();
		}));
	}

	/** Caps Lock off: drop the pending click. */
	public static void onBotTurnedOff() {
		Keys.cancelAll(OWNER);
		hold = null;
		pending = null;
		pendingDesc = null;
		hittableIdLastTick = -1;
		bandRolledId = -1;
		landedOnId = -1;
	}

	private static void onTickEnd(Minecraft mc) {
		try {
			check(mc, true);
		} catch (Throwable t) {
			MyModClient.LOGGER.warn("Fight controller failed", t);
		}
	}

	private static void onFrame(long frameMs, int dueTicks) {
		try {
			check(Minecraft.getInstance(), false);
		} catch (Throwable t) {
			MyModClient.LOGGER.warn("Fight controller failed (frame)", t);
		}
	}

	/** A planned click whose press has not gone down yet: the conditions must keep holding until it does. */
	private record Hold(HitType type, int entityId, boolean nearMiss, FightRules.CommitPlan plan, long reactionMs,
			String desc) {
	}

	/** What the bot sees right now. */
	private record Observation(@Nullable Player target, boolean firstHit, HitResult ray, @Nullable Player hittable,
			boolean wasHittable, BotState state, @Nullable HitType type) {
	}

	/**
	 * Runs at every frame start (after the keyboard handed this frame's due input to the game) and at every tick end.
	 * Keeps a planned click alive only while its conditions hold, and plans a new one when they come true.
	 */
	private static void check(Minecraft mc, boolean tickEnd) {
		finishPending();
		FightSettings cfg = settingsSource.get().sanitized();
		LocalPlayer p = mc.player;

		if (p == null || mc.level == null || !PvpBot.enabled() || !cfg.enabled() || !p.isAlive() || p.isSpectator()
				|| mc.screen != null || mc.getOverlay() != null || mc.isPaused()) {
			if (tickEnd) {
				hittableIdLastTick = -1;
			}

			bandRolledId = -1;

			// A virtual mouse click with a screen open would click the screen (death screen, chat, inventory).
			if (hold != null) {
				breakHold(cfg, "the bot cannot attack right now");
			}

			return;
		}

		Observation o = observe(mc, p, cfg, tickEnd);

		if (pending != null) {
			if (hold == null || pending.state() != PressHandle.State.SCHEDULED) {
				return; // committed: the click is down (or done), nothing can stop it now
			}

			String broken = brokenReason(mc, p, cfg, o, hold);

			if (broken == null) {
				return;
			}

			breakHold(cfg, broken);
		}

		if (o.hittable() != null) {
			bandRolledId = -1;

			if (o.type() != null) {
				double predictability = predictability(p, o.hittable());
				boolean steady = FightRules.steadyEntry(true, o.wasHittable(), predictability);
				long reaction = FightRules.reactionMs(o.type(), steady, predictability, cfg, RANDOM::nextDouble);
				plan(cfg, p, o.hittable(), o.type(), false, reaction, String.format(Locale.ROOT,
						"%s%s, predictability %.2f", o.firstHit() ? "FIRST HIT, " : "",
						steady ? "steady entry" : o.wasHittable() ? "already in reach" : "entered reach", predictability),
						eyeDistance(p, o.hittable()));
			}

			return;
		}

		// Reach sense: the target is just outside reach, but muscle memory says it is hittable.
		if (o.ray() instanceof EntityHitResult || cfg.missChance() <= 0.0 || cfg.missBand() <= 0.0) {
			bandRolledId = -1;
			return;
		}

		double reach = p.entityInteractionRange();
		NearMiss near = nearMiss(mc, p, o.target(), reach, cfg.missBand());

		if (near == null) {
			bandRolledId = -1;
			return;
		}

		if (o.type() == null || bandRolledId == near.player.getId()) {
			return;
		}

		bandRolledId = near.player.getId();

		if (RANDOM.nextDouble() >= cfg.missChance()) {
			log(cfg, String.format(Locale.ROOT, "[Fight] %s just out of reach (%.2f), held the %s (miss roll passed)",
					near.player.getName().getString(), near.distance, o.type().label()));
			return;
		}

		double predictability = predictability(p, near.player);
		boolean steady = predictability >= FightRules.STEADY_PREDICTABILITY;
		long reaction = FightRules.reactionMs(o.type(), steady, predictability, cfg, RANDOM::nextDouble);
		plan(cfg, p, near.player, o.type(), true, reaction, String.format(Locale.ROOT,
				"REACH-SENSE MISS: %.2f blocks, %.2f past reach", near.distance, near.distance - reach), near.distance);
	}

	private static Observation observe(Minecraft mc, LocalPlayer p, FightSettings cfg, boolean tickEnd) {
		Player target = BotTarget.target();

		// First hit: armed with no target, a new target (landedOnId is another player), or the target far away.
		if (target == null || hitboxDistance(p, target) > cfg.firstHitDistance()) {
			landedOnId = -1;
		}

		boolean firstHit = target == null || landedOnId != target.getId();
		Entity camera = mc.getCameraEntity() != null ? mc.getCameraEntity() : p;
		HitResult ray = p.raycastHitResult(1.0F, camera);
		Player onCrosshair = ray instanceof EntityHitResult ehr && ehr.getEntity() instanceof Player hp
				&& isOpponent(p, hp) ? hp : null;
		Player hittable = onCrosshair != null && (target == null || onCrosshair == target) ? onCrosshair : null;
		boolean wasHittable = hittable != null && hittable.getId() == hittableIdLastTick;

		if (tickEnd) {
			hittableIdLastTick = hittable != null ? hittable.getId() : -1;
		}

		BotState state = new BotState(ServerSprintMirror.serverSprinting(p), p.getAttackStrengthScale(0.5F),
				p.onGround(), p.getDeltaMovement().y, p.fallDistance,
				p.onClimbable() || p.isInWater() || p.isMobilityRestricted() || p.isPassenger(), firstHit);
		return new Observation(target, firstHit, ray, hittable, wasHittable, state, FightRules.hitType(state, cfg));
	}

	/** Why a planned click's conditions stopped holding, or null if they still hold. */
	private static @Nullable String brokenReason(Minecraft mc, LocalPlayer p, FightSettings cfg, Observation o, Hold h) {
		if (o.type() != h.type()) {
			String why = FightRules.noHitReason(o.state(), cfg);
			return o.type() == null ? "no " + h.type().label() + " any more: " + why
					: "the hit type changed to " + o.type().label();
		}

		if (o.hittable() != null && o.hittable().getId() == h.entityId()) {
			return null;
		}

		if (h.nearMiss() && !(o.ray() instanceof EntityHitResult)) {
			NearMiss near = nearMiss(mc, p, o.target(), p.entityInteractionRange(), cfg.missBand());

			if (near != null && near.player.getId() == h.entityId()) {
				return null;
			}

			return "the target left the reach-sense band";
		}

		return o.ray() instanceof EntityHitResult ? "the crosshair moved to another entity"
				: "the crosshair left the target";
	}

	private static void breakHold(FightSettings cfg, String reason) {
		Hold h = hold;
		PressHandle press = pending;

		if (press != null && press.state() == PressHandle.State.SCHEDULED) {
			press.cancel();
		}

		hold = null;
		pending = null;
		pendingDesc = null;

		if (h != null) {
			holdsBroken++;
			log(cfg, String.format(Locale.ROOT, "[Fight] hold broken at ms %d of the tick (%s): %s", msInTick(Keys.now()),
					reason, h.desc()));
		}
	}

	private record NearMiss(Player player, double distance) {
	}

	/**
	 * The player (the target, or with no target any opponent) whose hitbox the look ray enters just past reach, with
	 * no block in front.
	 */
	private static @Nullable NearMiss nearMiss(Minecraft mc, LocalPlayer p, @Nullable Player target, double reach,
			double band) {
		Vec3 eye = p.getEyePosition(1.0F);
		Vec3 end = eye.add(p.getViewVector(1.0F).scale(reach + band));
		List<? extends Player> candidates = target != null ? List.of(target) : mc.level.players();
		Player best = null;
		Vec3 bestPoint = null;
		double bestDist = Double.MAX_VALUE;

		for (Player other : candidates) {
			if (!isOpponent(p, other)) {
				continue;
			}

			Optional<Vec3> hit = other.getBoundingBox().inflate(other.getPickRadius()).clip(eye, end);

			if (hit.isEmpty()) {
				continue;
			}

			double d = eye.distanceTo(hit.get());

			if (d < bestDist) {
				best = other;
				bestPoint = hit.get();
				bestDist = d;
			}
		}

		if (best == null || !FightRules.inMissBand(bestDist, reach, band)) {
			return null;
		}

		HitResult block = mc.level.clip(new ClipContext(eye, bestPoint, ClipContext.Block.OUTLINE,
				ClipContext.Fluid.NONE, p));

		if (block.getType() != HitResult.Type.MISS && eye.distanceToSqr(block.getLocation()) < bestDist * bestDist) {
			return null;
		}

		return new NearMiss(best, bestDist);
	}

	private static boolean isOpponent(LocalPlayer self, Player other) {
		return other != self && other.isAlive() && !other.isSpectator() && other.isAttackable();
	}

	private static double predictability(LocalPlayer p, Player other) {
		double yawTo = Math.toDegrees(Math.atan2(other.getZ() - p.getZ(), other.getX() - p.getX())) - 90.0;
		double yawOffset = Mth.wrapDegrees(yawTo - p.getYRot());
		ApproachTracker.Score score = JumpResetController.approachTracker().evaluate(other.getId(),
				VirtualKeyboard.clock().currentTick(), other.getX(), other.getZ(), p.getX(), p.getZ(), true, yawOffset);
		return score.predictability();
	}

	/** Bot's eye to the nearest point of the other player's hitbox. */
	private static double hitboxDistance(LocalPlayer p, Player other) {
		Vec3 eye = p.getEyePosition(1.0F);
		var box = other.getBoundingBox();
		double dx = Math.max(Math.max(box.minX - eye.x, 0.0), eye.x - box.maxX);
		double dy = Math.max(Math.max(box.minY - eye.y, 0.0), eye.y - box.maxY);
		double dz = Math.max(Math.max(box.minZ - eye.z, 0.0), eye.z - box.maxZ);
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	private static double eyeDistance(LocalPlayer p, Player other) {
		Vec3 eye = p.getEyePosition(1.0F);
		Optional<Vec3> hit = other.getBoundingBox().clip(eye, eye.add(p.getViewVector(1.0F).scale(8.0)));
		return hit.map(eye::distanceTo).orElse(Double.NaN);
	}

	/** Milliseconds since the start of the tick interval containing {@code timeMs} (0 to 49 at 20 TPS). */
	private static long msInTick(long timeMs) {
		double next = Keys.nextTickBoundaryMs();
		double per = Keys.msPerTick();

		if (!Double.isFinite(next) || !(per > 0.0)) {
			return -1;
		}

		double start = next - per;

		while (timeMs < start) {
			start -= per;
		}

		while (timeMs >= start + per) {
			start += per;
		}

		return (long) Math.floor(timeMs - start);
	}

	/**
	 * Plans a click: the conditions came true now, the bot reacts after {@code reactionMs}, then sends the click at a
	 * random time between 1 ms after that and the last ms before the tick that reads it, weighted toward the end. The
	 * press waits in the keyboard until then; {@link #check} cancels it if the conditions stop holding first.
	 */
	private static void plan(FightSettings cfg, LocalPlayer p, Player other, HitType type, boolean nearMiss,
			long reactionMs, String why, double distance) {
		long now = Keys.now();
		FightRules.CommitPlan plan = FightRules.planCommit(now, reactionMs, Keys.nextTickBoundaryMs(), Keys.msPerTick(),
				RANDOM.nextDouble());

		if (plan == null) {
			return;
		}

		long holdMs = FightRules.uniform(cfg.holdMinMs(), cfg.holdMaxMs(), RANDOM::nextDouble);
		long ticksAhead = Math.round((plan.boundaryMs() - Keys.nextTickBoundaryMs()) / Keys.msPerTick());
		String desc = String.format(Locale.ROOT,
				"%s -> %s (true at ms %d, reaction %d ms, send at ms %d%s, held %d ms; %s, dist %.2f, charge %.0f%%%s)",
				type.label(), other.getName().getString(), msInTick(now), reactionMs, msInTick(plan.commitMs()),
				ticksAhead > 0 ? " of tick +" + ticksAhead : "", plan.commitMs() - now, why, distance,
				p.getAttackStrengthScale(0.5F) * 100.0, BotTarget.target() == null ? ", no target yet" : "");
		pendingAttacked = false;
		pendingDesc = desc;
		hold = new Hold(type, other.getId(), nearMiss, plan, reactionMs, desc);
		pending = Keys.pressAt(GameKeys.attack(), plan.commitMs(), holdMs,
				PressOpts.owner(OWNER).repeat(false).retrigger(true).onDown(h -> onClickDown(h, type, desc)));
	}

	/** The press went down: the click is committed (the game reads it at the next tick start). */
	private static void onClickDown(PressHandle h, HitType type, String desc) {
		if (h != pending) {
			return;
		}

		hold = null;
		clicks++;
		lastClickType = type;
		log(settingsSource.get().sanitized(), "[Fight] click: " + desc);
	}

	/** After a click is released: log a whiff if no attack was sent while it was down. */
	private static void finishPending() {
		PressHandle h = pending;

		if (h == null || !h.isFinished()) {
			return;
		}

		if (!pendingAttacked && h.state() == PressHandle.State.RELEASED) {
			log(settingsSource.get().sanitized(), "[Fight] whiffed (no entity under the crosshair when the click was read): "
					+ pendingDesc);
		}

		hold = null;
		pending = null;
		pendingDesc = null;
	}

	/**
	 * Called before the client sends any melee attack (bot click or manual). Updates the sprint mirror and logs what
	 * the server will make of the hit.
	 */
	public static void onAttack(Player attacker, Entity target) {
		try {
			handleAttack(attacker, target);
		} catch (Throwable t) {
			MyModClient.LOGGER.warn("Fight attack hook failed", t);
		}
	}

	private static void handleAttack(Player attacker, Entity target) {
		Minecraft mc = Minecraft.getInstance();

		if (attacker != mc.player) {
			return;
		}

		LocalPlayer p = mc.player;
		boolean serverSprint = ServerSprintMirror.serverSprinting(p);
		float charge = p.getAttackStrengthScale(0.5F);
		boolean full = FightRules.fullyCharged(charge);
		boolean sprintHit = ServerSprintMirror.onAttack(attacker, target);
		boolean crit = full && !serverSprint && p.fallDistance > 0.0 && !p.onGround() && !p.onClimbable()
				&& !p.isInWater() && !p.isMobilityRestricted() && !p.isPassenger();
		String kind = sprintHit ? "SPRINT HIT" : crit ? "CRIT" : full ? "normal hit" : "weak hit";
		boolean byBot = pending != null && pending.isDown();

		if (byBot) {
			pendingAttacked = true;
		}

		boolean wasFirstHit = target instanceof Player && landedOnId != target.getId();

		if (target instanceof Player) {
			landedOnId = target.getId();
		}

		attacks++;
		lastAttackLine = String.format(Locale.ROOT, "[Fight] %s %s on %s (charge %.0f%%, server sprint %s%s, vy %.3f, "
				+ "fell %.2f)%s", byBot ? "bot" : "manual", kind, target.getName().getString(), charge * 100.0,
				serverSprint ? "on" : "off", p.isSprinting() && !serverSprint ? " - DESYNCED" : "",
				p.getDeltaMovement().y, p.fallDistance, sprintHit ? " -> server sprint now off (desync until W tap)" : "")
				+ (wasFirstHit ? " [first hit]" : "");
		log(settingsSource.get().sanitized(), lastAttackLine);
	}

	private static void log(FightSettings cfg, String line) {
		MyModClient.LOGGER.info(line);

		if (cfg.logToChat()) {
			Minecraft mc = Minecraft.getInstance();

			if (mc.player != null) {
				mc.player.displayClientMessage(Component.literal(line), false);
			}
		}

		if (cfg.logToFile() && !fileLogFailed) {
			try {
				if (fileLog == null) {
					Path dir = FabricLoader.getInstance().getGameDir().resolve("logs");
					Files.createDirectories(dir);
					fileLog = Files.newBufferedWriter(dir.resolve(MyModClient.MOD_ID + "-fight.log"),
							StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
				}

				fileLog.write(LocalTime.now().format(TIME) + " " + line);
				fileLog.newLine();
				fileLog.flush();
			} catch (IOException e) {
				fileLogFailed = true;
				MyModClient.LOGGER.warn("Could not write the fight log", e);
			}
		}
	}

	// --- self-test access ---

	public static int clicks() {
		return clicks;
	}

	public static int attacks() {
		return attacks;
	}

	public static @Nullable HitType lastClickType() {
		return lastClickType;
	}

	public static @Nullable String lastAttackLine() {
		return lastAttackLine;
	}

	public static int holdsBroken() {
		return holdsBroken;
	}

	public static boolean clickPending() {
		return pending != null && !pending.isFinished();
	}
}
