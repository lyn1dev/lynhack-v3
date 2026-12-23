package dev.lyn1.mymod.mixin.jumpreset;

import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Player.class)
public interface PlayerAccessor {
	/** Mirrors {@code Player.canPlayerFitWithinBlocksAndEntitiesWhen(Pose)}. */
	@Invoker("canPlayerFitWithinBlocksAndEntitiesWhen")
	boolean mymod$canFit(Pose pose);
}
