package dev.lyn1.mymod.mixin.input;

import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The mouse handler's GLFW button entry point, used by the virtual keyboard. */
@Mixin(MouseHandler.class)
public interface MouseHandlerInvoker {
	@Invoker("onButton")
	void mymod$onButton(long window, MouseButtonInfo info, int action);
}
