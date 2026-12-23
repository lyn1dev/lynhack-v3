package dev.lyn1.mymod.mixin.input;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import dev.lyn1.mymod.input.VirtualKeyboard;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Makes the game's direct key polling see virtual keys too, like a real held key: closing a screen restores held
 * movement keys ({@code KeyMapping.setAll}), and Shift/Ctrl/Alt checks see virtual modifiers.
 */
@Mixin(InputConstants.class)
abstract class InputConstantsMixin {
	@Inject(method = "isKeyDown", at = @At("RETURN"), cancellable = true)
	private static void mymod$virtualKeyDown(Window window, int key, CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ() && VirtualKeyboard.isKeyDown(key)) {
			cir.setReturnValue(true);
		}
	}
}
