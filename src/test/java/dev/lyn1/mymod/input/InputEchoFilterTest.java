package dev.lyn1.mymod.input;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

class InputEchoFilterTest {
	private static final long TTL = 200_000_000L; // 200 ms
	private InputEchoFilter filter;

	@BeforeEach
	void setUp() {
		filter = new InputEchoFilter(TTL);
	}

	@Test
	void virtualDispatchIsNeverSuppressedEvenWhenEchoPending() {
		filter.recordKeyEcho(GLFW.GLFW_KEY_SPACE, 0x39, true, 1_000L);
		filter.recordCharEcho(' ', 1_000L);
		filter.recordMouseEcho(GLFW.GLFW_MOUSE_BUTTON_LEFT, true, 1_000L);

		filter.beginVirtualDispatch();
		try {
			assertFalse(filter.shouldSuppressKey(GLFW.GLFW_KEY_SPACE, 0x39, GLFW.GLFW_PRESS, 0, 2_000L));
			assertFalse(filter.shouldSuppressChar(' ', 2_000L));
			assertFalse(filter.shouldSuppressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_PRESS, 2_000L));
		} finally {
			filter.endVirtualDispatch();
		}

		// The pending echoes were not consumed during virtual dispatch, so the delayed OS echoes are still caught.
		assertTrue(filter.shouldSuppressKey(GLFW.GLFW_KEY_SPACE, 0x39, GLFW.GLFW_PRESS, 0, 3_000L));
		assertTrue(filter.shouldSuppressChar(' ', 3_000L));
		assertTrue(filter.shouldSuppressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_PRESS, 3_000L));
	}

	@Test
	void echoesAreConsumedOnceAndRealUserInputPassesThrough() {
		filter.recordKeyEcho(GLFW.GLFW_KEY_SPACE, 0x39, true, 10_000L);

		// Different key from the human passes straight through.
		assertFalse(filter.shouldSuppressKey(GLFW.GLFW_KEY_J, 0x24, GLFW.GLFW_PRESS, 0, 15_000L));
		// Opposite action passes straight through.
		assertFalse(filter.shouldSuppressKey(GLFW.GLFW_KEY_SPACE, 0x39, GLFW.GLFW_RELEASE, 0, 15_000L));
		// Exact echo is suppressed once.
		assertTrue(filter.shouldSuppressKey(GLFW.GLFW_KEY_SPACE, 0x39, GLFW.GLFW_PRESS, 0, 15_000L));
		// A second press on SPACE (human) passes through.
		assertFalse(filter.shouldSuppressKey(GLFW.GLFW_KEY_SPACE, 0x39, GLFW.GLFW_PRESS, 0, 16_000L));
	}

	@Test
	void rapidDownAndUpInSameFrameAreBothSuppressed() {
		filter.recordKeyEcho(GLFW.GLFW_KEY_SPACE, 0x39, true, 1_000L);
		filter.recordKeyEcho(GLFW.GLFW_KEY_SPACE, 0x39, false, 2_000L);

		assertTrue(filter.hasPendingKeyRelease(GLFW.GLFW_KEY_SPACE, 0x39, 3_000L));
		assertTrue(filter.shouldSuppressKey(GLFW.GLFW_KEY_SPACE, 0x39, GLFW.GLFW_PRESS, 0, 5_000L));
		assertTrue(filter.shouldSuppressKey(GLFW.GLFW_KEY_SPACE, 0x39, GLFW.GLFW_RELEASE, 0, 5_001L));
		assertFalse(filter.hasPendingKeyRelease(GLFW.GLFW_KEY_SPACE, 0x39, 5_002L));
	}

	@Test
	void expiredEchoDoesNotSwallowLaterHumanPress() {
		filter.recordKeyEcho(GLFW.GLFW_KEY_W, 0x11, true, 1_000L);
		filter.recordMouseEcho(GLFW.GLFW_MOUSE_BUTTON_LEFT, true, 1_000L);
		filter.recordCharEcho('w', 1_000L);

		long afterTtl = 1_000L + TTL + 1L;
		assertFalse(filter.shouldSuppressKey(GLFW.GLFW_KEY_W, 0x11, GLFW.GLFW_PRESS, 0, afterTtl));
		assertFalse(filter.shouldSuppressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_PRESS, afterTtl));
		assertFalse(filter.shouldSuppressChar('w', afterTtl));
	}

	@Test
	void osRepeatSuppressedOnlyForHeldExternalKeysAndSuppressesMatchingRepeatChar() {
		filter.setHeldKey(GLFW.GLFW_KEY_W, 0x11, true);

		// Repeat on held W is suppressed, and schedules char echo for 'w'/'W'.
		assertTrue(filter.shouldSuppressKey(GLFW.GLFW_KEY_W, 0x11, GLFW.GLFW_REPEAT, 0, 10_000L));
		// Even with Caps Lock on (uppercase 'W'), the char echo matches case-insensitively.
		assertTrue(filter.shouldSuppressChar('W', 10_500L));
		// Human typing 'a' is NOT suppressed.
		assertFalse(filter.shouldSuppressChar('a', 10_600L));
		// Repeat on another key (human holding D) is NOT suppressed.
		assertFalse(filter.shouldSuppressKey(GLFW.GLFW_KEY_D, 0x20, GLFW.GLFW_REPEAT, 0, 11_000L));

		filter.setHeldKey(GLFW.GLFW_KEY_W, 0x11, false);
		assertFalse(filter.shouldSuppressKey(GLFW.GLFW_KEY_W, 0x11, GLFW.GLFW_REPEAT, 0, 12_000L));
	}

	@Test
	void ctrlModifiedKeyDoesNotRecordSpuriousCharEcho() {
		// Ctrl+W (like TestWalkKey holding Sprint=Ctrl + W) does not emit WM_CHAR in GLFW.
		filter.maybeRecordCharEchoForKey(GLFW.GLFW_KEY_W, GLFW.GLFW_MOD_CONTROL, 1_000L);
		assertFalse(filter.shouldSuppressChar('w', 2_000L));

		// Unmodified W does emit WM_CHAR and matches regardless of Caps Lock case.
		filter.maybeRecordCharEchoForKey(GLFW.GLFW_KEY_W, 0, 3_000L);
		assertTrue(filter.shouldSuppressChar('W', 4_000L));
	}

	@Test
	void queuedRepeatAheadOfReleaseIsSuppressedUntilReleaseConsumed() {
		filter.setHeldKey(GLFW.GLFW_KEY_W, 0x11, true);
		// Key released externally; OS already queued one last repeat right before WM_KEYUP.
		filter.setHeldKey(GLFW.GLFW_KEY_W, 0x11, false);
		filter.recordKeyEcho(GLFW.GLFW_KEY_W, 0x11, false, 1_000L);

		// Queued repeat ahead of WM_KEYUP is still suppressed along with its char echo.
		assertTrue(filter.shouldSuppressKey(GLFW.GLFW_KEY_W, 0x11, GLFW.GLFW_REPEAT, 0, 2_000L));
		assertTrue(filter.shouldSuppressChar('w', 2_100L));
		// WM_KEYUP arrives and is consumed.
		assertTrue(filter.shouldSuppressKey(GLFW.GLFW_KEY_W, 0x11, GLFW.GLFW_RELEASE, 0, 2_200L));
		// Subsequent human repeat on W is no longer suppressed.
		assertFalse(filter.shouldSuppressKey(GLFW.GLFW_KEY_W, 0x11, GLFW.GLFW_REPEAT, 0, 3_000L));
	}

	@Test
	void preservingPressEchoOnReleasePreventsPhantomStuckKey() {
		// Same-frame press followed by immediate bot-off / focus-loss release before glfwPollEvents.
		filter.recordKeyEcho(GLFW.GLFW_KEY_W, 0x11, true, 1_000L);
		assertTrue(filter.hasPendingKeyPress(GLFW.GLFW_KEY_W, 0x11, 1_500L));
		filter.recordKeyEcho(GLFW.GLFW_KEY_W, 0x11, false, 2_000L);

		// Both queued PRESS and RELEASE echoes are suppressed in order (no phantom stuck key).
		assertTrue(filter.shouldSuppressKey(GLFW.GLFW_KEY_W, 0x11, GLFW.GLFW_PRESS, 0, 3_000L));
		assertTrue(filter.shouldSuppressKey(GLFW.GLFW_KEY_W, 0x11, GLFW.GLFW_RELEASE, 0, 3_001L));
		assertFalse(filter.hasPendingKeyPress(GLFW.GLFW_KEY_W, 0x11, 3_002L));
		assertFalse(filter.hasPendingKeyRelease(GLFW.GLFW_KEY_W, 0x11, 3_002L));
	}

	@Test
	void clearAllDropsEveryPendingEcho() {
		filter.recordKeyEcho(GLFW.GLFW_KEY_W, 0x11, true, 1_000L);
		filter.recordKeyEcho(GLFW.GLFW_KEY_W, 0x11, false, 1_000L);
		filter.recordMouseEcho(GLFW.GLFW_MOUSE_BUTTON_LEFT, true, 1_000L);
		filter.recordCharEcho('w', 1_000L);
		filter.setHeldKey(GLFW.GLFW_KEY_W, 0x11, true);

		filter.clearAll();

		assertFalse(filter.shouldSuppressKey(GLFW.GLFW_KEY_W, 0x11, GLFW.GLFW_PRESS, 0, 2_000L));
		assertFalse(filter.shouldSuppressKey(GLFW.GLFW_KEY_W, 0x11, GLFW.GLFW_RELEASE, 0, 2_000L));
		assertFalse(filter.shouldSuppressKey(GLFW.GLFW_KEY_W, 0x11, GLFW.GLFW_REPEAT, 0, 2_000L));
		assertFalse(filter.shouldSuppressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_PRESS, 2_000L));
		assertFalse(filter.shouldSuppressChar('w', 2_000L));
	}

	@Test
	void scancodeOnlyKeysMatchByScancode() {
		filter.recordKeyEcho(GLFW.GLFW_KEY_UNKNOWN, 0x56, true, 1_000L);

		assertFalse(filter.shouldSuppressKey(GLFW.GLFW_KEY_UNKNOWN, 0x57, GLFW.GLFW_PRESS, 0, 2_000L));
		assertTrue(filter.shouldSuppressKey(GLFW.GLFW_KEY_UNKNOWN, 0x56, GLFW.GLFW_PRESS, 0, 2_000L));
	}

	@Test
	void mouseEchoesMatchPerButtonAndAction() {
		filter.recordMouseEcho(GLFW.GLFW_MOUSE_BUTTON_LEFT, true, 1_000L);
		filter.recordMouseEcho(GLFW.GLFW_MOUSE_BUTTON_LEFT, false, 2_000L);

		assertTrue(filter.hasPendingMouseRelease(GLFW.GLFW_MOUSE_BUTTON_LEFT, 2_500L));
		assertFalse(filter.shouldSuppressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT, GLFW.GLFW_PRESS, 3_000L));
		assertTrue(filter.shouldSuppressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_PRESS, 3_000L));
		assertTrue(filter.shouldSuppressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT, GLFW.GLFW_RELEASE, 3_500L));
		assertFalse(filter.hasPendingMouseRelease(GLFW.GLFW_MOUSE_BUTTON_LEFT, 3_600L));
	}
}
