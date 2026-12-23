package dev.lyn1.mymod.mixin.input;

import dev.lyn1.mymod.input.ExternalInput;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.util.Util;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Drops the OS-level echo of our own Windows {@code SendInput} mouse button events once they reach
 * {@code MouseHandler}, after GLFW has updated {@code glfwGetMouseButton} and invoked any GLFW mouse callbacks. Runs at
 * high priority ({@code 100}) so standard {@code MouseHandler} mixins don't double-count clicks.
 */
@Mixin(value = MouseHandler.class, priority = 100)
abstract class MouseHandlerEchoMixin {
	@Inject(method = "onButton", at = @At("HEAD"), cancellable = true)
	private void mymod$suppressMouseEcho(long window, MouseButtonInfo info, int action, CallbackInfo ci) {
		if (ExternalInput.echoFilter().shouldSuppressMouse(info.button(), action, Util.getNanos())) {
			ci.cancel();
		}
	}
}
