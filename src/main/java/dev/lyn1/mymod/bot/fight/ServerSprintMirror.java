package dev.lyn1.mymod.bot.fight;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import org.jspecify.annotations.Nullable;

/**
 * Mirrors whether the <em>server</em> sees the bot sprinting, so the bot can tell a real sprint from a sprint desync.
 *
 * <p>The client tells the server about sprinting only when its own sprint flag changes ({@code
 * LocalPlayer.sendIsSprintingIfNeeded}: START_SPRINTING / STOP_SPRINTING, remembered in {@code wasSprinting}). When a
 * sprinting player lands a full-strength hit, the server's {@code Player.causeExtraKnockback} calls {@code
 * setSprinting(false)}. The client runs the same code on its copy of the hit ({@code RemotePlayer.hurtClient} returns
 * true), so its sprint flag goes off too, during the click handling at the start of the tick. With the sprint key
 * held, {@code LocalPlayer.aiStep} turns it straight back on later in that same tick, before {@code
 * sendIsSprintingIfNeeded} compares it with {@code wasSprinting}: no change is seen, nothing is sent, and the server
 * keeps the bot as not sprinting. (The server's own sprint flag, sent back as entity data, is undone the same way.)
 * Releasing W or sprint for a tick (a W tap) sends STOP then START and puts the server back in step.
 *
 * <p>Game thread only.
 */
public final class ServerSprintMirror {
	private static @Nullable LocalPlayer player;
	private static boolean lastSent;
	private static boolean serverSprinting;

	private ServerSprintMirror() {
	}

	/** Called at the end of {@code LocalPlayer.sendIsSprintingIfNeeded} with the {@code wasSprinting} it left. */
	public static void afterSprintSync(LocalPlayer p, boolean wasSprinting) {
		if (p != player) {
			player = p;
			lastSent = false;
			serverSprinting = false;
		}

		if (wasSprinting != lastSent) {
			lastSent = wasSprinting;
			serverSprinting = wasSprinting;
		}
	}

	/**
	 * Called before the client sends a melee attack. Returns true if the server will treat it as a sprint hit, which
	 * also ends the bot's sprint on the server.
	 */
	public static boolean onAttack(Player attacker, Entity target) {
		if (attacker != player || !serverSprinting || attacker.isSpectator() || !(target instanceof LivingEntity)
				|| !target.isAttackable()) {
			return false;
		}

		if (!FightRules.fullyCharged(attacker.getAttackStrengthScale(0.5F))) {
			return false;
		}

		serverSprinting = false;
		return true;
	}

	/** Whether the server sees {@code p} sprinting (false if {@code p} is not the player being mirrored). */
	public static boolean serverSprinting(LocalPlayer p) {
		return p == player && serverSprinting;
	}

	/** The client runs at sprint speed but the server does not see a sprint. */
	public static boolean desynced(LocalPlayer p) {
		return p.isSprinting() && !serverSprinting(p);
	}

	/** For the self-test. */
	public static void reset() {
		player = null;
		lastSent = false;
		serverSprinting = false;
	}
}
