package de.devin.pipesnphysics.engine;

import de.devin.pipesnphysics.engine.core.Parcel;

/**
 * Per-edge data that does not depend on the pass fluid: the valve throttle (a 0..1 conductance
 * factor) and the crest geometry. {@code crestPos} is the fractional position of the run's
 * highest cell, 0 (at node A) to 1 (at node B), which the solver's crest gate interpolates
 * the local head at; {@code crestWet} is whether that cell actually HOLDS fluid — suction can
 * hold an existing column but never create one, so a dry crest above the reachable potential
 * gates instead of self-priming (wire mode, capacity 0, stores nothing and stays always-wet,
 * keeping the legacy instant behaviour).
 *
 * {@code carrying} is the fluid standing in the run's cells — a pipe carries ONE fluid at a
 * time, so a pass for a different one is walled rather than driven into the column already
 * there ({@code FluidPass.runCarriesAnotherFluid}); {@code split} marks a run holding two at
 * once, which admits neither until the settle has cleared it.
 */public record EdgeStatics(double throttle, double crestHeight, double crestFloor, double crestPos,
                          boolean crestWet, Parcel carrying, boolean split) {}
