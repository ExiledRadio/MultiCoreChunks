package com.exiledradio.multicore.mixin.population;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.population.CascadeDeferral;

import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.IChunkGenerator;

/** population.deferCascades: see {@link CascadeDeferral}. */
@Mixin(Chunk.class)
public abstract class ChunkPopulateMixin {

    @Inject(method = "populate(Lnet/minecraft/world/chunk/IChunkProvider;Lnet/minecraft/world/gen/IChunkGenerator;)V",
            at = @At("HEAD"), cancellable = true)
    private void multicore$deferCascade(IChunkProvider provider, IChunkGenerator generator, CallbackInfo ci) {
        if (CascadeDeferral.defer((Chunk) (Object) this)) {
            ci.cancel();
        }
    }

    @Inject(method = "populate(Lnet/minecraft/world/gen/IChunkGenerator;)V", at = @At("HEAD"))
    private void multicore$enterPopulation(IChunkGenerator generator, CallbackInfo ci) {
        CascadeDeferral.enter();
    }

    @Inject(method = "populate(Lnet/minecraft/world/gen/IChunkGenerator;)V", at = @At("RETURN"))
    private void multicore$leavePopulation(IChunkGenerator generator, CallbackInfo ci) {
        CascadeDeferral.leave();
    }
}
