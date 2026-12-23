package dev.lyn1.mymod.mixin.input;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.lyn1.mymod.input.ExternalInput;
import dev.lyn1.mymod.input.VirtualKeyboard;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The frame hook (right after the frame timer decided how many ticks this frame runs, and before queued tasks, packets
 * and ticks run) and the window-focus hook (fires inside GLFW's {@code WM_KILLFOCUS} before GLFW synthesizes key
 * releases).
 */
@Mixin(Minecraft.class)
abstract class MinecraftFrameMixin {
	@WrapOperation(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/DeltaTracker$Timer;advanceTime(JZ)I"))
	private int mymod$afterAdvanceTime(DeltaTracker.Timer timer, long timeMillis, boolean advanceGameTime, Operation<Integer> original) {
		int dueTicks = original.call(timer, timeMillis, advanceGameTime);
		VirtualKeyboard.onFrame(timer, timeMillis, dueTicks);
		return dueTicks;
	}

	@Inject(method = "setWindowActive", at = @At("HEAD"))
	private void mymod$onWindowFocus(boolean active, CallbackInfo ci) {
		if (!active) {
			ExternalInput.onFocusLost();
		}
	}
}
