package dev.lyn1.mymod.mixin.selftest;

import dev.lyn1.mymod.input.selftest.KeyboardSelfTest;
import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lets the keyboard self-test see key mappings exactly when the game reads them. Does nothing unless it runs. */
@Mixin(Minecraft.class)
abstract class MinecraftKeybindsMixin {
	@Inject(method = "handleKeybinds", at = @At("HEAD"))
	private void mymod$beforeKeybinds(CallbackInfo ci) {
		if (KeyboardSelfTest.ENABLED) {
			KeyboardSelfTest.beforeKeybinds();
		}
	}

	@Inject(method = "handleKeybinds", at = @At("TAIL"))
	private void mymod$afterKeybinds(CallbackInfo ci) {
		if (KeyboardSelfTest.ENABLED) {
			KeyboardSelfTest.afterKeybinds();
		}
	}
}
