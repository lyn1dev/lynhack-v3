package dev.lyn1.mymod.mixin.target;

import dev.lyn1.mymod.bot.fight.FightController;
import dev.lyn1.mymod.bot.target.BotTarget;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every melee attack the client sends (a click on an entity, or bot code calling it) can set or switch the target. */
@Mixin(MultiPlayerGameMode.class)
abstract class MultiPlayerGameModeMixin {
	@Inject(method = "attack", at = @At("HEAD"))
	private void mymod$attack(Player player, Entity target, CallbackInfo ci) {
		FightController.onAttack(player, target);
		BotTarget.onBotAttack(player, target);
	}
}
