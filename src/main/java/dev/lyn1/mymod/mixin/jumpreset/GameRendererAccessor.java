package dev.lyn1.mymod.mixin.jumpreset;

import net.minecraft.client.renderer.GameRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(GameRenderer.class)
public interface GameRendererAccessor {
	@Accessor("fovModifier")
	float mymod$getFovModifier();

	@Accessor("oldFovModifier")
	float mymod$getOldFovModifier();
}
