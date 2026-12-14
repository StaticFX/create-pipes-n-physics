package de.devin.pipesnphysics.physics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TankMassFormulasTest {
    private static final double EPS = 1e-9;
    private static final double MASS_PER_BUCKET = 0.1;
    private static final double LIFT_PER_BUCKET = 0.1;

    /** A liquid weighs down, scaled by its density — 2 buckets of water (density 1000). */
    @Test
    void liquidReadsPositiveWeight() {
        double net = TankMassFormulas.netMassKg(2000, 1000, false, MASS_PER_BUCKET, LIFT_PER_BUCKET);
        assertEquals(0.2, net, EPS);
        assertTrue(net > 0, "a liquid must weigh down");
    }

    /** A lighter-than-air gas reads as upward lift — negative net, one lift-per-bucket per bucket. */
    @Test
    void buoyantGasReadsNegativeLift() {
        double net = TankMassFormulas.netMassKg(2000, -1, true, MASS_PER_BUCKET, LIFT_PER_BUCKET);
        assertEquals(-0.2, net, EPS);
        assertTrue(net < 0, "a buoyant gas must lift");
    }

    /**
     * Lift is density-INDEPENDENT: a gas at density 0 and one at density -1 lift the same. This is
     * the regression guard for scaling buoyancy by density/1000 (CLAUDE.md §4), which would floor
     * the density-0 gas at zero lift.
     */
    @Test
    void liftIgnoresTheGasDensity() {
        double atZero = TankMassFormulas.netMassKg(4000, 0, true, MASS_PER_BUCKET, LIFT_PER_BUCKET);
        double atNegOne = TankMassFormulas.netMassKg(4000, -1, true, MASS_PER_BUCKET, LIFT_PER_BUCKET);
        assertEquals(atZero, atNegOne, EPS);
        assertEquals(-0.4, atZero, EPS);
    }

    /** Buoyancy disabled (lighterThanAir=false) falls back to the density-scaled mass — here ~0. */
    @Test
    void buoyancyOffFallsBackToDensityMass() {
        double net = TankMassFormulas.netMassKg(4000, 0, false, MASS_PER_BUCKET, LIFT_PER_BUCKET);
        assertEquals(0.0, net, EPS);
    }

    /** A level tank's fluid sits low: half full, its centre of mass is a quarter of the way up. */
    @Test
    void levelFluidCentresLow() {
        double[] c = TankMassFormulas.fluidCentroid(3, 4, 3, 0.5, 0, -1, 0);
        assertEquals(1.5, c[0], 1e-6);
        assertEquals(1.0, c[1], 1e-6);
        assertEquals(1.5, c[2], 1e-6);
    }

    /** Rolled onto its side, the same fluid lies against what is now the low wall. */
    @Test
    void fluidFollowsTheLowSideWhenTheTankRolls() {
        double[] c = TankMassFormulas.fluidCentroid(3, 4, 3, 0.5, -1, 0, 0);
        assertEquals(0.75, c[0], 1e-6);
        assertEquals(2.0, c[1], 1e-6);
        assertEquals(1.5, c[2], 1e-6);
    }

    /** Tilted 45 degrees and half full, a square section holds a triangle: centroid a third in. */
    @Test
    void tiltedFluidFormsAWedge() {
        double[] c = TankMassFormulas.fluidCentroid(2, 2, 1, 0.5, -1, -1, 0);
        assertEquals(2.0 / 3, c[0], 0.01);
        assertEquals(2.0 / 3, c[1], 0.01);
        assertEquals(0.5, c[2], 1e-6);
    }

    /** A gas is asked with down pointing up, and collects under the ceiling. */
    @Test
    void gasCollectsAtTheTop() {
        double[] c = TankMassFormulas.fluidCentroid(1, 2, 1, 0.25, 0, 1, 0);
        assertEquals(1.75, c[1], 1e-6);
    }

    /** Empty and full tanks have nothing to settle: the centre. */
    @Test
    void emptyAndFullAnswerTheCentre() {
        assertEquals(2.0, TankMassFormulas.fluidCentroid(3, 4, 3, 0, 0, -1, 0)[1], EPS);
        assertEquals(2.0, TankMassFormulas.fluidCentroid(3, 4, 3, 1, 0, -1, 0)[1], EPS);
    }

    /** The blocks a mass is spread over reproduce the point exactly, and carry all of it. */
    @Test
    void spreadSharesReproduceThePoint() {
        var shares = TankMassFormulas.spreadOverBlocks(1.3, 2.9, 0.8, 3, 4, 3);
        double total = 0, x = 0, y = 0, z = 0;
        for (var share : shares) {
            total += share.weight();
            x += share.weight() * (share.x() + 0.5);
            y += share.weight() * (share.y() + 0.5);
            z += share.weight() * (share.z() + 0.5);
            assertTrue(share.x() >= 0 && share.x() < 3 && share.y() >= 0 && share.y() < 4
                    && share.z() >= 0 && share.z() < 3, "a share left the tank");
        }
        assertEquals(1.0, total, EPS);
        assertEquals(1.3, x, EPS);
        assertEquals(2.9, y, EPS);
        assertEquals(0.8, z, EPS);
    }

    /** Nearer a wall than half a block, the point is held at the outermost block centre. */
    @Test
    void spreadHoldsAPointBesideAWallAtTheOutermostCentre() {
        var shares = TankMassFormulas.spreadOverBlocks(0.5, 0.1, 0.5, 1, 3, 1);
        assertEquals(1, shares.size());
        assertEquals(0, shares.get(0).y());
        assertEquals(1.0, shares.get(0).weight(), EPS);
    }
}
