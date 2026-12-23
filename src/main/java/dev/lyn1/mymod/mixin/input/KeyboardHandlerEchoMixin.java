package dev.lyn1.mymod.mixin.input;

import dev.lyn1.mymod.input.ExternalInput;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.util.Util;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Drops the OS-level echo of our own Windows {@code SendInput} keyboard events once they reach
 * {@code KeyboardHandler}, after GLFW has updated {@code glfwGetKey} and invoked any GLFW key callbacks. Runs at high
 * priority ({@code 100}) so standard {@code KeyboardHandler} mixins don't see duplicate presses either.
 */
@Mixin(value = KeyboardHandler.class, priority = 100)
abstract class KeyboardHandlerEchoMixin {
	@Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
	private void mymod$suppressKeyEcho(long window, int action, KeyEvent event, CallbackInfo ci) {
		if (ExternalInput.echoFilter().shouldSuppressKey(event.key(), event.scancode(), action, event.modifiers(),
				Util.getNanos())) {
			ci.cancel();
		}
	}

	@Inject(method = "charTyped", at = @At("HEAD"), cancellable = true)
	private void mymod$suppressCharEcho(long window, CharacterEvent event, CallbackInfo ci) {
		if (ExternalInput.echoFilter().shouldSuppressChar(event.codepoint(), Util.getNanos())) {
			ci.cancel();
		}
	}
}
