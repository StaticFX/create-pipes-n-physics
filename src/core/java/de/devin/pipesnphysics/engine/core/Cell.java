package de.devin.pipesnphysics.engine.core;

/** A block position as the core sees it: a value with neighbours and nothing else. */
public record Cell(int x, int y, int z) {
    public Cell relative(Face face) {
        return new Cell(x + face.dx(), y + face.dy(), z + face.dz());
    }

    public String toShortString() {
        return x + ", " + y + ", " + z;
    }
}
