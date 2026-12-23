package dev.lyn1.mymod.input;

import java.util.Arrays;

import dev.lyn1.mymod.mixin.input.KeyboardHandlerInvoker;
import dev.lyn1.mymod.mixin.input.MouseHandlerInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonInfo;

import org.lwjgl.glfw.GLFW;

/**
 * Sends events into the game's own input handlers, the same methods the GLFW callbacks call for a real keyboard and
 * mouse. Game thread only.
 */
final class GameDevice implements Device {
	private final int[] scancodes = new int[GLFW.GLFW_KEY_LAST + 1];

	GameDevice() {
		Arrays.fill(scancodes, Integer.MIN_VALUE);
	}

	@Override
	public void key(int action, int key, int scancode, int mods) {
		Minecraft mc = Minecraft.getInstance();
		int sc = key == GLFW.GLFW_KEY_UNKNOWN ? scancode : scancodeOf(key);
		ExternalInput.onKey(action, key, sc, mods);
		InputEchoFilter filter = ExternalInput.echoFilter();
		filter.beginVirtualDispatch();

		try {
			((KeyboardHandlerInvoker) mc.keyboardHandler).mymod$keyPress(mc.getWindow().handle(), action, new KeyEvent(key, sc, mods));
		} finally {
			filter.endVirtualDispatch();
		}
	}

	@Override
	public void character(int codepoint, int mods) {
		Minecraft mc = Minecraft.getInstance();
		InputEchoFilter filter = ExternalInput.echoFilter();
		filter.beginVirtualDispatch();

		try {
			((KeyboardHandlerInvoker) mc.keyboardHandler).mymod$charTyped(mc.getWindow().handle(), new CharacterEvent(codepoint, mods));
		} finally {
			filter.endVirtualDispatch();
		}
	}

	@Override
	public void mouseButton(int action, int button, int mods) {
		Minecraft mc = Minecraft.getInstance();
		ExternalInput.onMouseButton(action, button, mods);
		InputEchoFilter filter = ExternalInput.echoFilter();
		filter.beginVirtualDispatch();

		try {
			((MouseHandlerInvoker) mc.mouseHandler).mymod$onButton(mc.getWindow().handle(), new MouseButtonInfo(button, mods), action);
		} finally {
			filter.endVirtualDispatch();
		}
	}

	/** The platform scancode GLFW reports for a key, like a real key event carries. */
	private int scancodeOf(int key) {
		int cached = scancodes[key];

		if (cached == Integer.MIN_VALUE) {
			try {
				cached = Math.max(GLFW.glfwGetKeyScancode(key), 0);
			} catch (RuntimeException | LinkageError e) {
				cached = 0;
			}

			scancodes[key] = cached;
		}

		return cached;
	}
}
