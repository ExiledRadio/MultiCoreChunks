package com.exiledradio.multicore.mixin.footprint;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.debug.Footprint;

import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.IChunkGenerator;

/** debug.footprint: see {@link Footprint}. */
@Mixin(Chunk.class)
public abstract class ChunkFootprintMixin {

    @Inject(method = "populate(Lnet/minecraft/world/gen/IChunkGenerator;)V", at = @At("HEAD"))
    private void multicore$footprintEnter(IChunkGenerator generator, CallbackInfo ci) {
        Chunk self = (Chunk) (Object) this;
        Footprint.enter(self.getWorld(), self.x, self.z);
        Footprint.populated();
    }

    @Inject(method = "populate(Lnet/minecraft/world/gen/IChunkGenerator;)V", at = @At("RETURN"))
    private void multicore$footprintLeave(IChunkGenerator generator, CallbackInfo ci) {
        Footprint.leave(((Chunk) (Object) this).getWorld());
    }
}
