package dev.lyn1.mymod.bot;

import java.util.Locale;

import com.sun.jna.Library;
import com.sun.jna.Native;
import dev.lyn1.mymod.MyModClient;

/**
 * Reads the Caps Lock light (Windows only), focused or not. A daemon thread asks Windows every {@link #POLL_MS} ms
 * ({@code GetKeyState(VK_CAPITAL)}, low bit = toggled on). It runs on its own thread, one that never handles window
 * input, so Windows gives it the current state: tested to follow a Caps Lock press made in another window within 100
 * ms. JNA ships with Minecraft.
 */
final class CapsLock {
	static final int POLL_MS = 20;
	private static final int VK_CAPITAL = 0x14;

	private interface User32 extends Library {
		short GetKeyState(int virtualKey);
	}

	private static volatile boolean on;
	private static volatile boolean supported;
	private static boolean started;

	private CapsLock() {
	}

	/** Starts the reader. Returns false (and the bot ignores Caps Lock) when not on Windows or when it fails. */
	static synchronized boolean start() {
		if (started) {
			return supported;
		}

		started = true;

		if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
			MyModClient.LOGGER.warn("Caps Lock switch: not on Windows, so the bot stays on");
			return false;
		}

		try {
			User32 user32 = Native.load("user32", User32.class);
			on = read(user32);
			supported = true;
			Thread thread = new Thread(() -> poll(user32), "mymod-capslock");
			thread.setDaemon(true);
			thread.start();
			return true;
		} catch (Throwable t) {
			MyModClient.LOGGER.warn("Caps Lock switch: could not read Caps Lock, so the bot stays on", t);
			supported = false;
			return false;
		}
	}

	static boolean supported() {
		return supported;
	}

	/** The last state read (false when unsupported). */
	static boolean isOn() {
		return on;
	}

	private static boolean read(User32 user32) {
		return (user32.GetKeyState(VK_CAPITAL) & 1) != 0;
	}

	private static void poll(User32 user32) {
		while (true) {
			try {
				on = read(user32);
				Thread.sleep(POLL_MS);
			} catch (InterruptedException e) {
				return;
			} catch (Throwable t) {
				MyModClient.LOGGER.warn("Caps Lock switch: reading failed, the bot keeps its last state", t);
				return;
			}
		}
	}
}
