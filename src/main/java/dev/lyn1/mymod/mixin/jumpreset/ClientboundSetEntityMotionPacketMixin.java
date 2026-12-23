package dev.lyn1.mymod.mixin.jumpreset;

import dev.lyn1.mymod.bot.jumpreset.HitStamp;
import dev.lyn1.mymod.bot.jumpreset.HitStampHolder;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ClientboundSetEntityMotionPacket.class)
abstract class ClientboundSetEntityMotionPacketMixin implements HitStampHolder {
	@Unique
	private volatile @Nullable HitStamp mymod$hitStamp;

	@Override
	public @Nullable HitStamp mymod$getHitStamp() {
		return mymod$hitStamp;
	}

	@Override
	public void mymod$setHitStamp(@Nullable HitStamp stamp) {
		mymod$hitStamp = stamp;
	}
}
