package com.exiledradio.multicore.mixin.compat.ccguard;

import com.exiledradio.multicore.population.GeneratorGuard;
import net.minecraft.world.World;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraftforge.fml.common.IWorldGenerator;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Random;

/** P6.1: Caves &amp; Cliffs' generator loop (OreHeights, both passes) runs each generator through GeneratorGuard. */
@Mixin(targets = "com.exiledradio.cavesandcliffsbackport.ores.OreHeights", remap = false)
public abstract class OreHeightsGuardMixin {

    @Redirect(method = "generateWorld", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/fml/common/IWorldGenerator;generate(Ljava/util/Random;IILnet/minecraft/world/World;Lnet/minecraft/world/gen/IChunkGenerator;Lnet/minecraft/world/chunk/IChunkProvider;)V"))
    private static void multicore$guardGenerate(IWorldGenerator generator, Random random, int x, int z, World world,
                                                IChunkGenerator chunkGenerator, IChunkProvider chunkProvider) {
        GeneratorGuard.generate(generator, random, x, z, world, chunkGenerator, chunkProvider);
    }
}
