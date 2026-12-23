package dev.lyn1.mymod.input;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.BaseTSD;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinUser;
import dev.lyn1.mymod.MyModClient;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Util;

import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;

/**
 * Mirrors {@link VirtualKeyboard} events to Windows via Win32 {@code SendInput} with zero delay so external overlays
 * (Medal, NohBoard, etc.) and GLFW-level in-game keystroke mods ({@code glfwGetKey}/{@code glfwGetMouseButton} and
 * GLFW callback wrappers) see the bot's key and mouse inputs immediately.
 * <p>
 * Safety rules so external simulation never interrupts anything else on the PC:
 * <ul>
 * <li>Only sends OS events while the Minecraft window is actually Windows' foreground window
 * ({@code GetForegroundWindow() == glfwGetWin32Window(handle)} and {@code mc.isWindowActive()}), and for mouse buttons
 * only while in-game with the cursor grabbed ({@code mc.screen == null && mc.mouseHandler.isMouseGrabbed()}).</li>
 * <li>Never takes over a key or mouse button the human is already physically holding.</li>
 * <li>Never sends {@code Caps Lock} externally (that is the bot's own master switch).</li>
 * <li>Suppressed automatically during automated self-tests.</li>
 * <li>Releases every externally held OS key/button immediately on focus loss (hooked at {@code setWindowActive(false)},
 * before GLFW synthesizes kill-focus releases), bot off, disconnect, config toggle off, client stop, and JVM
 * shutdown.</li>
 * </ul>
 */
public final class ExternalInput {
	/** Tag placed in {@code dwExtraInfo} so our OS events are identifiable in low-level traces. */
	static final long EXTRA_INFO_TAG = 0x4D594D4FL; // "MYMO"
	private static final int MAPVK_VK_TO_VSC = 0;

	private interface User32Map extends Library {
		int MapVirtualKeyW(int uCode, int uMapType);
	}

	private static final Object SEND_LOCK = new Object();
	private static final InputEchoFilter ECHO_FILTER = new InputEchoFilter();
	private static final Map<PhysKey, Integer> HELD_SCANCODES = new LinkedHashMap<>();

	private static boolean initialized;
	private static volatile boolean supported;
	private static volatile boolean suppressedForSelfTest;
	private static BooleanSupplier enabledSource = () -> true;
	private static boolean enabled = true;
	private static boolean warned;

	// Cached Win32 HWND for the current GLFW window handle (game thread only).
	private static long cachedGlfwWindow;
	private static long cachedWin32Hwnd;

	private static @Nullable User32 user32;
	private static @Nullable User32Map user32Map;
	private static WinUser.@Nullable INPUT[] kbInputs;
	private static WinUser.@Nullable INPUT[] mouseInputs;

	private ExternalInput() {
	}

	public static synchronized void init(BooleanSupplier enabledSupplier) {
		enabledSource = enabledSupplier;

		if (initialized) {
			return;
		}

		initialized = true;

		if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
			supported = false;
			return;
		}

