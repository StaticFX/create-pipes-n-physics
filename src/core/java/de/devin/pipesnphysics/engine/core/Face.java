package de.devin.pipesnphysics.engine.core;

/** One of a cell's six faces — the core's own direction, so the engine needs no game types to reason about where fluid goes. */
public enum Face {
    DOWN(0, -1, 0), UP(0, 1, 0), NORTH(0, 0, -1), SOUTH(0, 0, 1), WEST(-1, 0, 0), EAST(1, 0, 0);

    private final int dx;
    private final int dy;
    private final int dz;

    Face(int dx, int dy, int dz) {
        this.dx = dx;
        this.dy = dy;
        this.dz = dz;
    }

    public int dx() { return dx; }
    public int dy() { return dy; }
    public int dz() { return dz; }

    public boolean vertical() { return dy != 0; }

    public Face opposite() {
        return switch (this) {
            case DOWN -> UP;
            case UP -> DOWN;
            case NORTH -> SOUTH;
            case SOUTH -> NORTH;
            case WEST -> EAST;
            case EAST -> WEST;
        };
    }

    /** The face pointing along a unit step, or null when the step is not one of the six. */
    public static Face fromDelta(int dx, int dy, int dz) {
        for (Face face : values()) {
            if (face.dx == dx && face.dy == dy && face.dz == dz) return face;
        }
        return null;
    }
}
