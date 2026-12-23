package dev.lyn1.mymod.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

class KeyLayoutTest {
	@Test
	void everyPrintableAsciiCharacterRoundTrips() {
		for (int c = ' '; c <= '~'; c++) {
			KeyLayout.Stroke stroke = KeyLayout.strokeFor(c);
			assertNotNull(stroke, "no key for '" + (char) c + "'");
			assertEquals(c, KeyLayout.codepoint(stroke.key(), stroke.shift(), false), "'" + (char) c + "'");
		}
	}

	@Test
	void capsLockOnlyAffectsLetters() {
		assertEquals('A', KeyLayout.codepoint(GLFW.GLFW_KEY_A, false, true));
		assertEquals('a', KeyLayout.codepoint(GLFW.GLFW_KEY_A, true, true));
		assertEquals('1', KeyLayout.codepoint(GLFW.GLFW_KEY_1, false, true));
		assertEquals('!', KeyLayout.codepoint(GLFW.GLFW_KEY_1, true, true));
	}

	@Test
	void keysWithoutCharacters() {
		assertEquals(-1, KeyLayout.codepoint(GLFW.GLFW_KEY_ENTER, false, false));
		assertEquals(-1, KeyLayout.codepoint(GLFW.GLFW_KEY_LEFT_SHIFT, false, false));
		assertEquals(-1, KeyLayout.codepoint(GLFW.GLFW_KEY_F3, false, false));
		assertEquals('7', KeyLayout.codepoint(GLFW.GLFW_KEY_KP_7, false, false));
		assertNull(KeyLayout.strokeFor('\n'));
		assertNull(KeyLayout.strokeFor('é'));
		// Typing uses the main keys, not the keypad.
		assertEquals(GLFW.GLFW_KEY_7, KeyLayout.strokeFor('7').key());
	}
}
