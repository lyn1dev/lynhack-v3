package dev.lyn1.mymod.bot.jumpreset;

import org.jspecify.annotations.Nullable;

/**
 * Added to {@code ClientboundSetEntityMotionPacket} by a mixin, so the network thread can attach what it saw to the
 * packet before the game queues it for the game thread. The game's packet queue is a concurrent queue, so a value set
 * before queueing is visible when the game thread takes the packet out.
 */
public interface HitStampHolder {
	@Nullable HitStamp mymod$getHitStamp();

	void mymod$setHitStamp(@Nullable HitStamp stamp);
}
