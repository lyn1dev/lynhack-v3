package dev.lyn1.mymod.mixin.input;

import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The keyboard handler's GLFW entry points, used by the virtual keyboard. */
@Mixin(KeyboardHandler.class)
public interface KeyboardHandlerInvoker {
	@Invoker("keyPress")
	void mymod$keyPress(long window, int action, KeyEvent event);

	@Invoker("charTyped")
	void mymod$charTyped(long window, CharacterEvent event);
}
