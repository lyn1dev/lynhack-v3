package dev.lyn1.mymod.mixin.fight;

import dev.lyn1.mymod.bot.fight.ServerSprintMirror;
import net.minecraft.client.player.LocalPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Follows the sprint state the client last sent to the server (START_SPRINTING / STOP_SPRINTING). */
@Mixin(LocalPlayer.class)
abstract class LocalPlayerSprintMixin {
	@Shadow
	private boolean wasSprinting;

	@Inject(method = "sendIsSprintingIfNeeded", at = @At("TAIL"))
	private void mymod$afterSprintSync(CallbackInfo ci) {
		ServerSprintMirror.afterSprintSync((LocalPlayer) (Object) this, wasSprinting);
	}
}
