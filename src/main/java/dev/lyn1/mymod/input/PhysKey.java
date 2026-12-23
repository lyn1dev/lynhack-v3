package dev.lyn1.mymod.input;

import org.lwjgl.glfw.GLFW;

/**
 * A physical key, which is what a {@link VKey} turns into when it goes down: a keyboard key by its GLFW key code,
 * a keyboard key that has no key code and is known only by its platform scancode, or a mouse button.
 *
 * @param mouse    {@code true} for a mouse button
 * @param code     the GLFW key code ({@code GLFW_KEY_*}), {@code GLFW_KEY_UNKNOWN} for a scancode-only key,
 *                 or the mouse button number (0 left, 1 right, 2 middle)
 * @param scancode the scancode of a scancode-only key, otherwise 0
 */
public record PhysKey(boolean mouse, int code, int scancode) {
	public static PhysKey keyboard(int glfwKey) {
		return new PhysKey(false, glfwKey, 0);
	}

	public static PhysKey scancodeOnly(int scancode) {
		return new PhysKey(false, GLFW.GLFW_KEY_UNKNOWN, scancode);
	}

	public static PhysKey mouseButton(int button) {
		return new PhysKey(true, button, 0);
	}

	public boolean isValid() {
		if (mouse) {
			return code >= 0 && code <= GLFW.GLFW_MOUSE_BUTTON_LAST;
		}

		if (code == GLFW.GLFW_KEY_UNKNOWN) {
			return true;
		}

		return code >= GLFW.GLFW_KEY_SPACE && code <= GLFW.GLFW_KEY_LAST;
	}

	@Override
	public String toString() {
		if (mouse) {
			return "mouse" + code;
		}

		return code == GLFW.GLFW_KEY_UNKNOWN ? "scancode" + scancode : "key" + code;
	}
}
