package de.devin.pipesnphysics.engine.core;

/** A node of a pipe network as the core sees it: the same shape as the game-side graph node, in core terms. */
public record Node(int index, Cell pos, Kind kind, double worldY,
                   Face pumpFacing, Face openFace, Face accessFace, Face gateFlow) {
    public enum Kind { HANDLER, PUMP, JUNCTION, OPEN_END, CLOSED_GATE }

    public boolean isHandler() { return kind == Kind.HANDLER; }
    public boolean isPump() { return kind == Kind.PUMP; }
    public boolean isJunction() { return kind == Kind.JUNCTION; }
    public boolean isOpenEnd() { return kind == Kind.OPEN_END; }
    public boolean isClosedGate() { return kind == Kind.CLOSED_GATE; }
    public boolean isOneWayGate() { return gateFlow != null; }

    /** The cell a pump pushes into, or null while its facing is unresolved. */
    public Cell pushCell() {
        return pumpFacing == null ? null : pos.relative(pumpFacing);
    }

    /** The cell a pump pulls from, or null while its facing is unresolved. */
    public Cell pullCell() {
        return pumpFacing == null ? null : pos.relative(pumpFacing.opposite());
    }
}
