package com.exiledradio.multicore.mixin.guard;

import com.exiledradio.multicore.population.GeneratorGuard;
import net.minecraft.block.Block;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.NextTickListEntry;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.structure.StructureBoundingBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** P6.1: scheduled ticks a guarded generator asks for are held (an immediate one, during falling sand, runs). */
@Mixin(WorldServer.class)
public abstract class WorldServerGuardMixin {

    @Inject(method = "updateBlockTick", at = @At("HEAD"), cancellable = true)
    private void multicore$guardTick(BlockPos pos, Block block, int delay, int priority, CallbackInfo ci) {
        if (!((WorldImmediateAccessor) this).multicore$immediate()
                && GeneratorGuard.tick((WorldServer) (Object) this, pos, block, delay, priority, false)) {
            ci.cancel();
        }
    }

    @Inject(method = "scheduleBlockUpdate", at = @At("HEAD"), cancellable = true)
    private void multicore$guardSchedule(BlockPos pos, Block block, int delay, int priority, CallbackInfo ci) {
        if (GeneratorGuard.tick((WorldServer) (Object) this, pos, block, delay, priority, true)) {
            ci.cancel();
        }
    }

    /** A guarded generator asking for pending ticks (Trails & Tales): at a safe point, its held ticks included. */
    @Inject(method = "getPendingBlockUpdates(Lnet/minecraft/world/gen/structure/StructureBoundingBox;Z)Ljava/util/List;",
            at = @At("HEAD"), cancellable = true)
    private void multicore$guardPending(StructureBoundingBox box, boolean remove, CallbackInfoReturnable<List<NextTickListEntry>> cir) {
        List<NextTickListEntry> l = GeneratorGuard.pendingTicks((WorldServer) (Object) this, box, remove);
        if (l != null) {
            cir.setReturnValue(l);
        }
    }
}