		try {
			user32 = User32.INSTANCE;
			user32Map = Native.load("user32", User32Map.class);
			kbInputs = (WinUser.INPUT[]) new WinUser.INPUT().toArray(1);
			mouseInputs = (WinUser.INPUT[]) new WinUser.INPUT().toArray(1);
			supported = true;
			Runtime.getRuntime().addShutdownHook(new Thread(ExternalInput::releaseAllFromShutdown, "mymod-external-input-cleanup"));
		} catch (Throwable t) {
			supported = false;
			MyModClient.LOGGER.warn("External keystrokes: could not load Windows SendInput, running internal-only", t);
		}
	}

	public static boolean supported() {
		return supported;
	}

	/** Disables OS SendInput during automated self-tests so tests never type into the user's desktop. */
	public static void setSuppressedForSelfTest(boolean suppressed) {
		suppressedForSelfTest = suppressed;

		if (suppressed) {
			releaseAll(false);
		}
	}

	public static InputEchoFilter echoFilter() {
		return ECHO_FILTER;
	}

	/** Called every frame on the game thread from {@link VirtualKeyboard#onFrame}. */
	static void onFrame(Minecraft mc) {
		if (!supported) {
			return;
		}

		try {
			enabled = enabledSource.getAsBoolean();
		} catch (Throwable ignored) {
			// Keep last setting.
		}

		boolean foreground = isOwnWindowForeground(mc);

		if (!enabled || suppressedForSelfTest) {
			if (!isHeldEmpty()) {
				releaseAll(foreground);
			}

			return;
		}

		if (!foreground) {
			if (!isHeldEmpty()) {
				onFocusLost();
			}
		} else if (mc.screen != null || !mc.mouseHandler.isMouseGrabbed()) {
			releaseHeldMouseButtons(true);
		}
	}

	/** Called on the game thread right before {@link GameDevice} dispatches a key event to Minecraft. */
	static void onKey(int action, int key, int scancode, int mods) {
		if (!supported || action == GLFW.GLFW_REPEAT) {
			return;
		}

		Minecraft mc = Minecraft.getInstance();
		PhysKey pk = key == GLFW.GLFW_KEY_UNKNOWN ? PhysKey.scancodeOnly(scancode) : PhysKey.keyboard(key);

		if (action == GLFW.GLFW_PRESS) {
			if (!enabled || suppressedForSelfTest || !isOwnWindowForeground(mc)) {
				return;
			}

			Win32KeyMap.KeySpec spec = resolveKeySpec(key, scancode);

			if (spec == null) {
				return;
			}

			long win = mc.getWindow().handle();
			long now = Util.getNanos();

			// If the human is already physically holding this key, don't take over its OS state or release it later.
			if (key != GLFW.GLFW_KEY_UNKNOWN && GLFW.glfwGetKey(win, key) == GLFW.GLFW_PRESS
					&& !ECHO_FILTER.hasPendingKeyRelease(key, scancode, now)) {
				return;
			}

			synchronized (SEND_LOCK) {
				if (!sendKeyLocked(spec, false)) {
					return;
				}

				HELD_SCANCODES.put(pk, scancode);
			}

			ECHO_FILTER.setHeldKey(key, scancode, true);
			ECHO_FILTER.recordKeyEcho(key, scancode, true, now);
			ECHO_FILTER.maybeRecordCharEchoForKey(key, mods, now);
		} else if (action == GLFW.GLFW_RELEASE) {
			Win32KeyMap.KeySpec spec;
			int releaseSc;
			boolean sent;

			synchronized (SEND_LOCK) {
				Integer heldSc = HELD_SCANCODES.remove(pk);

				if (heldSc == null) {
					return;
				}

				releaseSc = scancode != 0 ? scancode : heldSc;
				spec = resolveKeySpec(key, releaseSc);
				sent = spec != null && sendKeyLocked(spec, true);
			}

			ECHO_FILTER.setHeldKey(key, releaseSc, false);

			if (sent && mc.isWindowActive()) {
				ECHO_FILTER.recordKeyEcho(key, releaseSc, false, Util.getNanos());
			}
		}
	}

	/** Called on the game thread right before {@link GameDevice} dispatches a mouse button event to Minecraft. */
	static void onMouseButton(int action, int button, int mods) {
		if (!supported) {
			return;
		}

		Minecraft mc = Minecraft.getInstance();
		PhysKey pk = PhysKey.mouseButton(button);

		if (action == GLFW.GLFW_PRESS) {
			if (!enabled || suppressedForSelfTest || !isOwnWindowForeground(mc) || mc.screen != null
					|| !mc.mouseHandler.isMouseGrabbed()) {
				return;
			}

			Win32KeyMap.MouseSpec spec = Win32KeyMap.forMouseButton(button);

			if (spec == null) {
				return;
			}

			long win = mc.getWindow().handle();
			long now = Util.getNanos();

			// If the human is already physically holding this button, leave it alone.
			if (GLFW.glfwGetMouseButton(win, button) == GLFW.GLFW_PRESS
					&& !ECHO_FILTER.hasPendingMouseRelease(button, now)) {
				return;
			}

			synchronized (SEND_LOCK) {
				if (!sendMouseLocked(spec, false)) {
					return;
				}

				HELD_SCANCODES.put(pk, 0);
			}

			ECHO_FILTER.recordMouseEcho(button, true, now);
		} else if (action == GLFW.GLFW_RELEASE) {
			boolean sent;

			synchronized (SEND_LOCK) {
				if (HELD_SCANCODES.remove(pk) == null) {
					return;
				}

				Win32KeyMap.MouseSpec spec = Win32KeyMap.forMouseButton(button);
				sent = spec != null && sendMouseLocked(spec, true);
			}

			if (sent && mc.isWindowActive()) {
				ECHO_FILTER.recordMouseEcho(button, false, Util.getNanos());
			}
		}
	}

	/**
	 * Called from {@code Minecraft.setWindowActive(false)} (inside GLFW's {@code WM_KILLFOCUS}, before GLFW synthesizes
	 * {@code GLFW_RELEASE} for held keys) and as a fallback in {@link #onFrame} when Windows foreground changes first.
	 * Releases every externally held OS key/button immediately so nothing stays stuck in other apps, and records
	 * release echoes only for keys GLFW will synthesize a kill-focus release for (keeping {@code F3+P} internal holds
	 * alive without deleting any still-queued press echoes).
	 */
	public static void onFocusLost() {
		if (!supported) {
			return;
		}

		List<Map.Entry<PhysKey, Integer>> entries = drainHeld();

		if (entries.isEmpty()) {
			return;
		}

		Minecraft mc = Minecraft.getInstance();
		long win = mc.getWindow() != null ? mc.getWindow().handle() : 0L;
		long now = Util.getNanos();

		for (Map.Entry<PhysKey, Integer> entry : entries) {
			PhysKey pk = entry.getKey();

			if (pk.mouse()) {
				boolean expectKillFocusRelease = (win != 0L
						&& GLFW.glfwGetMouseButton(win, pk.code()) == GLFW.GLFW_PRESS)
						|| ECHO_FILTER.hasPendingMousePress(pk.code(), now);
				Win32KeyMap.MouseSpec spec = Win32KeyMap.forMouseButton(pk.code());

				if (spec != null) {
					synchronized (SEND_LOCK) {
						sendMouseLocked(spec, true);
					}
				}

				if (expectKillFocusRelease) {
					ECHO_FILTER.recordMouseEcho(pk.code(), false, now);
				}
			} else {
				int sc = pk.code() == GLFW.GLFW_KEY_UNKNOWN ? pk.scancode() : entry.getValue();
				ECHO_FILTER.setHeldKey(pk.code(), sc, false);
				boolean expectKillFocusRelease = (win != 0L && pk.code() != GLFW.GLFW_KEY_UNKNOWN
						&& GLFW.glfwGetKey(win, pk.code()) == GLFW.GLFW_PRESS)
						|| ECHO_FILTER.hasPendingKeyPress(pk.code(), sc, now);
				Win32KeyMap.KeySpec spec = resolveKeySpec(pk.code(), sc);

				if (spec != null) {
					synchronized (SEND_LOCK) {
						sendKeyLocked(spec, true);
					}
				}

				if (expectKillFocusRelease) {
					ECHO_FILTER.recordKeyEcho(pk.code(), sc, false, now);
				}
			}
		}
	}

	/** Called when the bot is switched off (Caps Lock off): releases any externally held OS keys cleanly. */
	public static void onBotTurnedOff() {
		if (!supported) {
			return;
		}

		releaseAll(Minecraft.getInstance().isWindowActive());
	}

	/**
	 * Releases every externally held OS key/button (disconnect, bot off, client stopping, config toggle off).
	 * When {@code recordReleaseEchoes} is true (window is still focused), existing pending PRESS echoes are preserved
	 * so an unpolled press from the same frame is still cancelled along with the release we send now.
	 */
	public static void releaseAll(boolean recordReleaseEchoes) {
		if (!recordReleaseEchoes) {
			ECHO_FILTER.clearAll();
		}

		releaseHeldEntries(drainHeld(), recordReleaseEchoes, true);
	}

	/** JVM shutdown hook: runs off the game thread, so it only sends OS releases and never touches {@link #ECHO_FILTER}. */
	private static void releaseAllFromShutdown() {
		if (!supported) {
			return;
		}

		releaseHeldEntries(drainHeld(), false, false);
	}

	private static boolean isOwnWindowForeground(Minecraft mc) {
		if (!mc.isWindowActive() || mc.getWindow() == null) {
			return false;
		}

		User32 api = user32;

		if (api == null) {
			return false;
		}

		long glfwWin = mc.getWindow().handle();

		if (glfwWin == 0L) {
			return false;
		}

		try {
			if (glfwWin != cachedGlfwWindow) {
				cachedWin32Hwnd = GLFWNativeWin32.glfwGetWin32Window(glfwWin);
				cachedGlfwWindow = glfwWin;
			}

			if (cachedWin32Hwnd == 0L) {
				return false;
			}

			WinDef.HWND fg = api.GetForegroundWindow();
			return fg != null && Pointer.nativeValue(fg.getPointer()) == cachedWin32Hwnd;
		} catch (Throwable t) {
			warnOnce(t);
			return false;
		}
	}

	private static void releaseHeldMouseButtons(boolean recordReleaseEchoes) {
		List<Map.Entry<PhysKey, Integer>> toRelease = null;

		synchronized (SEND_LOCK) {
			if (HELD_SCANCODES.isEmpty()) {
				return;
			}

			var it = HELD_SCANCODES.entrySet().iterator();

			while (it.hasNext()) {
				var entry = it.next();

				if (entry.getKey().mouse()) {
					if (toRelease == null) {
						toRelease = new ArrayList<>();
					}

					toRelease.add(entry);
					it.remove();
				}
			}
		}

		if (toRelease != null) {
			releaseHeldEntries(toRelease, recordReleaseEchoes, true);
		}
	}

	private static boolean isHeldEmpty() {
		synchronized (SEND_LOCK) {
			return HELD_SCANCODES.isEmpty();
		}
	}

	private static List<Map.Entry<PhysKey, Integer>> drainHeld() {
		synchronized (SEND_LOCK) {
			if (HELD_SCANCODES.isEmpty()) {
				return List.of();
			}

			List<Map.Entry<PhysKey, Integer>> copy = new ArrayList<>(HELD_SCANCODES.entrySet());
			HELD_SCANCODES.clear();
			return copy;
		}
	}

	private static void releaseHeldEntries(List<Map.Entry<PhysKey, Integer>> entries, boolean recordReleaseEchoes,
			boolean onGameThread) {
		if (entries.isEmpty()) {
			return;
		}

		long now = recordReleaseEchoes ? Util.getNanos() : 0L;

		for (Map.Entry<PhysKey, Integer> entry : entries) {
			PhysKey pk = entry.getKey();

			if (pk.mouse()) {
				Win32KeyMap.MouseSpec spec = Win32KeyMap.forMouseButton(pk.code());

				if (spec != null) {
					boolean sent;

					synchronized (SEND_LOCK) {
						sent = sendMouseLocked(spec, true);
					}

					if (onGameThread && recordReleaseEchoes && sent) {
						ECHO_FILTER.recordMouseEcho(pk.code(), false, now);
					}
				}
			} else {
				int sc = pk.code() == GLFW.GLFW_KEY_UNKNOWN ? pk.scancode() : entry.getValue();

				if (onGameThread) {
					ECHO_FILTER.setHeldKey(pk.code(), sc, false);
				}

				Win32KeyMap.KeySpec spec = resolveKeySpec(pk.code(), sc);

				if (spec != null) {
					boolean sent;

					synchronized (SEND_LOCK) {
						sent = sendKeyLocked(spec, true);
					}

					if (onGameThread && recordReleaseEchoes && sent) {
						ECHO_FILTER.recordKeyEcho(pk.code(), sc, false, now);
					}
				}
			}
		}
	}

	private static Win32KeyMap.@Nullable KeySpec resolveKeySpec(int glfwKey, int glfwScancode) {
		Win32KeyMap.KeySpec spec = Win32KeyMap.forKey(glfwKey, glfwScancode);

		if (spec == null) {
			return null;
		}

		int vk = spec.vk();
		int scan = spec.scan();
		User32Map mapper = user32Map;

		// Only fill a missing scan code from a known VK; leave scancode-only keys (vk == 0) using KEYEVENTF_SCANCODE
		// so GLFW decodes them back as the exact same GLFW_KEY_UNKNOWN + scancode.
		if (mapper != null && vk != 0 && scan == 0) {
			try {
				scan = mapper.MapVirtualKeyW(vk, MAPVK_VK_TO_VSC) & 0xFF;
			} catch (Throwable ignored) {
				// Leave scan as 0; Win32 SendInput still accepts vk.
			}
		}

		return new Win32KeyMap.KeySpec(vk, scan, spec.extended());
	}

	/** Caller must hold {@link #SEND_LOCK}. */
	private static boolean sendKeyLocked(Win32KeyMap.KeySpec spec, boolean up) {
		User32 api = user32;
		WinUser.INPUT[] arr = kbInputs;

		if (api == null || arr == null) {
			return false;
		}

		int flags = 0;

		if (spec.vk() == 0) {
			flags |= WinUser.KEYBDINPUT.KEYEVENTF_SCANCODE;
		}

		if (spec.extended()) {
			flags |= WinUser.KEYBDINPUT.KEYEVENTF_EXTENDEDKEY;
		}

		if (up) {
			flags |= WinUser.KEYBDINPUT.KEYEVENTF_KEYUP;
		}

		try {
			WinUser.INPUT input = arr[0];
			input.type = new WinDef.DWORD(WinUser.INPUT.INPUT_KEYBOARD);
			input.input.setType("ki");
			input.input.ki.wVk = new WinDef.WORD(spec.vk());
			input.input.ki.wScan = new WinDef.WORD(spec.scan());
			input.input.ki.dwFlags = new WinDef.DWORD(flags);
			input.input.ki.time = new WinDef.DWORD(0);
			input.input.ki.dwExtraInfo = new BaseTSD.ULONG_PTR(EXTRA_INFO_TAG);
			WinDef.DWORD sent = api.SendInput(new WinDef.DWORD(1), arr, input.size());
			return sent != null && sent.intValue() == 1;
		} catch (Throwable t) {
			warnOnce(t);
			return false;
		}
	}

	/** Caller must hold {@link #SEND_LOCK}. */
	private static boolean sendMouseLocked(Win32KeyMap.MouseSpec spec, boolean up) {
		User32 api = user32;
		WinUser.INPUT[] arr = mouseInputs;

		if (api == null || arr == null) {
			return false;
		}

		try {
			WinUser.INPUT input = arr[0];
			input.type = new WinDef.DWORD(WinUser.INPUT.INPUT_MOUSE);
			input.input.setType("mi");
			input.input.mi.dx = new WinDef.LONG(0);
			input.input.mi.dy = new WinDef.LONG(0);
			input.input.mi.mouseData = new WinDef.DWORD(spec.mouseData());
			input.input.mi.dwFlags = new WinDef.DWORD(up ? spec.upFlag() : spec.downFlag());
			input.input.mi.time = new WinDef.DWORD(0);
			input.input.mi.dwExtraInfo = new BaseTSD.ULONG_PTR(EXTRA_INFO_TAG);
			WinDef.DWORD sent = api.SendInput(new WinDef.DWORD(1), arr, input.size());
			return sent != null && sent.intValue() == 1;
		} catch (Throwable t) {
			warnOnce(t);
			return false;
		}
	}

	private static void warnOnce(Throwable t) {
		if (!warned) {
			warned = true;
			MyModClient.LOGGER.warn("External keystrokes: SendInput failed (further errors are not logged)", t);
		}
	}
}
