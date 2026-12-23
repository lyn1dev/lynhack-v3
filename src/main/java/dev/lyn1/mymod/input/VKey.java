package dev.lyn1.mymod.input;

import java.util.Objects;

import net.minecraft.client.KeyMapping;

import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * Which key to press.
 * <ul>
 *     <li>{@link #key(int)}: a keyboard key by its GLFW code, e.g. {@code VKey.key(GLFW.GLFW_KEY_W)} or {@link #W}.</li>
 *     <li>{@link #mouse(int)}: a mouse button, e.g. {@link #MOUSE_LEFT}.</li>
 *     <li>{@link #bound(KeyMapping)}: whatever physical key the bot's options bind to that action, looked up when the
 *     press goes down (see {@link GameKeys} for the common ones). The release always goes to the key that went down,
 *     even if the binding changes in between.</li>
 * </ul>
 */
public final class VKey {
	public enum Kind {
		KEYBOARD,
		MOUSE,
		BOUND
	}

	private final Kind kind;
	private final int code;
	private final @Nullable KeyMapping mapping;

	private VKey(Kind kind, int code, @Nullable KeyMapping mapping) {
		this.kind = kind;
		this.code = code;
		this.mapping = mapping;
	}

	/** A keyboard key by its GLFW key code ({@code GLFW.GLFW_KEY_*}). */
	public static VKey key(int glfwKey) {
		if (glfwKey < GLFW.GLFW_KEY_SPACE || glfwKey > GLFW.GLFW_KEY_LAST) {
			throw new IllegalArgumentException("Not a GLFW key code: " + glfwKey);
		}

		return new VKey(Kind.KEYBOARD, glfwKey, null);
	}

	/** A mouse button: 0 left, 1 right, 2 middle, up to {@code GLFW_MOUSE_BUTTON_LAST}. */
	public static VKey mouse(int button) {
		if (button < 0 || button > GLFW.GLFW_MOUSE_BUTTON_LAST) {
			throw new IllegalArgumentException("Not a mouse button: " + button);
		}

		return new VKey(Kind.MOUSE, button, null);
	}

	/** Whatever key the given key binding is bound to when the press goes down. */
	public static VKey bound(KeyMapping mapping) {
		return new VKey(Kind.BOUND, 0, Objects.requireNonNull(mapping, "mapping"));
	}

	public Kind kind() {
		return kind;
	}

	/** The GLFW key code or mouse button; 0 for {@link Kind#BOUND}. */
	public int code() {
		return code;
	}

	public @Nullable KeyMapping mapping() {
		return mapping;
	}

	@Override
	public boolean equals(Object o) {
		return o instanceof VKey other && kind == other.kind && code == other.code && mapping == other.mapping;
	}

	@Override
	public int hashCode() {
		return Objects.hash(kind, code, mapping == null ? 0 : System.identityHashCode(mapping));
	}

	@Override
	public String toString() {
		return switch (kind) {
			case KEYBOARD -> "key" + code;
			case MOUSE -> "mouse" + code;
			case BOUND -> "bound:" + Objects.requireNonNull(mapping).getName();
		};
	}

	public static final VKey A = key(GLFW.GLFW_KEY_A);
	public static final VKey B = key(GLFW.GLFW_KEY_B);
	public static final VKey C = key(GLFW.GLFW_KEY_C);
	public static final VKey D = key(GLFW.GLFW_KEY_D);
	public static final VKey E = key(GLFW.GLFW_KEY_E);
	public static final VKey F = key(GLFW.GLFW_KEY_F);
	public static final VKey G = key(GLFW.GLFW_KEY_G);
	public static final VKey H = key(GLFW.GLFW_KEY_H);
	public static final VKey I = key(GLFW.GLFW_KEY_I);
	public static final VKey J = key(GLFW.GLFW_KEY_J);
	public static final VKey K = key(GLFW.GLFW_KEY_K);
	public static final VKey L = key(GLFW.GLFW_KEY_L);
	public static final VKey M = key(GLFW.GLFW_KEY_M);
	public static final VKey N = key(GLFW.GLFW_KEY_N);
	public static final VKey O = key(GLFW.GLFW_KEY_O);
	public static final VKey P = key(GLFW.GLFW_KEY_P);
	public static final VKey Q = key(GLFW.GLFW_KEY_Q);
	public static final VKey R = key(GLFW.GLFW_KEY_R);
	public static final VKey S = key(GLFW.GLFW_KEY_S);
	public static final VKey T = key(GLFW.GLFW_KEY_T);
	public static final VKey U = key(GLFW.GLFW_KEY_U);
	public static final VKey V = key(GLFW.GLFW_KEY_V);
	public static final VKey W = key(GLFW.GLFW_KEY_W);
	public static final VKey X = key(GLFW.GLFW_KEY_X);
	public static final VKey Y = key(GLFW.GLFW_KEY_Y);
	public static final VKey Z = key(GLFW.GLFW_KEY_Z);

	public static final VKey DIGIT_0 = key(GLFW.GLFW_KEY_0);
	public static final VKey DIGIT_1 = key(GLFW.GLFW_KEY_1);
	public static final VKey DIGIT_2 = key(GLFW.GLFW_KEY_2);
	public static final VKey DIGIT_3 = key(GLFW.GLFW_KEY_3);
	public static final VKey DIGIT_4 = key(GLFW.GLFW_KEY_4);
	public static final VKey DIGIT_5 = key(GLFW.GLFW_KEY_5);
	public static final VKey DIGIT_6 = key(GLFW.GLFW_KEY_6);
	public static final VKey DIGIT_7 = key(GLFW.GLFW_KEY_7);
	public static final VKey DIGIT_8 = key(GLFW.GLFW_KEY_8);
	public static final VKey DIGIT_9 = key(GLFW.GLFW_KEY_9);

	public static final VKey SPACE = key(GLFW.GLFW_KEY_SPACE);
	public static final VKey ENTER = key(GLFW.GLFW_KEY_ENTER);
	public static final VKey ESCAPE = key(GLFW.GLFW_KEY_ESCAPE);
	public static final VKey TAB = key(GLFW.GLFW_KEY_TAB);
	public static final VKey BACKSPACE = key(GLFW.GLFW_KEY_BACKSPACE);
	public static final VKey CAPS_LOCK = key(GLFW.GLFW_KEY_CAPS_LOCK);
	public static final VKey LEFT_SHIFT = key(GLFW.GLFW_KEY_LEFT_SHIFT);
	public static final VKey RIGHT_SHIFT = key(GLFW.GLFW_KEY_RIGHT_SHIFT);
	public static final VKey LEFT_CONTROL = key(GLFW.GLFW_KEY_LEFT_CONTROL);
	public static final VKey RIGHT_CONTROL = key(GLFW.GLFW_KEY_RIGHT_CONTROL);
	public static final VKey LEFT_ALT = key(GLFW.GLFW_KEY_LEFT_ALT);
	public static final VKey RIGHT_ALT = key(GLFW.GLFW_KEY_RIGHT_ALT);
	public static final VKey UP = key(GLFW.GLFW_KEY_UP);
	public static final VKey DOWN = key(GLFW.GLFW_KEY_DOWN);
	public static final VKey LEFT = key(GLFW.GLFW_KEY_LEFT);
	public static final VKey RIGHT = key(GLFW.GLFW_KEY_RIGHT);
	public static final VKey F1 = key(GLFW.GLFW_KEY_F1);
	public static final VKey F3 = key(GLFW.GLFW_KEY_F3);
	public static final VKey F5 = key(GLFW.GLFW_KEY_F5);

	public static final VKey MOUSE_LEFT = mouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
	public static final VKey MOUSE_RIGHT = mouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
	public static final VKey MOUSE_MIDDLE = mouse(GLFW.GLFW_MOUSE_BUTTON_MIDDLE);
}
