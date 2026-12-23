package dev.lyn1.mymod.mixin.input;

import net.minecraft.client.KeyMapping;

import com.mojang.blaze3d.platform.InputConstants;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(KeyMapping.class)
public interface KeyMappingAccessor {
	/** The key this mapping is bound to right now. */
	@Accessor("key")
	InputConstants.Key mymod$getKey();

	/** Clicks waiting to be consumed. */
	@Accessor("clickCount")
	int mymod$getClickCount();
}
