package dev.lyn1.mymod.bot.target;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;

import dev.lyn1.mymod.MyModClient;
import dev.lyn1.mymod.bot.PvpBot;
import dev.lyn1.mymod.bot.jumpreset.JumpResetController;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import org.jspecify.annotations.Nullable;

/**
 * The bot's target, kept up to date from the game (game thread only). The rules are in {@link TargetTracker}:
 * <ul>
 * <li>{@link #onBotAttack}: every melee attack the client makes ({@code MultiPlayerGameMode.attack}, from a mouse click
 * or from bot code) on another player sets or switches the target.</li>
 * <li>{@link #onDamageEvent}: damage to the bot caused by another player sets the target when there is none. It runs
 * when the damage event packet is handled, before the knockback packet, so the hit that sets the target can already be
 * jump-reset.</li>
 * <li>Every tick end: clears the target when it or the bot died, left, changed world or was teleported. The target's
 * movement is measured on its server position (the entity's position codec), not the smoothed position drawn on
 * screen, so a teleport shows up as one jump.</li>
 * </ul>
 * Nothing changes while the bot is off ({@link PvpBot}).
 */
public final class BotTarget {
	private static final TargetTracker TRACKER = new TargetTracker();
	private static final List<Consumer<TargetTracker.Change>> LISTENERS = new CopyOnWriteArrayList<>();

	private static boolean initialized;
	private static DoubleSupplier teleportDistance = () -> 10.0;
	private static long tick;

	// What the last tick end saw.
	private static @Nullable LocalPlayer lastBot;
	private static @Nullable ClientLevel lastLevel;
	private static @Nullable Vec3 lastBotPos;
	private static @Nullable Player targetEntity;
	private static @Nullable Vec3 lastTargetServerPos;

	private BotTarget() {
	}

