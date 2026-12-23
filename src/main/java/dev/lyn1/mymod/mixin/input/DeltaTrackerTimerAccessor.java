package dev.lyn1.mymod.mixin.input;

import it.unimi.dsi.fastutil.floats.FloatUnaryOperator;
import net.minecraft.client.DeltaTracker;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The frame timer's tick bookkeeping, used to work out when each tick was due. */
@Mixin(DeltaTracker.Timer.class)
public interface DeltaTrackerTimerAccessor {
	@Accessor("deltaTickResidual")
	float mymod$getDeltaTickResidual();

	@Accessor("lastMs")
	long mymod$getLastMs();

	@Accessor("msPerTick")
	float mymod$getMsPerTick();

	@Accessor("targetMsptProvider")
	FloatUnaryOperator mymod$getTargetMsptProvider();
}
