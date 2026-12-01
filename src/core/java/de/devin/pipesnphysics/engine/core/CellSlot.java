package de.devin.pipesnphysics.engine.core;

/** Where one pipe cell's state really lives — the game's block entity. The core reads and writes it only through {@link CellStore}. */
public interface CellSlot {
    Parcel content();

    void setContent(Parcel content);

    int flowData();

    void setFlowData(int data);

    /** Persist and sync everything changed since the last call. */
    void sync();
}
