package dev.lyn1.mymod.bot;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import dev.lyn1.mymod.MyModClient;
import dev.lyn1.mymod.bot.fight.FightController;
import dev.lyn1.mymod.bot.jumpreset.JumpResetController;
import dev.lyn1.mymod.bot.target.BotTarget;
import dev.lyn1.mymod.bot.test.TestWalkKey;
import dev.lyn1.mymod.input.ExternalInput;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.KeyMapping;

import org.jspecify.annotations.Nullable;

/**
 * The bot's master switch, driven by Caps Lock on the bot's PC: Caps Lock on = bot on, off = bot off, so the keyboard
 * light shows the state and the bot window doesn't need focus. While the bot is off the mod does nothing: no target is
 * kept, no jump reset is started, and the test walk does not run. Every switch clears the target; switching off also
 * stops a running jump reset and the test walk. The state follows Caps Lock at every tick end (it is read every 20 ms,
 * see {@link CapsLock}). Not on Windows, or if Caps Lock cannot be read, the bot stays on.
 */
public final class PvpBot {
	/** The "PvP Bot" category in Options > Controls, shared by every key of the mod. */
	public static final KeyMapping.Category KEY_CATEGORY = KeyMapping.Category.register(MyModClient.id("pvp_bot"));

	private static final List<Consumer<Boolean>> LISTENERS = new CopyOnWriteArrayList<>();
	private static volatile boolean enabled = true;
	private static volatile @Nullable BooleanSupplier testSource;
	private static boolean initialized;

	private PvpBot() {
	}

	public static synchronized void init() {
		if (initialized) {
			return;
		}

		initialized = true;
		CapsLock.start();
		enabled = wanted();
		MyModClient.LOGGER.info("PvP bot starts {} ({})", enabled ? "ON" : "OFF", sourceFor(enabled));
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			boolean want = wanted();

			if (want != enabled) {
				setEnabled(want);
			}
		});
	}

	public static boolean enabled() {
		return enabled;
	}

	/**
	 * For the self-test: replaces the Caps Lock reading with this source (null = Caps Lock again). Applied at the next
	 * tick end, like a Caps Lock change.
	 */
	public static void setTestSource(@Nullable BooleanSupplier source) {
		testSource = source;
	}

	/** Where the state comes from, for log lines. */
	public static String source() {
		return sourceFor(CapsLock.isOn());
	}

	private static String sourceFor(boolean on) {
		if (testSource != null) {
			return "self-test";
		}

		return CapsLock.supported() ? "Caps Lock " + (on ? "on" : "off") : "Caps Lock not readable, always on";
	}

	private static boolean wanted() {
		BooleanSupplier test = testSource;

		if (test != null) {
			return test.getAsBoolean();
		}

		return !CapsLock.supported() || CapsLock.isOn();
	}

	/** Called with the new state after every switch. */
	public static void addListener(Consumer<Boolean> listener) {
		LISTENERS.add(listener);
	}

	/** Turns the bot on or off (game thread, from the tick-end sync). Clears the target either way. */
	private static void setEnabled(boolean on) {
		enabled = on;
		BotTarget.clear(on ? "the bot was turned on" : "the bot was turned off");

		if (!on) {
			JumpResetController.onBotTurnedOff();
			FightController.onBotTurnedOff();
			TestWalkKey.stop();
			ExternalInput.onBotTurnedOff();
		}

		JumpResetController.note("[Bot] turned " + (on ? "ON" : "OFF") + " (" + sourceFor(on) + ")");

		for (Consumer<Boolean> listener : LISTENERS) {
			try {
				listener.accept(on);
			} catch (Throwable t) {
				MyModClient.LOGGER.warn("Bot switch listener failed", t);
			}
		}
	}
}
