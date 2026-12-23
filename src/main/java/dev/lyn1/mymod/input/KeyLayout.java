package dev.lyn1.mymod.input;

import java.util.Arrays;

import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * US QWERTY layout: which character a key types, and which key (plus Shift) types a character.
 * Keypad keys type digits and symbols (Num Lock on).
 */
public final class KeyLayout {
	/** A key and whether Shift must be held to type a character. */
	public record Stroke(int key, boolean shift) {
	}

	private static final int[] PLAIN = new int[GLFW.GLFW_KEY_LAST + 1];
	private static final int[] SHIFTED = new int[GLFW.GLFW_KEY_LAST + 1];
	private static final String DIGIT_SHIFTED = ")!@#$%^&*(";

	static {
		Arrays.fill(PLAIN, -1);
		Arrays.fill(SHIFTED, -1);

		for (int i = 0; i < 26; i++) {
			PLAIN[GLFW.GLFW_KEY_A + i] = 'a' + i;
			SHIFTED[GLFW.GLFW_KEY_A + i] = 'A' + i;
		}

		for (int i = 0; i < 10; i++) {
			PLAIN[GLFW.GLFW_KEY_0 + i] = '0' + i;
			SHIFTED[GLFW.GLFW_KEY_0 + i] = DIGIT_SHIFTED.charAt(i);
		}

		put(GLFW.GLFW_KEY_SPACE, ' ', ' ');
		put(GLFW.GLFW_KEY_APOSTROPHE, '\'', '"');
		put(GLFW.GLFW_KEY_COMMA, ',', '<');
		put(GLFW.GLFW_KEY_MINUS, '-', '_');
		put(GLFW.GLFW_KEY_PERIOD, '.', '>');
		put(GLFW.GLFW_KEY_SLASH, '/', '?');
		put(GLFW.GLFW_KEY_SEMICOLON, ';', ':');
		put(GLFW.GLFW_KEY_EQUAL, '=', '+');
		put(GLFW.GLFW_KEY_LEFT_BRACKET, '[', '{');
		put(GLFW.GLFW_KEY_BACKSLASH, '\\', '|');
		put(GLFW.GLFW_KEY_RIGHT_BRACKET, ']', '}');
		put(GLFW.GLFW_KEY_GRAVE_ACCENT, '`', '~');

		for (int i = 0; i < 10; i++) {
			put(GLFW.GLFW_KEY_KP_0 + i, '0' + i, '0' + i);
		}

		put(GLFW.GLFW_KEY_KP_DECIMAL, '.', '.');
		put(GLFW.GLFW_KEY_KP_DIVIDE, '/', '/');
		put(GLFW.GLFW_KEY_KP_MULTIPLY, '*', '*');
		put(GLFW.GLFW_KEY_KP_SUBTRACT, '-', '-');
		put(GLFW.GLFW_KEY_KP_ADD, '+', '+');
		put(GLFW.GLFW_KEY_KP_EQUAL, '=', '=');
	}

	private KeyLayout() {
	}

	private static void put(int key, int plain, int shifted) {
		PLAIN[key] = plain;
		SHIFTED[key] = shifted;
	}

	/**
	 * The character a key types, or -1 if it types none (Enter, Backspace, arrows, F-keys, modifiers...).
	 * Caps Lock only affects letters.
	 */
	public static int codepoint(int key, boolean shift, boolean capsLock) {
		if (key < 0 || key >= PLAIN.length) {
			return -1;
		}

		boolean letter = key >= GLFW.GLFW_KEY_A && key <= GLFW.GLFW_KEY_Z;
		boolean upper = letter ? shift ^ capsLock : shift;
		return upper ? SHIFTED[key] : PLAIN[key];
	}

	/** The key that types a character (main keyboard, not keypad), or null if this layout can't type it. */
	public static @Nullable Stroke strokeFor(int codepoint) {
		for (int key = 0; key <= GLFW.GLFW_KEY_LAST; key++) {
			if (key >= GLFW.GLFW_KEY_KP_0 && key <= GLFW.GLFW_KEY_KP_EQUAL) {
				continue;
			}

			if (PLAIN[key] == codepoint) {
				return new Stroke(key, false);
			}

			if (SHIFTED[key] == codepoint) {
				return new Stroke(key, true);
			}
		}

		return null;
	}
}
