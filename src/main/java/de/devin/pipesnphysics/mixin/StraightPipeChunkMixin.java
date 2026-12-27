package de.devin.pipesnphysics.mixin;

import com.simibubi.create.content.fluids.pipes.StraightPipeBlockEntity;
import de.devin.pipesnphysics.client.render.StraightPipeChunk;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Remembers which of a chunk's block entities are straight pipes. The list is built the first time the
 * renderer asks and dropped whenever a block entity is added, removed or cleared. The one other place
 * vanilla changes the map, {@code getBlockEntity}, only discards entities already marked removed, and
 * the renderer skips those.
 */
@Mixin(LevelChunk.class)
public abstract class StraightPipeChunkMixin implements StraightPipeChunk {
    @Unique
    private List<StraightPipeBlockEntity> pipesnphysics$straightPipes;

    @Override
    public List<StraightPipeBlockEntity> pipesnphysics$straightPipes() {
        List<StraightPipeBlockEntity> pipes = pipesnphysics$straightPipes;
        if (pipes == null) {
            pipes = new ArrayList<>(0);
            for (BlockEntity be : ((LevelChunk) (Object) this).getBlockEntities().values()) {
                if (be instanceof StraightPipeBlockEntity pipe) pipes.add(pipe);
            }
            pipesnphysics$straightPipes = pipes;
        }
        return pipes;
    }

    @Inject(method = "setBlockEntity", at = @At("RETURN"))
    private void pipesnphysics$onSet(BlockEntity blockEntity, CallbackInfo ci) {
        pipesnphysics$straightPipes = null;
    }

    @Inject(method = "removeBlockEntity", at = @At("RETURN"))
    private void pipesnphysics$onRemove(BlockPos pos, CallbackInfo ci) {
        pipesnphysics$straightPipes = null;
    }

    @Inject(method = "clearAllBlockEntities", at = @At("RETURN"))
    private void pipesnphysics$onClear(CallbackInfo ci) {
        pipesnphysics$straightPipes = null;
    }
}
