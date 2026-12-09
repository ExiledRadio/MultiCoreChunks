package com.exiledradio.multicore.mixin.guard;

import com.exiledradio.multicore.population.GeneratorGuard;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** P6.1: a chunk lookup outside a guarded generator's area (or of one not loaded) stops it. */
@Mixin(ChunkProviderServer.class)
public abstract class ChunkProviderGuardMixin {

    @Inject(method = "provideChunk", at = @At("HEAD"), cancellable = true)
    private void multicore$guardProvide(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        Object c = GeneratorGuard.provide((ChunkProviderServer) (Object) this, x, z, false);
        if (c != GeneratorGuard.GO_ON) {
            cir.setReturnValue((Chunk) c);
        }
    }

    @Inject(method = "loadChunk(II)Lnet/minecraft/world/chunk/Chunk;", at = @At("HEAD"), cancellable = true)
    private void multicore$guardLoad(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        Object c = GeneratorGuard.provide((ChunkProviderServer) (Object) this, x, z, true);
        if (c != GeneratorGuard.GO_ON) {
            cir.setReturnValue((Chunk) c);
        }
    }
}
