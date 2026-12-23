package dev.lyn1.mymod.input;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * The game's controls as {@link VKey}s. Each one presses whatever key the control is bound to when the press goes
 * down, so rebinding controls doesn't break the bot. A control that is unbound makes the press
 * {@link PressHandle.State#REJECTED REJECTED}.
 */
public final class GameKeys {
	private GameKeys() {
	}

	public static VKey forward() {
		return VKey.bound(options().keyUp);
	}

	public static VKey back() {
		return VKey.bound(options().keyDown);
	}

	public static VKey left() {
		return VKey.bound(options().keyLeft);
	}

	public static VKey right() {
		return VKey.bound(options().keyRight);
	}

	public static VKey jump() {
		return VKey.bound(options().keyJump);
	}

	public static VKey sneak() {
		return VKey.bound(options().keyShift);
	}

	public static VKey sprint() {
		return VKey.bound(options().keySprint);
	}

	public static VKey attack() {
		return VKey.bound(options().keyAttack);
	}

	public static VKey use() {
		return VKey.bound(options().keyUse);
	}

	public static VKey pickItem() {
		return VKey.bound(options().keyPickItem);
	}

	public static VKey drop() {
		return VKey.bound(options().keyDrop);
	}

	public static VKey swapOffhand() {
		return VKey.bound(options().keySwapOffhand);
	}

	public static VKey inventory() {
		return VKey.bound(options().keyInventory);
	}

	public static VKey chat() {
		return VKey.bound(options().keyChat);
	}

	/** Hotbar slot 1 to 9. */
	public static VKey hotbar(int slot) {
		KeyMapping[] slots = options().keyHotbarSlots;

		if (slot < 1 || slot > slots.length) {
			throw new IllegalArgumentException("Hotbar slot must be 1 to " + slots.length + ", was " + slot);
		}

		return VKey.bound(slots[slot - 1]);
	}

	private static net.minecraft.client.Options options() {
		return Minecraft.getInstance().options;
	}
}
