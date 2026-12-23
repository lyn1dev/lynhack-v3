package dev.lyn1.mymod.mixin.jumpreset;

import net.minecraft.client.player.LocalPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(LocalPlayer.class)
public interface LocalPlayerAccessor {
	/** Ticks left in the double-tap-W sprint trigger window. */
	@Accessor("sprintTriggerTime")
	int mymod$getSprintTriggerTime();

	/** Mirrors {@code LocalPlayer.isSprintingPossible(boolean allowInShallowWater)}. */
	@Invoker("isSprintingPossible")
	boolean mymod$isSprintingPossible(boolean allowInShallowWater);

	/** Mirrors {@code LocalPlayer.isSlowDueToUsingItem()}. */
	@Invoker("isSlowDueToUsingItem")
	boolean mymod$isSlowDueToUsingItem();
}
