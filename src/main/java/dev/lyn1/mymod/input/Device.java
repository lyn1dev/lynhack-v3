package dev.lyn1.mymod.input;

/**
 * Where the virtual keyboard's events go. In the game this is {@link GameDevice}, which calls the same handler methods
 * GLFW calls for a physical keyboard and mouse. Tests use a fake.
 * <p>
 * Always called on the game thread, in the order a real keyboard would produce the events.
 */
public interface Device {
	/**
	 * A keyboard key event.
	 *
	 * @param action   {@code GLFW_PRESS}, {@code GLFW_RELEASE} or {@code GLFW_REPEAT}
	 * @param key      GLFW key code, or {@code GLFW_KEY_UNKNOWN} for a scancode-only key
	 * @param scancode the scancode of a scancode-only key, otherwise 0 (the device may look up the real one)
	 * @param mods     GLFW modifier bits held after this event
	 */
	void key(int action, int key, int scancode, int mods);

	/** A typed character, sent right after the key press or repeat that typed it. */
	void character(int codepoint, int mods);

	/**
	 * A mouse button event.
	 *
	 * @param action {@code GLFW_PRESS} or {@code GLFW_RELEASE}
	 */
	void mouseButton(int action, int button, int mods);
}
