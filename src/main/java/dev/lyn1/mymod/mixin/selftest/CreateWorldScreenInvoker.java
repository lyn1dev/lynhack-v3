package dev.lyn1.mymod.mixin.selftest;

import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(CreateWorldScreen.class)
public interface CreateWorldScreenInvoker {
	/** What the "Create New World" button does. */
	@Invoker("onCreate")
	void mymod$onCreate();
}
