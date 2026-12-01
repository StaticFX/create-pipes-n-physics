package de.devin.pipesnphysics.engine;

import de.devin.pipesnphysics.engine.core.Face;

/**
 * A pump is an EMF source with a pump curve, not an unlimited-flow ideal source:
 * its internal conductance caps free-flow throughput at roughly
 * {@code |RPM| · flowPerRpm} mB/tick. Without that cap the solver would draw
 * enormous flows whose friction drawdown drags suction-side heads far below the
 * pipes and falsely trips the cavitation gate.
 *
 * A TURBINE is the same record with the head NEGATED: it takes its rated head back out of the
 * line instead of adding it, keeps the identical one-way flanks (so it conducts only along
 * FACING, which is what pins its rotation to one sign), and caps throughput at its own
 * swallowing capacity. {@code driving} tells the two apart wherever the difference matters —
 * a turbine is not the run's pump, however fast it happens to be turning.
 */public record PumpState(boolean open, double head, Face pushSide,
                        double internalConductance, boolean driving) {}
