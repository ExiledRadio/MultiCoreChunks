package com.exiledradio.multicore.mixin.guard;

import com.exiledradio.multicore.population.GeneratorGuard;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.storage.MapStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** P6.1 guard hooks on World: writes journaled, spawns, tile list adds and notices held (see GeneratorGuard). */
@Mixin(World.class)
public abstract class WorldGuardMixin {

    @Inject(method = "setBlockState(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/state/IBlockState;I)Z", at = @At("HEAD"))
    private void multicore$guardWrite(BlockPos pos, IBlockState state, int flags, CallbackInfoReturnable<Boolean> cir) {
        GeneratorGuard.write((World) (Object) this, pos);
    }

    @Inject(method = "getTileEntity", at = @At("HEAD"))
    private void multicore$guardTileRead(BlockPos pos, CallbackInfoReturnable<TileEntity> cir) {
        GeneratorGuard.tileRead((World) (Object) this, pos);
    }

    @Inject(method = "spawnEntity", at = @At("HEAD"), cancellable = true)
    private void multicore$guardEntity(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (GeneratorGuard.entity((World) (Object) this, entity)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "addTileEntity", at = @At("HEAD"), cancellable = true)
    private void multicore$guardTileAdd(TileEntity te, CallbackInfoReturnable<Boolean> cir) {
        if (GeneratorGuard.tileAdd((World) (Object) this, te)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "removeTileEntity", at = @At("HEAD"), cancellable = true)
    private void multicore$guardTileRemove(BlockPos pos, CallbackInfo ci) {
        if (GeneratorGuard.tileRemove((World) (Object) this, pos)) {
            ci.cancel();
        }
    }

    @Inject(method = "setTileEntity", at = @At("HEAD"), cancellable = true)
    private void multicore$guardTileSet(BlockPos pos, TileEntity te, CallbackInfo ci) {
        if (GeneratorGuard.tileSet((World) (Object) this, pos, te)) {
            ci.cancel();
        }
    }

    @Inject(method = "markTileEntityForRemoval", at = @At("HEAD"), cancellable = true)
    private void multicore$guardTileMark(TileEntity te, CallbackInfo ci) {
        if (GeneratorGuard.tileMark((World) (Object) this, te)) {
            ci.cancel();
        }
    }

    @Inject(method = "notifyLightSet", at = @At("HEAD"), cancellable = true)
    private void multicore$guardLightSet(BlockPos pos, CallbackInfo ci) {
        if (GeneratorGuard.lightSet((World) (Object) this, pos)) {
            ci.cancel();
        }
    }

    @Inject(method = "notifyBlockUpdate", at = @At("HEAD"), cancellable = true)
    private void multicore$guardNotice(BlockPos pos, IBlockState oldState, IBlockState newState, int flags, CallbackInfo ci) {
        if (GeneratorGuard.notice((World) (Object) this, pos, oldState, newState, flags)) {
            ci.cancel();
        }
    }

    @Inject(method = "getPerWorldStorage", at = @At("HEAD"), remap = false)
    private void multicore$guardPerWorld(CallbackInfoReturnable<MapStorage> cir) {
        GeneratorGuard.worldData((World) (Object) this);
    }

    @Inject(method = "getMapStorage", at = @At("HEAD"))
    private void multicore$guardMapStorage(CallbackInfoReturnable<MapStorage> cir) {
        GeneratorGuard.worldData((World) (Object) this);
    }
}
