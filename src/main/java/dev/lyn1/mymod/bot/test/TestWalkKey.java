package dev.lyn1.mymod.bot.test;

import com.mojang.blaze3d.platform.InputConstants;
import dev.lyn1.mymod.bot.PvpBot;
import dev.lyn1.mymod.input.GameKeys;
import dev.lyn1.mymod.input.Keys;
import dev.lyn1.mymod.input.PressHandle;
import dev.lyn1.mymod.input.PressOpts;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * A test aid: one key toggles holding W + sprint through the virtual keyboard, so the bot keeps
 * running at you while its window is not focused.
 */
public final class TestWalkKey {
	public static final String OWNER = "testWalk";

	private static KeyMapping key;
	private static PressHandle forward;
	private static PressHandle sprint;
	private static boolean on;

	private TestWalkKey() {
	}

	public static void init() {
		key = KeyBindingHelper.registerKeyBinding(
				new KeyMapping("key.mymod.test_walk", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, PvpBot.KEY_CATEGORY));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (key.consumeClick()) {
				toggle(client);
			}
		});

		// The keyboard already lets go of every key on disconnect; just forget our state.
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			on = false;
			forward = null;
			sprint = null;
		});
	}

	public static boolean isOn() {
		return on;
	}

	private static void toggle(Minecraft client) {
		if (on) {
			turnOff(client);
		} else {
			turnOn(client);
		}
	}

	/** Stops the walk if it is running (the bot was turned off). */
	public static void stop() {
		if (on) {
			turnOff(Minecraft.getInstance());
		}
	}

	private static void turnOn(Minecraft client) {
		if (client.player == null) {
			return;
		}

		if (!PvpBot.enabled()) {
			client.player.displayClientMessage(Component.translatable("message.mymod.test_walk.bot_off"), true);
			return;
		}
		forward = Keys.hold(GameKeys.forward(), PressOpts.owner(OWNER));
		sprint = Keys.hold(GameKeys.sprint(), PressOpts.owner(OWNER));
		on = true;
		client.player.displayClientMessage(Component.translatable("message.mymod.test_walk.on"), true);
	}

	private static void turnOff(Minecraft client) {
		if (forward != null) {
			forward.release();
		}
		if (sprint != null) {
			sprint.release();
		}
		forward = null;
		sprint = null;
		on = false;
		if (client.player != null) {
			client.player.displayClientMessage(Component.translatable("message.mymod.test_walk.off"), true);
		}
	}
}
