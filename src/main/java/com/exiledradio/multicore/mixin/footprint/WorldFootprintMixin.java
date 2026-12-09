package com.exiledradio.multicore.mixin.footprint;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.debug.Footprint;

import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.storage.MapStorage;

/** debug.footprint: see {@link Footprint}. */
@Mixin(World.class)
public abstract class WorldFootprintMixin {

    @Inject(method = "setBlockState(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/state/IBlockState;I)Z", at = @At("HEAD"))
    private void multicore$footprintWrite(BlockPos pos, IBlockState state, int flags, CallbackInfoReturnable<Boolean> cir) {
        Footprint.write((World) (Object) this, pos);
    }

    @Inject(method = "getBlockState", at = @At("HEAD"))
    private void multicore$footprintRead(BlockPos pos, CallbackInfoReturnable<IBlockState> cir) {
        Footprint.read((World) (Object) this, pos);
    }

    @Inject(method = "spawnEntity", at = @At("HEAD"))
    private void multicore$footprintEntity(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        Footprint.entity((World) (Object) this);
    }

    @Inject(method = "setTileEntity", at = @At("HEAD"))
    private void multicore$footprintTile(BlockPos pos, TileEntity te, CallbackInfo ci) {
        Footprint.tile((World) (Object) this);
    }

    @Inject(method = "getPerWorldStorage", at = @At("HEAD"), remap = false)
    private void multicore$footprintPerWorld(CallbackInfoReturnable<MapStorage> cir) {
        Footprint.worldData((World) (Object) this);
    }

    @Inject(method = "getMapStorage", at = @At("HEAD"))
    private void multicore$footprintMapStorage(CallbackInfoReturnable<MapStorage> cir) {
        Footprint.worldData((World) (Object) this);
    }
}
