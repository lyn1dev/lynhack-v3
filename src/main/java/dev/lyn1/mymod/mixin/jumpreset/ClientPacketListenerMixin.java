package dev.lyn1.mymod.mixin.jumpreset;

import dev.lyn1.mymod.bot.jumpreset.JumpResetController;
import dev.lyn1.mymod.bot.target.BotTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * HEAD hooks run on the network thread before {@code PacketUtils.ensureRunningOnSameThread} queues each packet (and for
 * {@link ClientboundBundlePacket}, unwrap its sub-packets on the network thread because Minecraft dispatches bundled
 * sub-packets only on the game thread). TAIL hooks run only on the game thread, after each packet has been applied.
 */
@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin {
	@Inject(method = "handleBundlePacket", at = @At("HEAD"))
	private void mymod$netBundle(ClientboundBundlePacket packet, CallbackInfo ci) {
		if (!Minecraft.getInstance().isSameThread()) {
			JumpResetController.onNetBundle(packet);
		}
	}

	@Inject(method = "handleSoundEvent", at = @At("HEAD"))
	private void mymod$netSound(ClientboundSoundPacket packet, CallbackInfo ci) {
		if (!Minecraft.getInstance().isSameThread()) {
			JumpResetController.onNetSound(packet);
		}
	}

	@Inject(method = "handleSoundEvent", at = @At("TAIL"))
	private void mymod$soundApplied(ClientboundSoundPacket packet, CallbackInfo ci) {
		if (Minecraft.getInstance().isSameThread()) {
			JumpResetController.onFollowupPacket();
		}
	}

	@Inject(method = "handleSoundEntityEvent", at = @At("HEAD"))
	private void mymod$netSoundEntity(ClientboundSoundEntityPacket packet, CallbackInfo ci) {
		if (!Minecraft.getInstance().isSameThread()) {
			JumpResetController.onNetSoundEntity(packet);
		}
	}

	@Inject(method = "handleSoundEntityEvent", at = @At("TAIL"))
	private void mymod$soundEntityApplied(ClientboundSoundEntityPacket packet, CallbackInfo ci) {
		if (Minecraft.getInstance().isSameThread()) {
			JumpResetController.onFollowupPacket();
		}
	}

	@Inject(method = "handleDamageEvent", at = @At("HEAD"))
	private void mymod$netDamage(ClientboundDamageEventPacket packet, CallbackInfo ci) {
		if (!Minecraft.getInstance().isSameThread()) {
			JumpResetController.onNetDamage(packet);
		}
	}

	/** Game thread only (the network-thread run stops at ensureRunningOnSameThread): may set the bot's target. */
	@Inject(method = "handleDamageEvent", at = @At("TAIL"))
	private void mymod$damageApplied(ClientboundDamageEventPacket packet, CallbackInfo ci) {
		if (Minecraft.getInstance().isSameThread()) {
			BotTarget.onDamageEvent(packet);
			JumpResetController.onDamageApplied(packet);
		}
	}

	@Inject(method = "handleHurtAnimation", at = @At("HEAD"))
	private void mymod$netHurt(ClientboundHurtAnimationPacket packet, CallbackInfo ci) {
		if (!Minecraft.getInstance().isSameThread()) {
			JumpResetController.onNetHurt(packet);
		}
	}

	@Inject(method = "handleHurtAnimation", at = @At("TAIL"))
	private void mymod$hurtApplied(ClientboundHurtAnimationPacket packet, CallbackInfo ci) {
		if (Minecraft.getInstance().isSameThread()) {
			JumpResetController.onFollowupPacket();
		}
	}

	@Inject(method = "handleSetEntityMotion", at = @At("HEAD"))
	private void mymod$netVelocity(ClientboundSetEntityMotionPacket packet, CallbackInfo ci) {
		if (!Minecraft.getInstance().isSameThread()) {
			JumpResetController.onNetVelocity(packet);
		}
	}

	@Inject(method = "handleSetEntityMotion", at = @At("TAIL"))
	private void mymod$velocityApplied(ClientboundSetEntityMotionPacket packet, CallbackInfo ci) {
		if (Minecraft.getInstance().isSameThread()) {
			JumpResetController.onVelocityApplied(packet);
		}
	}
}
