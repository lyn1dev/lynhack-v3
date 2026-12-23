package dev.lyn1.mymod.input;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicIntegerArray;

import org.lwjgl.glfw.GLFW;

/**
 * Which virtual keys and buttons are physically down, plus Caps Lock. Written on the game thread only; the
 * {@code isDown} queries may be called from any thread.
 */
final class KeyboardState {
	private final AtomicIntegerArray keys = new AtomicIntegerArray(GLFW.GLFW_KEY_LAST + 1);
	private final AtomicIntegerArray buttons = new AtomicIntegerArray(GLFW.GLFW_MOUSE_BUTTON_LAST + 1);
	private final Set<Integer> scancodes = ConcurrentHashMap.newKeySet();
	private volatile boolean capsLock;

	void set(PhysKey key, boolean down) {
		if (key.mouse()) {
			buttons.set(key.code(), down ? 1 : 0);
		} else if (key.code() == GLFW.GLFW_KEY_UNKNOWN) {
			if (down) {
				scancodes.add(key.scancode());
			} else {
				scancodes.remove(key.scancode());
			}
		} else {
			keys.set(key.code(), down ? 1 : 0);

			if (down && key.code() == GLFW.GLFW_KEY_CAPS_LOCK) {
				capsLock = !capsLock;
			}
		}
	}

	boolean isDown(PhysKey key) {
		if (key.mouse()) {
			return buttons.get(key.code()) != 0;
		}

		return key.code() == GLFW.GLFW_KEY_UNKNOWN ? scancodes.contains(key.scancode()) : keys.get(key.code()) != 0;
	}

	boolean isKeyDown(int glfwKey) {
		return glfwKey >= 0 && glfwKey < keys.length() && keys.get(glfwKey) != 0;
	}

	boolean isButtonDown(int button) {
		return button >= 0 && button < buttons.length() && buttons.get(button) != 0;
	}

	/** GLFW modifier bits for the modifier keys currently down. */
	int mods() {
		int mods = 0;

		if (isKeyDown(GLFW.GLFW_KEY_LEFT_SHIFT) || isKeyDown(GLFW.GLFW_KEY_RIGHT_SHIFT)) {
			mods |= GLFW.GLFW_MOD_SHIFT;
		}

		if (isKeyDown(GLFW.GLFW_KEY_LEFT_CONTROL) || isKeyDown(GLFW.GLFW_KEY_RIGHT_CONTROL)) {
			mods |= GLFW.GLFW_MOD_CONTROL;
		}

		if (isKeyDown(GLFW.GLFW_KEY_LEFT_ALT) || isKeyDown(GLFW.GLFW_KEY_RIGHT_ALT)) {
			mods |= GLFW.GLFW_MOD_ALT;
		}

		if (isKeyDown(GLFW.GLFW_KEY_LEFT_SUPER) || isKeyDown(GLFW.GLFW_KEY_RIGHT_SUPER)) {
			mods |= GLFW.GLFW_MOD_SUPER;
		}

		return mods;
	}

	/** The character the key types right now, or -1. Nothing is typed while Ctrl or Super is held. */
	int codepointFor(int glfwKey) {
		int mods = mods();

		if ((mods & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER)) != 0) {
			return -1;
		}

		return KeyLayout.codepoint(glfwKey, (mods & GLFW.GLFW_MOD_SHIFT) != 0, capsLock);
	}

	boolean capsLock() {
		return capsLock;
	}
}
