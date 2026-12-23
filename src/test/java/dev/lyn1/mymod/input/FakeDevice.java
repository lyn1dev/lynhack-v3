package dev.lyn1.mymod.input;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

import org.lwjgl.glfw.GLFW;

/**
 * Stands in for the game's input handlers. Behaves like a {@code KeyMapping} per physical key: press and repeat set
 * it down and add a click, release sets it up. Fails on anything real hardware can't do.
 */
final class FakeDevice implements Device {
	record Call(String kind, int action, PhysKey key, int codepoint, int mods, long timeMs) {
		@Override
		public String toString() {
			return switch (kind) {
				case "char" -> "char '" + Character.toString(codepoint) + "' mods=" + mods + " @" + timeMs;
				default -> kind + " " + actionName(action) + " " + key + " mods=" + mods + " @" + timeMs;
			};
		}
	}

	private final LongSupplier clock;
	final List<Call> calls = new ArrayList<>();
	final StringBuilder typed = new StringBuilder();
	private final Set<PhysKey> down = new HashSet<>();
	private final Map<PhysKey, Integer> clicks = new HashMap<>();

	FakeDevice(LongSupplier clock) {
		this.clock = clock;
	}

	@Override
	public void key(int action, int key, int scancode, int mods) {
		PhysKey pk = key == GLFW.GLFW_KEY_UNKNOWN ? PhysKey.scancodeOnly(scancode) : PhysKey.keyboard(key);
		apply(action, pk, false);
		calls.add(new Call("key", action, pk, -1, mods, clock.getAsLong()));
	}

	@Override
	public void character(int codepoint, int mods) {
		typed.appendCodePoint(codepoint);
		calls.add(new Call("char", -1, null, codepoint, mods, clock.getAsLong()));
	}

	@Override
	public void mouseButton(int action, int button, int mods) {
		PhysKey pk = PhysKey.mouseButton(button);
		apply(action, pk, true);
		calls.add(new Call("mouse", action, pk, -1, mods, clock.getAsLong()));
	}

	private void apply(int action, PhysKey key, boolean mouse) {
		switch (action) {
			case GLFW.GLFW_PRESS -> {
				if (!down.add(key)) {
					throw new AssertionError("pressed " + key + " while it was already down");
				}

				clicks.merge(key, 1, Integer::sum);
			}
			case GLFW.GLFW_REPEAT -> {
				if (mouse) {
					throw new AssertionError("mouse buttons don't repeat");
				}

				if (!down.contains(key)) {
					throw new AssertionError("repeat of " + key + " while it was up");
				}

				clicks.merge(key, 1, Integer::sum);
			}
			case GLFW.GLFW_RELEASE -> {
				if (!down.remove(key)) {
					throw new AssertionError("released " + key + " while it was up");
				}
			}
			default -> throw new AssertionError("bad action " + action);
		}
	}

	boolean isDown(PhysKey key) {
		return down.contains(key);
	}

	Set<PhysKey> downKeys() {
		return Set.copyOf(down);
	}

	/** Clicks since the last call, like {@code while (key.consumeClick())}. */
	Map<PhysKey, Integer> consumeClicks() {
		Map<PhysKey, Integer> copy = Map.copyOf(clicks);
		clicks.clear();
		return copy;
	}

	List<Call> keyCalls() {
		return calls.stream().filter(c -> !c.kind().equals("char")).toList();
	}

	List<String> describe() {
		List<String> out = new ArrayList<>();

		for (Call call : calls) {
			out.add(call.toString());
		}

		return out;
	}

	static String actionName(int action) {
		return switch (action) {
			case GLFW.GLFW_PRESS -> "PRESS";
			case GLFW.GLFW_RELEASE -> "RELEASE";
			case GLFW.GLFW_REPEAT -> "REPEAT";
			default -> "?" + action;
		};
	}
}
