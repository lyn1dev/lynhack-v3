package dev.lyn1.mymod.input;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.lwjgl.glfw.GLFW;

/**
 * Prevents Windows OS keystrokes sent by {@link ExternalInput} from being processed twice by Minecraft while keeping
 * GLFW state, GLFW callbacks, and external overlays (Medal, NohBoard, etc.) up to date.
 * <p>
 * Flow:
 * <ol>
 * <li>{@link GameDevice} calls {@link #beginVirtualDispatch()}, invokes Minecraft's {@code KeyboardHandler.keyPress} /
 * {@code MouseHandler.onButton} directly (so game ticks and {@code KeyboardHandler}/{@code MouseHandler} mixins see
 * exact-tick timing), and calls {@link #endVirtualDispatch()}.</li>
 * <li>At the same instant, {@link ExternalInput} sends a real Windows {@code SendInput} event (0 ms delay for external
 * overlays) and records an expected echo here.</li>
 * <li>When GLFW polls that OS event a few milliseconds later, GLFW updates {@code glfwGetKey}/{@code glfwGetMouseButton}
 * and fires any GLFW callbacks (other keystroke mods), then reaches {@code KeyboardHandler}/{@code MouseHandler}. Our
 * high-priority mixin calls {@link #shouldSuppressKey}/{@link #shouldSuppressMouse}/{@link #shouldSuppressChar} and
 * cancels only that echoed call.</li>
 * </ol>
 * Every pending echo has a short TTL ({@value #DEFAULT_TTL_NANOS} ns) so an OS message lost to focus/UAC changes can
 * never swallow a later human keypress. Game thread only.
 */
public final class InputEchoFilter {
	public static final long DEFAULT_TTL_NANOS = 250_000_000L; // 250 ms

	private record EchoKey(boolean mouse, int code, int scancode, boolean press) {
	}

	private record HeldId(int code, int scancode) {
	}

	private final long ttlNanos;
	private final Map<EchoKey, Deque<Long>> pending = new HashMap<>();
	private final Map<Integer, Deque<Long>> pendingChars = new HashMap<>();
	private final Set<HeldId> heldExternalKeys = new HashSet<>();
	private int dispatchDepth;

	public InputEchoFilter() {
		this(DEFAULT_TTL_NANOS);
	}

	public InputEchoFilter(long ttlNanos) {
		this.ttlNanos = ttlNanos;
	}

	public void beginVirtualDispatch() {
		dispatchDepth++;
	}

	public void endVirtualDispatch() {
		if (dispatchDepth > 0) {
			dispatchDepth--;
		}
	}

	public boolean isVirtualDispatch() {
		return dispatchDepth > 0;
	}

	/** Records an expected OS key press or release echo from {@code SendInput}. */
	public void recordKeyEcho(int key, int scancode, boolean press, long nowNanos) {
		int normKey = key == GLFW.GLFW_KEY_UNKNOWN ? GLFW.GLFW_KEY_UNKNOWN : key;
		int normSc = normKey == GLFW.GLFW_KEY_UNKNOWN ? scancode : 0;
		addPending(new EchoKey(false, normKey, normSc, press), nowNanos);
	}

	/** Tracks whether a keyboard key is currently held externally so OS auto-repeats are suppressed. */
	public void setHeldKey(int key, int scancode, boolean held) {
		HeldId id = heldId(key, scancode);

		if (held) {
			heldExternalKeys.add(id);
		} else {
			heldExternalKeys.remove(id);
		}
	}

	/** Records an expected OS {@code WM_CHAR} echo for a printable key press or repeat. */
	public void recordCharEcho(int codepoint, long nowNanos) {
		if (codepoint < 32) {
			return;
		}

		int norm = normalizeChar(codepoint);
		Deque<Long> q = pendingChars.computeIfAbsent(norm, k -> new ArrayDeque<>());
		prune(q, nowNanos);
		q.addLast(nowNanos + ttlNanos);
	}

	/** Records an expected OS mouse button press or release echo from {@code SendInput}. */
	public void recordMouseEcho(int button, boolean press, long nowNanos) {
		addPending(new EchoKey(true, button, 0, press), nowNanos);
	}

	/**
	 * True if this {@code KeyboardHandler.keyPress} call is an echo of our own {@code SendInput} and should be
	 * cancelled.
	 */
	public boolean shouldSuppressKey(int key, int scancode, int action, int mods, long nowNanos) {
		if (dispatchDepth > 0) {
			return false;
		}

		if (action == GLFW.GLFW_REPEAT) {
			int normKey = key == GLFW.GLFW_KEY_UNKNOWN ? GLFW.GLFW_KEY_UNKNOWN : key;
			int normSc = normKey == GLFW.GLFW_KEY_UNKNOWN ? scancode : 0;

			if (heldExternalKeys.contains(heldId(key, scancode))
					|| hasPending(new EchoKey(false, normKey, normSc, false), nowNanos)) {
				// Windows also emits WM_CHAR for repeated printable keys; suppress that matching char too.
				maybeRecordCharEchoForKey(key, mods, nowNanos);
				return true;
			}

			return false;
		}

		if (action != GLFW.GLFW_PRESS && action != GLFW.GLFW_RELEASE) {
			return false;
		}

		int normKey = key == GLFW.GLFW_KEY_UNKNOWN ? GLFW.GLFW_KEY_UNKNOWN : key;
		int normSc = normKey == GLFW.GLFW_KEY_UNKNOWN ? scancode : 0;
		return consumePending(new EchoKey(false, normKey, normSc, action == GLFW.GLFW_PRESS), nowNanos);
	}

