package de.devin.pipesnphysics.engine.net;

import net.minecraft.network.RegistryFriendlyByteBuf;

/**
 * The raw solve behind a goggle readout, sent only to clients in goggle expert mode. Unknown heads
 * are NaN, {@code cell} is -1 on a junction, and {@code reason}/{@code settle} are enum ordinals or -1.
 */
public record PipeExpert(
        int solvedMb,
        float head,
        float cellY,
        float headA,
        float headB,
        int cell,
        int runLength,
        int capacityMb,
        int nodes,
        int runs,
        byte reason,
        byte settle,
        int solveAge,
        int[] recent
) {
    void write(RegistryFriendlyByteBuf buf) {
        buf.writeVarInt(solvedMb);
        buf.writeFloat(head);
        buf.writeFloat(cellY);
        buf.writeFloat(headA);
        buf.writeFloat(headB);
        buf.writeVarInt(cell + 1);
        buf.writeVarInt(runLength);
        buf.writeVarInt(capacityMb);
        buf.writeVarInt(nodes);
        buf.writeVarInt(runs);
        buf.writeByte(reason);
        buf.writeByte(settle);
        buf.writeVarInt(solveAge + 1);
        buf.writeVarIntArray(recent);
    }

    static PipeExpert read(RegistryFriendlyByteBuf buf) {
        return new PipeExpert(buf.readVarInt(), buf.readFloat(), buf.readFloat(), buf.readFloat(),
                buf.readFloat(), buf.readVarInt() - 1, buf.readVarInt(), buf.readVarInt(),
                buf.readVarInt(), buf.readVarInt(), buf.readByte(), buf.readByte(),
                buf.readVarInt() - 1, buf.readVarIntArray(64));
    }
}
