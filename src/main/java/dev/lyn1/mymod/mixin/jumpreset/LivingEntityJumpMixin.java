package dev.lyn1.mymod.mixin.jumpreset;

import dev.lyn1.mymod.bot.jumpreset.JumpResetController;
import net.minecraft.world.entity.LivingEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class LivingEntityJumpMixin {
	@Inject(method = "jumpFromGround", at = @At("HEAD"))
	private void mymod$jumpHead(CallbackInfo ci) {
		JumpResetController.onJumpFromGround((LivingEntity) (Object) this, true);
	}

	@Inject(method = "jumpFromGround", at = @At("TAIL"))
	private void mymod$jumpTail(CallbackInfo ci) {
		JumpResetController.onJumpFromGround((LivingEntity) (Object) this, false);
	}
}