	/**
	 * True if this {@code KeyboardHandler.charTyped} call is an echo of our own {@code SendInput} and should be
	 * cancelled.
	 */
	public boolean shouldSuppressChar(int codepoint, long nowNanos) {
		if (dispatchDepth > 0) {
			return false;
		}

		int norm = normalizeChar(codepoint);
		Deque<Long> q = pendingChars.get(norm);

		if (q == null) {
			return false;
		}

		prune(q, nowNanos);

		if (q.isEmpty()) {
			pendingChars.remove(norm);
			return false;
		}

		q.pollFirst();

		if (q.isEmpty()) {
			pendingChars.remove(norm);
		}

		return true;
	}

	/**
	 * True if this {@code MouseHandler.onButton} call is an echo of our own {@code SendInput} and should be cancelled.
	 */
	public boolean shouldSuppressMouse(int button, int action, long nowNanos) {
		if (dispatchDepth > 0) {
			return false;
		}

		if (action != GLFW.GLFW_PRESS && action != GLFW.GLFW_RELEASE) {
			return false;
		}

		return consumePending(new EchoKey(true, button, 0, action == GLFW.GLFW_PRESS), nowNanos);
	}

	/**
	 * Records an expected {@code WM_CHAR} if the given GLFW key produces a character under {@code mods} (and Ctrl/Alt/
	 * Super are not held).
	 */
	public void maybeRecordCharEchoForKey(int glfwKey, int mods, long nowNanos) {
		if ((mods & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_ALT | GLFW.GLFW_MOD_SUPER)) != 0) {
			return;
		}

		int cp = KeyLayout.codepoint(glfwKey, (mods & GLFW.GLFW_MOD_SHIFT) != 0, false);

		if (cp >= 32) {
			recordCharEcho(cp, nowNanos);
		}
	}

	/** True when an unpolled PRESS echo for this key is still pending. */
	public boolean hasPendingKeyPress(int key, int scancode, long nowNanos) {
		int normKey = key == GLFW.GLFW_KEY_UNKNOWN ? GLFW.GLFW_KEY_UNKNOWN : key;
		int normSc = normKey == GLFW.GLFW_KEY_UNKNOWN ? scancode : 0;
		return hasPending(new EchoKey(false, normKey, normSc, true), nowNanos);
	}

	/** True when an unpolled RELEASE echo for this key is still pending (so GLFW will transition UP before a new DOWN). */
	public boolean hasPendingKeyRelease(int key, int scancode, long nowNanos) {
		int normKey = key == GLFW.GLFW_KEY_UNKNOWN ? GLFW.GLFW_KEY_UNKNOWN : key;
		int normSc = normKey == GLFW.GLFW_KEY_UNKNOWN ? scancode : 0;
		return hasPending(new EchoKey(false, normKey, normSc, false), nowNanos);
	}

	/** True when an unpolled PRESS echo for this mouse button is still pending. */
	public boolean hasPendingMousePress(int button, long nowNanos) {
		return hasPending(new EchoKey(true, button, 0, true), nowNanos);
	}

	/** True when an unpolled RELEASE echo for this mouse button is still pending. */
	public boolean hasPendingMouseRelease(int button, long nowNanos) {
		return hasPending(new EchoKey(true, button, 0, false), nowNanos);
	}

	/** Clears every tracked echo and held key. */
	public void clearAll() {
		pending.clear();
		pendingChars.clear();
		heldExternalKeys.clear();
	}

	private static HeldId heldId(int key, int scancode) {
		return key == GLFW.GLFW_KEY_UNKNOWN ? new HeldId(GLFW.GLFW_KEY_UNKNOWN, scancode) : new HeldId(key, 0);
	}

	private static int normalizeChar(int codepoint) {
		// Ignore ASCII letter case so Caps Lock on the bot's PC never mismatches a char echo.
		if (codepoint >= 'A' && codepoint <= 'Z') {
			return codepoint + ('a' - 'A');
		}

		return codepoint;
	}

	private void addPending(EchoKey key, long nowNanos) {
		Deque<Long> q = pending.computeIfAbsent(key, k -> new ArrayDeque<>());
		prune(q, nowNanos);
		q.addLast(nowNanos + ttlNanos);
	}

	private boolean hasPending(EchoKey key, long nowNanos) {
		Deque<Long> q = pending.get(key);

		if (q == null) {
			return false;
		}

		prune(q, nowNanos);

		if (q.isEmpty()) {
			pending.remove(key);
			return false;
		}

		return true;
	}

	private boolean consumePending(EchoKey key, long nowNanos) {
		Deque<Long> q = pending.get(key);

		if (q == null) {
			return false;
		}

		prune(q, nowNanos);

		if (q.isEmpty()) {
			pending.remove(key);
			return false;
		}

		q.pollFirst();

		if (q.isEmpty()) {
			pending.remove(key);
		}

		return true;
	}

	private static void prune(Deque<Long> queue, long nowNanos) {
		while (!queue.isEmpty() && queue.peekFirst() - nowNanos < 0) {
			queue.pollFirst();
		}
	}
}
