package dev.lyn1.mymod.input;

import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * Pure mapping between GLFW keyboard/mouse codes and Windows Win32 {@code SendInput} values (virtual-key code,
 * hardware scan code, extended-key bit, and mouse flags). No Win32 or GLFW native calls here, so unit tests run on any
 * OS.
 */
public final class Win32KeyMap {
	public static final int MOUSEEVENTF_LEFTDOWN = 0x0002;
	public static final int MOUSEEVENTF_LEFTUP = 0x0004;
	public static final int MOUSEEVENTF_RIGHTDOWN = 0x0008;
	public static final int MOUSEEVENTF_RIGHTUP = 0x0010;
	public static final int MOUSEEVENTF_MIDDLEDOWN = 0x0020;
	public static final int MOUSEEVENTF_MIDDLEUP = 0x0040;
	public static final int MOUSEEVENTF_XDOWN = 0x0080;
	public static final int MOUSEEVENTF_XUP = 0x0100;
	public static final int XBUTTON1 = 0x0001;
	public static final int XBUTTON2 = 0x0002;

	/**
	 * A Windows keyboard input description.
	 *
	 * @param vk       Win32 virtual-key code (0 when only a hardware scan code is known)
	 * @param scan     8-bit hardware scan code (0 if the caller should look it up from {@code vk})
	 * @param extended true when {@code KEYEVENTF_EXTENDEDKEY} must be set (Right Ctrl/Alt, arrows, nav cluster, etc.)
	 */
	public record KeySpec(int vk, int scan, boolean extended) {
	}

	/**
	 * A Windows mouse button description.
	 *
	 * @param downFlag  {@code MOUSEEVENTF_*DOWN}
	 * @param upFlag    {@code MOUSEEVENTF_*UP}
	 * @param mouseData {@code XBUTTON1}/{@code XBUTTON2} for extra buttons, otherwise 0
	 */
	public record MouseSpec(int downFlag, int upFlag, int mouseData) {
	}

	private Win32KeyMap() {
	}

	/**
	 * Maps a GLFW key and its platform scancode (from {@code glfwGetKeyScancode}, which uses bit {@code 0x100} for
	 * extended keys on Windows) to a Win32 {@link KeySpec}, or {@code null} if it must not be sent externally.
	 * <p>
	 * {@code GLFW_KEY_CAPS_LOCK} always returns {@code null} because Caps Lock is the bot's own Windows master switch.
	 */
	public static @Nullable KeySpec forKey(int glfwKey, int glfwScancode) {
		if (glfwKey == GLFW.GLFW_KEY_CAPS_LOCK) {
			return null;
		}

		int scan = glfwScancode > 0 ? (glfwScancode & 0xFF) : 0;
		boolean scanExtended = glfwScancode > 0 && (glfwScancode & 0x100) != 0;

		if (glfwKey == GLFW.GLFW_KEY_UNKNOWN) {
			return scan != 0 ? new KeySpec(0, scan, scanExtended) : null;
		}

		int vk = vkForGlfwKey(glfwKey);

		if (vk == 0) {
			return scan != 0 ? new KeySpec(0, scan, scanExtended) : null;
		}

		boolean extended = scanExtended || isExtendedKey(glfwKey);
		return new KeySpec(vk, scan, extended);
	}

	/** Maps a GLFW mouse button (0 left, 1 right, 2 middle, 3/4 side buttons) to Win32 flags, or {@code null}. */
	public static @Nullable MouseSpec forMouseButton(int button) {
		return switch (button) {
			case GLFW.GLFW_MOUSE_BUTTON_LEFT -> new MouseSpec(MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP, 0);
			case GLFW.GLFW_MOUSE_BUTTON_RIGHT -> new MouseSpec(MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP, 0);
			case GLFW.GLFW_MOUSE_BUTTON_MIDDLE -> new MouseSpec(MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP, 0);
			case GLFW.GLFW_MOUSE_BUTTON_4 -> new MouseSpec(MOUSEEVENTF_XDOWN, MOUSEEVENTF_XUP, XBUTTON1);
			case GLFW.GLFW_MOUSE_BUTTON_5 -> new MouseSpec(MOUSEEVENTF_XDOWN, MOUSEEVENTF_XUP, XBUTTON2);
			default -> null;
		};
	}

