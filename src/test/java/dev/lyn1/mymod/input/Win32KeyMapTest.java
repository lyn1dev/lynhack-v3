package dev.lyn1.mymod.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import com.sun.jna.Native;
import com.sun.jna.platform.win32.WinUser;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

class Win32KeyMapTest {
	@Test
	void movementAndCombatKeysMapToExpectedVks() {
		assertEquals(new Win32KeyMap.KeySpec(0x57, 0x11, false), Win32KeyMap.forKey(GLFW.GLFW_KEY_W, 0x11));
		assertEquals(new Win32KeyMap.KeySpec(0x41, 0x1E, false), Win32KeyMap.forKey(GLFW.GLFW_KEY_A, 0x1E));
		assertEquals(new Win32KeyMap.KeySpec(0x53, 0x1F, false), Win32KeyMap.forKey(GLFW.GLFW_KEY_S, 0x1F));
		assertEquals(new Win32KeyMap.KeySpec(0x44, 0x20, false), Win32KeyMap.forKey(GLFW.GLFW_KEY_D, 0x20));
		assertEquals(new Win32KeyMap.KeySpec(0x20, 0x39, false), Win32KeyMap.forKey(GLFW.GLFW_KEY_SPACE, 0x39));
		assertEquals(new Win32KeyMap.KeySpec(0x31, 0x02, false), Win32KeyMap.forKey(GLFW.GLFW_KEY_1, 0x02));
		assertEquals(new Win32KeyMap.KeySpec(0x39, 0x0A, false), Win32KeyMap.forKey(GLFW.GLFW_KEY_9, 0x0A));
	}

	@Test
	void modifierLeftRightAndExtendedFlagsMatchWindows() {
		Win32KeyMap.KeySpec lShift = Win32KeyMap.forKey(GLFW.GLFW_KEY_LEFT_SHIFT, 0x2A);
		Win32KeyMap.KeySpec rShift = Win32KeyMap.forKey(GLFW.GLFW_KEY_RIGHT_SHIFT, 0x36);
		Win32KeyMap.KeySpec lCtrl = Win32KeyMap.forKey(GLFW.GLFW_KEY_LEFT_CONTROL, 0x1D);
		Win32KeyMap.KeySpec rCtrl = Win32KeyMap.forKey(GLFW.GLFW_KEY_RIGHT_CONTROL, 0x11D);
		Win32KeyMap.KeySpec lAlt = Win32KeyMap.forKey(GLFW.GLFW_KEY_LEFT_ALT, 0x38);
		Win32KeyMap.KeySpec rAlt = Win32KeyMap.forKey(GLFW.GLFW_KEY_RIGHT_ALT, 0x138);

		assertEquals(new Win32KeyMap.KeySpec(0xA0, 0x2A, false), lShift);
		assertEquals(new Win32KeyMap.KeySpec(0xA1, 0x36, false), rShift);
		assertEquals(new Win32KeyMap.KeySpec(0xA2, 0x1D, false), lCtrl);
		assertEquals(new Win32KeyMap.KeySpec(0xA3, 0x1D, true), rCtrl);
		assertEquals(new Win32KeyMap.KeySpec(0xA4, 0x38, false), lAlt);
		assertEquals(new Win32KeyMap.KeySpec(0xA5, 0x38, true), rAlt);
	}

	@Test
	void arrowAndNavigationKeysAreExtendedEvenWithoutScancodeBit() {
		Win32KeyMap.KeySpec up = Win32KeyMap.forKey(GLFW.GLFW_KEY_UP, 0);
		assertNotNull(up);
		assertEquals(0x26, up.vk());
		assertTrue(up.extended());

		Win32KeyMap.KeySpec kpEnter = Win32KeyMap.forKey(GLFW.GLFW_KEY_KP_ENTER, 0);
		assertNotNull(kpEnter);
		assertEquals(0x0D, kpEnter.vk());
		assertTrue(kpEnter.extended());

		Win32KeyMap.KeySpec enter = Win32KeyMap.forKey(GLFW.GLFW_KEY_ENTER, 0);
		assertNotNull(enter);
		assertEquals(0x0D, enter.vk());
		assertFalse(enter.extended());
	}

	@Test
	void capsLockIsNeverSentExternally() {
		assertNull(Win32KeyMap.forKey(GLFW.GLFW_KEY_CAPS_LOCK, 0x3A));
		assertNull(Win32KeyMap.forKey(GLFW.GLFW_KEY_CAPS_LOCK, 0));
	}

	@Test
	void scancodeOnlyKeysPreserveScanAndExtendedBit() {
		assertEquals(new Win32KeyMap.KeySpec(0, 0x56, false), Win32KeyMap.forKey(GLFW.GLFW_KEY_UNKNOWN, 0x56));
		assertEquals(new Win32KeyMap.KeySpec(0, 0x56, true), Win32KeyMap.forKey(GLFW.GLFW_KEY_UNKNOWN, 0x156));
		assertNull(Win32KeyMap.forKey(GLFW.GLFW_KEY_UNKNOWN, 0));
	}

	@Test
	void mouseButtonsMapCorrectly() {
		assertEquals(new Win32KeyMap.MouseSpec(Win32KeyMap.MOUSEEVENTF_LEFTDOWN, Win32KeyMap.MOUSEEVENTF_LEFTUP, 0),
				Win32KeyMap.forMouseButton(GLFW.GLFW_MOUSE_BUTTON_LEFT));
		assertEquals(new Win32KeyMap.MouseSpec(Win32KeyMap.MOUSEEVENTF_RIGHTDOWN, Win32KeyMap.MOUSEEVENTF_RIGHTUP, 0),
				Win32KeyMap.forMouseButton(GLFW.GLFW_MOUSE_BUTTON_RIGHT));
		assertEquals(new Win32KeyMap.MouseSpec(Win32KeyMap.MOUSEEVENTF_MIDDLEDOWN, Win32KeyMap.MOUSEEVENTF_MIDDLEUP, 0),
				Win32KeyMap.forMouseButton(GLFW.GLFW_MOUSE_BUTTON_MIDDLE));
		assertEquals(
				new Win32KeyMap.MouseSpec(Win32KeyMap.MOUSEEVENTF_XDOWN, Win32KeyMap.MOUSEEVENTF_XUP, Win32KeyMap.XBUTTON1),
				Win32KeyMap.forMouseButton(GLFW.GLFW_MOUSE_BUTTON_4));
		assertEquals(
				new Win32KeyMap.MouseSpec(Win32KeyMap.MOUSEEVENTF_XDOWN, Win32KeyMap.MOUSEEVENTF_XUP, Win32KeyMap.XBUTTON2),
				Win32KeyMap.forMouseButton(GLFW.GLFW_MOUSE_BUTTON_5));
		assertNull(Win32KeyMap.forMouseButton(GLFW.GLFW_MOUSE_BUTTON_6));
		assertNull(Win32KeyMap.forMouseButton(-1));
	}

	@Test
	void jnaInputStructureMatchesWin32AbiSize() {
		if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
			return;
		}

		WinUser.INPUT input = new WinUser.INPUT();
		int expectedSize = Native.POINTER_SIZE == 8 ? 40 : 28;
		assertEquals(expectedSize, input.size());
	}
}