	/** @param teleportDistanceSource blocks moved in one tick that count as a teleport (read every tick) */
	public static synchronized void init(DoubleSupplier teleportDistanceSource) {
		teleportDistance = teleportDistanceSource;

		if (initialized) {
			return;
		}

		initialized = true;
		ClientTickEvents.END_CLIENT_TICK.register(BotTarget::onTickEnd);
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> onConnectionChange("joined a world"));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> onConnectionChange("disconnected"));
	}

	// ---------------------------------------------------------------- reading

	/** The target's entity, or null when there is no target. */
	public static @Nullable Player target() {
		return TRACKER.target() == null ? null : targetEntity;
	}

	/** The target's record (name, id, how and when it was chosen), or null. */
	public static TargetTracker.@Nullable Target info() {
		return TRACKER.target();
	}

	public static boolean isTarget(Entity entity) {
		return TRACKER.isTarget(entity.getId(), entity.getUUID());
	}

	/** "the target is Steve #57" or "no target", for log lines. */
	public static String describe() {
		TargetTracker.Target t = TRACKER.target();
		return t == null ? "no target" : "the target is " + t.label();
	}

	/** Called with every change (set, switch, clear), on the game thread. */
	public static void addListener(Consumer<TargetTracker.Change> listener) {
		LISTENERS.add(listener);
	}

	// ---------------------------------------------------------------- changing

	/** The bot's own choice of target (for its fight logic). Ignored while the bot is off. */
	public static void set(Player player) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer bot = mc.player;

		if (PvpBot.enabled() && bot != null && !bot.isDeadOrDying() && !bot.isSpectator() && player != bot
				&& !player.isRemoved() && !player.isDeadOrDying() && !player.isSpectator()) {
			clearIfBotChanged(bot, mc.level);
			apply(TRACKER.set(player.getId(), player.getUUID(), player.getName().getString(), tick), player);
		}
	}

	public static void clear(String reason) {
		apply(TRACKER.clear(reason), null);
	}

	/** From the attack mixin: the client is attacking an entity. */
	public static void onBotAttack(Player attacker, Entity entity) {
		try {
			Minecraft mc = Minecraft.getInstance();
			LocalPlayer bot = mc.player;

			if (!PvpBot.enabled() || bot == null || attacker != bot || bot.isDeadOrDying() || bot.isSpectator()
					|| !(entity instanceof Player player) || player == bot || player.isRemoved()
					|| player.isDeadOrDying() || player.isSpectator()) {
				return;
			}

			clearIfBotChanged(bot, mc.level);
			apply(TRACKER.botHit(player.getId(), player.getUUID(), player.getName().getString(), tick), player);
		} catch (Throwable t) {
			MyModClient.LOGGER.warn("Target: attack hook failed", t);
		}
	}

	/** From the packet mixin, on the game thread after the damage event was handled. */
	public static void onDamageEvent(ClientboundDamageEventPacket packet) {
		try {
			Minecraft mc = Minecraft.getInstance();
			LocalPlayer bot = mc.player;

			if (!PvpBot.enabled() || bot == null || mc.level == null || bot.isDeadOrDying()
					|| packet.entityId() != bot.getId()) {
				return;
			}

			clearIfBotChanged(bot, mc.level);
			Entity cause = mc.level.getEntity(packet.sourceCauseId());

			if (cause instanceof Player player && player != bot && !player.isRemoved() && !player.isDeadOrDying()
					&& !player.isSpectator()) {
				apply(TRACKER.hurtBy(player.getId(), player.getUUID(), player.getName().getString(), tick), player);
			}
		} catch (Throwable t) {
			MyModClient.LOGGER.warn("Target: damage hook failed", t);
		}
	}

	/**
	 * Game-thread fallback when a velocity-before-damage sprint hit resolves at {@code onTickStart} before its queued
	 * {@code ClientboundDamageEventPacket} has run: sets the target only if none is currently set.
	 */
	public static void onDamageFrom(Player player) {
		try {
			Minecraft mc = Minecraft.getInstance();
			LocalPlayer bot = mc.player;

			if (!PvpBot.enabled() || bot == null || mc.level == null || bot.isDeadOrDying() || player == bot
					|| player.isRemoved() || player.isDeadOrDying() || player.isSpectator()) {
				return;
			}

			clearIfBotChanged(bot, mc.level);
			apply(TRACKER.hurtBy(player.getId(), player.getUUID(), player.getName().getString(), tick), player);
		} catch (Throwable t) {
			MyModClient.LOGGER.warn("Target: damage fallback failed", t);
		}
	}

	private static void clearIfBotChanged(LocalPlayer bot, @Nullable ClientLevel level) {
		if (lastBot != null && (bot != lastBot || level != lastLevel)) {
			clear("the bot respawned or changed world");
			lastBot = bot;
			lastLevel = level;
			lastBotPos = bot.position();
		}
	}

	// ---------------------------------------------------------------- ticks

	private static void onTickEnd(Minecraft mc) {
		try {
			tick++;
			LocalPlayer bot = mc.player;
			ClientLevel level = mc.level;

			if (bot == null || level == null) {
				clear("the bot left the world");
				forgetBot();
				return;
			}

			boolean botChanged = lastBot != null && (bot != lastBot || level != lastLevel);
			Vec3 botPos = bot.position();
			double botMoved = lastBotPos == null || botChanged ? 0 : botPos.distanceTo(lastBotPos);
			lastBot = bot;
			lastLevel = level;
			lastBotPos = botPos;

			if (TRACKER.target() == null) {
				targetEntity = null;
				lastTargetServerPos = null;
				return;
			}

			TargetTracker.Target t = TRACKER.target();
			Player entity = targetEntity;
			boolean present = entity != null && !entity.isRemoved() && level.getEntity(t.entityId()) == entity;
			ClientPacketListener connection = mc.getConnection();
			boolean online = connection != null && connection.getPlayerInfo(t.uuid()) != null;
			Vec3 serverPos = present ? entity.getPositionCodec().getBase() : null;
			double targetMoved = serverPos != null && lastTargetServerPos != null
					? serverPos.distanceTo(lastTargetServerPos)
					: 0;
			double distance = present ? botPos.subtract(entity.position()).horizontalDistance() : Double.NaN;
			TargetTracker.Observation o = new TargetTracker.Observation(botChanged, bot.isDeadOrDying(), botMoved, present,
					online, present && entity.isDeadOrDying(), targetMoved, distance,
					mc.options.getEffectiveRenderDistance() * 16.0,
					TargetTracker.sanitizeTeleportDistance(teleportDistance.getAsDouble()));
			String reason = TargetTracker.clearReason(o);

			if (reason != null) {
				clear(reason);
			} else {
				lastTargetServerPos = serverPos;
			}
		} catch (Throwable t) {
			MyModClient.LOGGER.warn("Target: tick failed", t);
		}
	}

	private static void onConnectionChange(String reason) {
		try {
			clear(reason);
			forgetBot();
		} catch (Throwable t) {
			MyModClient.LOGGER.warn("Target: connection change failed", t);
		}
	}

	private static void forgetBot() {
		lastBot = null;
		lastLevel = null;
		lastBotPos = null;
		targetEntity = null;
		lastTargetServerPos = null;
	}

	private static void apply(TargetTracker.@Nullable Change change, @Nullable Player entity) {
		if (change == null) {
			return;
		}

		targetEntity = change.after() == null ? null : entity;
		lastTargetServerPos = targetEntity == null ? null : targetEntity.getPositionCodec().getBase();
		JumpResetController.note("[Target] " + change.describe());

		for (Consumer<TargetTracker.Change> listener : LISTENERS) {
			try {
				listener.accept(change);
			} catch (Throwable t) {
				MyModClient.LOGGER.warn("Target: listener failed", t);
			}
		}
	}
}
