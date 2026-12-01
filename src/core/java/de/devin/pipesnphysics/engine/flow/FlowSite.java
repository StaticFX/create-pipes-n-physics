package de.devin.pipesnphysics.engine.flow;

import de.devin.pipesnphysics.engine.core.Cell;
import de.devin.pipesnphysics.engine.core.CellSlot;
import de.devin.pipesnphysics.engine.core.Node;
import de.devin.pipesnphysics.engine.core.Parcel;

import java.util.List;

/**
 * The world around one network, as the executor needs it: where each cell stores its fluid, how
 * high it stands and what window that fluid is drawn in, which boundaries a fluid may cross, and
 * what its pumps are doing. The game implements it over its own blocks; a test implements it over
 * a map.
 */
public interface FlowSite {
    /** The stored state of the pipe cell at pos, or null where nothing there can hold pipe fluid. */
    CellSlot slotAt(Cell pos);

    /** A cell's centre elevation in true world space. */
    double centerY(Cell pos);

    /** The bottom of a cell's drawn fluid window. */
    double windowBottomY(Cell pos);

    /** The height of a cell's drawn fluid window: the full block for a riser, else the bore. */
    double windowHeight(Cell pos);

    /** The fraction of a cell's fluid window sitting below the given surface line, clamped 0..1. */
    double windowFill(Cell pos, double line);

    /** The draw-lip elevation of an opening through a cell. */
    double lipY(Cell pos);

    /** The lip a supply must reach to give through this opening, in the frame of the fluid. */
    double drawLipY(Cell opening, boolean pumpPulls, boolean gas);

    /** Whether a boundary onto an end node admits this fluid — only the run's own cell has a say. */
    boolean admits(Cell runCell, Cell node, Parcel fluid);

    /** Whether fluid may cross from one cell into its neighbour. */
    boolean conducts(Cell from, Cell to, Parcel fluid);

    /** Whether fluid may travel the whole path, cell to cell. */
    boolean conductsAlong(List<Cell> path, Parcel fluid);

    /**
     * Whether a vessel's fluid still touches the pipe opening beside it — always, for a level vessel;
     * a TILTED one (a contraption rolling) may leave an opening high and dry while its fill fraction
     * alone says otherwise.
     */
    boolean fluidReachesPipe(Cell vessel, Cell opening, double fillFraction);

    boolean pumpRunning(Node pump);

    /** The most a pump moves per tick at its current speed. */
    int pumpFlowCapMb(Node pump);
}
