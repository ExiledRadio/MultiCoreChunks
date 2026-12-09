package com.exiledradio.multicore.mixin.guard;

import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(World.class)
public interface WorldImmediateAccessor {
    @Accessor("scheduledUpdatesAreImmediate")
    boolean multicore$immediate();
}
