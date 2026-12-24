package de.devin.pipesnphysics.client.render;

import com.simibubi.create.content.fluids.pipes.StraightPipeBlockEntity;

import java.util.List;

/**
 * A chunk that knows its own straight pipes, so {@link PipeFluidRenderer} does not have to walk every
 * block entity in view each frame to find them. Implemented on {@code LevelChunk} by a client mixin.
 */
public interface StraightPipeChunk {
    /** The chunk's straight pipes, in block-entity order. Client render thread only. */
    List<StraightPipeBlockEntity> pipesnphysics$straightPipes();
}
