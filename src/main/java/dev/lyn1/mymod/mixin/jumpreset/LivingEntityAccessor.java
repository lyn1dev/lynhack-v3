package dev.lyn1.mymod.mixin.jumpreset;

import net.minecraft.world.entity.LivingEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(LivingEntity.class)
public interface LivingEntityAccessor {
	/** Ticks left before the entity can jump again. */
	@Accessor("noJumpDelay")
	int mymod$getNoJumpDelay();
}
