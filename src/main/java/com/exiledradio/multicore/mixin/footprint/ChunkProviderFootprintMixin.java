package com.exiledradio.multicore.mixin.footprint;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.debug.Footprint;

import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;

/** debug.footprint: chunks loaded or generated during population. */
@Mixin(ChunkProviderServer.class)
public abstract class ChunkProviderFootprintMixin {

    @Inject(method = "provideChunk", at = @At("HEAD"))
    private void multicore$footprintChunk(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        ChunkProviderServer self = (ChunkProviderServer) (Object) this;
        if (self.getLoadedChunk(x, z) == null) {
            Footprint.chunk(self.world);
        }
    }
}