	/** Win32 VK_* code for a GLFW key, or 0 if unmapped. */
	public static int vkForGlfwKey(int glfwKey) {
		if (glfwKey >= GLFW.GLFW_KEY_A && glfwKey <= GLFW.GLFW_KEY_Z) {
			return 0x41 + (glfwKey - GLFW.GLFW_KEY_A);
		}

		if (glfwKey >= GLFW.GLFW_KEY_0 && glfwKey <= GLFW.GLFW_KEY_9) {
			return 0x30 + (glfwKey - GLFW.GLFW_KEY_0);
		}

		if (glfwKey >= GLFW.GLFW_KEY_F1 && glfwKey <= GLFW.GLFW_KEY_F24) {
			return 0x70 + (glfwKey - GLFW.GLFW_KEY_F1);
		}

		if (glfwKey >= GLFW.GLFW_KEY_KP_0 && glfwKey <= GLFW.GLFW_KEY_KP_9) {
			return 0x60 + (glfwKey - GLFW.GLFW_KEY_KP_0);
		}

		return switch (glfwKey) {
			case GLFW.GLFW_KEY_SPACE -> 0x20;
			case GLFW.GLFW_KEY_APOSTROPHE -> 0xDE;
			case GLFW.GLFW_KEY_COMMA -> 0xBC;
			case GLFW.GLFW_KEY_MINUS -> 0xBD;
			case GLFW.GLFW_KEY_PERIOD -> 0xBE;
			case GLFW.GLFW_KEY_SLASH -> 0xBF;
			case GLFW.GLFW_KEY_SEMICOLON -> 0xBA;
			case GLFW.GLFW_KEY_EQUAL -> 0xBB;
			case GLFW.GLFW_KEY_LEFT_BRACKET -> 0xDB;
			case GLFW.GLFW_KEY_BACKSLASH -> 0xDC;
			case GLFW.GLFW_KEY_RIGHT_BRACKET -> 0xDD;
			case GLFW.GLFW_KEY_GRAVE_ACCENT -> 0xC0;
			case GLFW.GLFW_KEY_WORLD_1, GLFW.GLFW_KEY_WORLD_2 -> 0xE2;

			case GLFW.GLFW_KEY_ESCAPE -> 0x1B;
			case GLFW.GLFW_KEY_ENTER -> 0x0D;
			case GLFW.GLFW_KEY_TAB -> 0x09;
			case GLFW.GLFW_KEY_BACKSPACE -> 0x08;
			case GLFW.GLFW_KEY_INSERT -> 0x2D;
			case GLFW.GLFW_KEY_DELETE -> 0x2E;
			case GLFW.GLFW_KEY_RIGHT -> 0x27;
			case GLFW.GLFW_KEY_LEFT -> 0x25;
			case GLFW.GLFW_KEY_DOWN -> 0x28;
			case GLFW.GLFW_KEY_UP -> 0x26;
			case GLFW.GLFW_KEY_PAGE_UP -> 0x21;
			case GLFW.GLFW_KEY_PAGE_DOWN -> 0x22;
			case GLFW.GLFW_KEY_HOME -> 0x24;
			case GLFW.GLFW_KEY_END -> 0x23;
			case GLFW.GLFW_KEY_SCROLL_LOCK -> 0x91;
			case GLFW.GLFW_KEY_NUM_LOCK -> 0x90;
			case GLFW.GLFW_KEY_PRINT_SCREEN -> 0x2C;
			case GLFW.GLFW_KEY_PAUSE -> 0x13;

			case GLFW.GLFW_KEY_KP_DECIMAL -> 0x6E;
			case GLFW.GLFW_KEY_KP_DIVIDE -> 0x6F;
			case GLFW.GLFW_KEY_KP_MULTIPLY -> 0x6A;
			case GLFW.GLFW_KEY_KP_SUBTRACT -> 0x6D;
			case GLFW.GLFW_KEY_KP_ADD -> 0x6B;
			case GLFW.GLFW_KEY_KP_ENTER -> 0x0D;

			case GLFW.GLFW_KEY_LEFT_SHIFT -> 0xA0;
			case GLFW.GLFW_KEY_RIGHT_SHIFT -> 0xA1;
			case GLFW.GLFW_KEY_LEFT_CONTROL -> 0xA2;
			case GLFW.GLFW_KEY_RIGHT_CONTROL -> 0xA3;
			case GLFW.GLFW_KEY_LEFT_ALT -> 0xA4;
			case GLFW.GLFW_KEY_RIGHT_ALT -> 0xA5;
			case GLFW.GLFW_KEY_LEFT_SUPER -> 0x5B;
			case GLFW.GLFW_KEY_RIGHT_SUPER -> 0x5C;
			case GLFW.GLFW_KEY_MENU -> 0x5D;
			default -> 0;
		};
	}

	/** Keys that require {@code KEYEVENTF_EXTENDEDKEY} on Windows so GLFW decodes the right side/cluster. */
	public static boolean isExtendedKey(int glfwKey) {
		return switch (glfwKey) {
			case GLFW.GLFW_KEY_INSERT, GLFW.GLFW_KEY_DELETE, GLFW.GLFW_KEY_HOME, GLFW.GLFW_KEY_END,
					GLFW.GLFW_KEY_PAGE_UP, GLFW.GLFW_KEY_PAGE_DOWN, GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN,
					GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_NUM_LOCK, GLFW.GLFW_KEY_PRINT_SCREEN,
					GLFW.GLFW_KEY_KP_DIVIDE, GLFW.GLFW_KEY_KP_ENTER, GLFW.GLFW_KEY_RIGHT_CONTROL,
					GLFW.GLFW_KEY_RIGHT_ALT, GLFW.GLFW_KEY_LEFT_SUPER, GLFW.GLFW_KEY_RIGHT_SUPER,
					GLFW.GLFW_KEY_MENU -> true;
			default -> false;
		};
	}
}
