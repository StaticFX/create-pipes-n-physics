package de.devin.pipesnphysics.engine.motion;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-math unit tests for {@link CentrifugeField} and {@link MomentumField} (Issue #101).
 */
class MotionFieldsTest {
    private static final double EPS = 1e-6;

    @AfterEach
    void cleanUp() {
        CentrifugeField.clear();
        MomentumField.clear();
    }

    // ------------------------------------------------------------------ CentrifugeField

    /**
     * Straight-line flight at any speed keeps orientation constant, so angular velocity,
     * orbital speed, and centrifugal head offset must all be exactly zero.
     */
    @Test
    void straightFlightProducesZeroCentrifugeOffset() {
        String sub = "ship-straight";
        // Constant identity orientation across 10 ticks while the craft could be flying at 100 m/s.
        CentrifugeField.Spin spin = CentrifugeField.STILL;
        for (long tick = 100; tick < 110; tick++) {
            spin = CentrifugeField.measureSpin(sub, 0, 0, 0, 1, tick);
        }
        assertEquals(0.0, spin.angularSpeed(), EPS);
        assertEquals(0.0, CentrifugeField.orbitalSpeedFor(spin, 10, 0, 0), EPS);
        assertEquals(0.0, CentrifugeField.headOffsetFor(spin, 10, 0, 0, 0.0, 1.0), EPS);
    }

    /**
     * Steady rotation around +Y at omega = 4 rad/s yields exact angular speed, tangential
     * orbital speed omega * r_perp, centrifugal head 0.5 * v^2 / g, zero on the spin axis,
     * and stays invariant across quaternion double-cover sign flips (q vs -q).
     */
    @Test
    void steadySpinComputesExactSpeedAndHeadOffset() {
        String sub = "ship-spin";
        double omega = 4.0; // rad/s -> 0.2 rad per 0.05s tick
        double dt = 0.05;

        double angle0 = 0.0;
        CentrifugeField.measureSpin(sub, 0, Math.sin(angle0 / 2), 0, Math.cos(angle0 / 2), 10);

        double angle1 = omega * dt;
        CentrifugeField.Spin spin1 = CentrifugeField.measureSpin(
                sub, 0, Math.sin(angle1 / 2), 0, Math.cos(angle1 / 2), 11);

        assertEquals(omega, spin1.angularSpeed(), 1e-6);
        assertEquals(omega * 3.0, CentrifugeField.orbitalSpeedFor(spin1, 3.0, 0.0, 0.0), 1e-6);
        // Point sitting anywhere along the spin axis has zero perpendicular radius -> zero speed.
        assertEquals(0.0, CentrifugeField.orbitalSpeedFor(spin1, 0.0, 12.0, 0.0), 1e-6);
        assertEquals(0.0, CentrifugeField.headOffsetFor(spin1, 0.0, 12.0, 0.0, 0.0, 1.0), 1e-6);

        double expectedOffset = 0.5 * (omega * 3.0) * (omega * 3.0) / CentrifugeField.GRAVITY;
        assertEquals(expectedOffset, CentrifugeField.headOffsetFor(spin1, 3.0, 2.0, 0.0, 0.0, 1.0), 1e-6);

        // Next tick with negated quaternion (-q represents the exact same orientation).
        double angle2 = 2 * omega * dt;
        CentrifugeField.Spin spin2 = CentrifugeField.measureSpin(
                sub, 0, -Math.sin(angle2 / 2), 0, -Math.cos(angle2 / 2), 12);
        assertEquals(omega, spin2.angularSpeed(), 1e-6);
        assertEquals(expectedOffset, CentrifugeField.headOffsetFor(spin2, 0.0, 0.0, 3.0, 0.0, 1.0), 1e-6);
    }

    /** Repeated lookups within the same game tick share the cached spin and do not zero out the delta. */
    @Test
    void sameTickReadsShareCachedSpinAcrossCells() {
        String sub = "ship-cache";
        double half = 0.1; // 0.2 rad over 0.05s = 4 rad/s
        CentrifugeField.measureSpin(sub, 0, 0, 0, 1, 20);
        CentrifugeField.Spin first = CentrifugeField.measureSpin(sub, 0, Math.sin(half), 0, Math.cos(half), 21);
        CentrifugeField.Spin second = CentrifugeField.measureSpin(sub, 0, Math.sin(half), 0, Math.cos(half), 21);

        assertEquals(first, second);
        double inner = CentrifugeField.headOffsetFor(second, 2.0, 0, 0, 0.0, 1.0);
        double outer = CentrifugeField.headOffsetFor(second, 5.0, 0, 0, 0.0, 1.0);
        assertTrue(outer > inner && inner > 0, "outer cell must have larger centrifugal offset than inner");
    }

    /** Spin below the noise floor or configured minAngularSpeed returns zero head offset. */
    @Test
    void centrifugeRespectsNoiseFloorAndMinAngularSpeed() {
        String sub = "ship-gate";
        CentrifugeField.measureSpin(sub, 0, 0, 0, 1, 30);
        // 0.0005 rad in 0.05s = 0.01 rad/s < MIN_ANGULAR_NOISE (0.02 rad/s).
        CentrifugeField.Spin jitter = CentrifugeField.measureSpin(sub, 0, Math.sin(0.00025), 0, Math.cos(0.00025), 31);
        assertEquals(0.0, CentrifugeField.headOffsetFor(jitter, 20.0, 0, 0, 0.0, 1.0), EPS);

        // 1.0 rad/s is above noise floor, but below a configured 2.0 rad/s gate.
        CentrifugeField.measureSpin("ship-gate2", 0, 0, 0, 1, 30);
        CentrifugeField.Spin slow = CentrifugeField.measureSpin("ship-gate2", 0, Math.sin(0.025), 0, Math.cos(0.025), 31);
        assertEquals(1.0, slow.angularSpeed(), 1e-6);
        assertEquals(0.0, CentrifugeField.headOffsetFor(slow, 10.0, 0, 0, 2.0, 1.0), EPS);
        assertTrue(CentrifugeField.headOffsetFor(slow, 10.0, 0, 0, 0.5, 1.0) > 0);
    }

    // ------------------------------------------------------------------ MomentumField

    /**
     * Pure vertical acceleration (liftoff / drop) changes effective gravity rather than tilting the
     * free surface, so it must produce zero head offset at any height or horizontal offset.
     */
    @Test
    void pureVerticalAccelerationProducesZeroHeadOffset() {
        String sub = "rocket";
        double dt = 0.05;
        MomentumField.record(sub, 1L, 0, 0, 0, 100, 64, 100, dt, 10);
        MomentumField.record(sub, 1L, 0, 1.0, 0, 100, 64.05, 100, dt, 11); // a_y = +20 m/s^2
        MomentumField.record(sub, 1L, 0, 2.0, 0, 100, 64.15, 100, dt, 12);

        assertEquals(0.0, MomentumField.headOffsetFor(sub, 100, 100, 12, 0.0, 1.0), EPS);
        assertEquals(0.0, MomentumField.headOffsetFor(sub, 110, 105, 12, 0.0, 1.0), EPS);
    }

    /** Horizontal acceleration along +X raises effective head at +X and lowers it at -X. */
    @Test
    void horizontalAccelerationTiltsSurfaceOppositeAcceleration() {
        String sub = "cart";
        double dt = 0.05;
        double accel = 9.8; // 1g forward along +X -> +1 block per block ahead of origin
        MomentumField.record(sub, 1L, 0, 0, 0, 50, 64, 20, dt, 10);
        MomentumField.record(sub, 1L, accel * dt, 0, 0, 50, 64, 20, dt, 11);

        assertEquals(0.0, MomentumField.headOffsetFor(sub, 50, 20, 11, 0.0, 1.0), EPS);
        assertEquals(4.0, MomentumField.headOffsetFor(sub, 54, 20, 11, 0.0, 1.0), 1e-6);
        assertEquals(-4.0, MomentumField.headOffsetFor(sub, 46, 20, 11, 0.0, 1.0), 1e-6);
    }

    /** Cruising at constant horizontal velocity has zero acceleration and zero head offset. */
    @Test
    void constantVelocityProducesZeroHeadOffset() {
        String sub = "cruiser";
        double dt = 0.05;
        for (long tick = 10; tick < 20; tick++) {
            MomentumField.record(sub, 1L, 25.0, 0, -10.0, 25.0 * tick * dt, 64, -10.0 * tick * dt, dt, tick);
        }
        assertEquals(0.0, MomentumField.headOffsetFor(sub, 50, 0, 19, 0.0, 1.0), EPS);
    }

    /**
     * Multiple tank controllers on the same sub-level all receive sable$physicsTick on every
     * physics substep. Pinning one designated reporter must prevent the extra tanks from diluting
     * smoothed acceleration with zero-delta updates, even across multi-substep game ticks (60 Hz).
     */
    @Test
    void multipleTanksOnSameCraftDoNotDiluteAcceleration() {
        String single = "craft-one-tank";
        String multi = "craft-four-tanks";
        double dt = 1.0 / 60.0; // 3 physics substeps per 20 Hz game tick
        double accel = 9.8;

        for (int step = 0; step < 30; step++) {
            long tick = 100 + step / 3;
            double vx = step * accel * dt;
            double originX = 0.5 * accel * (step * dt) * (step * dt);

            MomentumField.record(single, 10L, vx, 0, 0, originX, 64, 0, dt, tick);

            // Four separate tank controllers report on the same craft in the same substep.
            MomentumField.record(multi, 10L, vx, 0, 0, originX, 64, 0, dt, tick);
            MomentumField.record(multi, 20L, vx, 0, 0, originX + 8, 64, 0, dt, tick);
            MomentumField.record(multi, 30L, vx, 0, 0, originX - 6, 64, 4, dt, tick);
            MomentumField.record(multi, 40L, vx, 0, 0, originX + 3, 64, -5, dt, tick);
        }

        long queryTick = 109;
        double probeX = 10.0;
        double singleOffset = MomentumField.headOffsetFor(single, probeX, 0, queryTick, 0.0, 1.0);
        double multiOffset = MomentumField.headOffsetFor(multi, probeX, 0, queryTick, 0.0, 1.0);

        assertTrue(Math.abs(singleOffset) > 1.0, "expected real momentum offset, got " + singleOffset);
        assertEquals(singleOffset, multiOffset, 1e-9,
                "extra tanks on the same craft must not dilute acceleration or shift the origin");
    }

    /** If the designated reporter tank is removed, another tank seamlessly takes over after the stale window. */
    @Test
    void secondaryTankTakesOverWhenReporterStopsReporting() {
        String sub = "craft-failover";
        double dt = 0.05;
        MomentumField.record(sub, 10L, 0, 0, 0, 0, 64, 0, dt, 10);
        MomentumField.record(sub, 10L, 0.5, 0, 0, 0, 64, 0, dt, 11);

        // Tank 10 disappears after tick 11; tank 20 takes over once REPORTER_STALE_TICKS passes.
        long takeoverTick = 11 + MomentumField.REPORTER_STALE_TICKS + 1;
        MomentumField.record(sub, 20L, 1.0, 0, 0, 0, 64, 0, dt, takeoverTick);
        // Takeover tick re-seeds velocity (no fake cross-gap spike).
        assertEquals(0.0, MomentumField.headOffsetFor(sub, 5, 0, takeoverTick, 0.0, 1.0), EPS);

        // Next substep from tank 20 measures real acceleration cleanly.
        MomentumField.record(sub, 20L, 1.0 + 9.8 * dt, 0, 0, 0, 64, 0, dt, takeoverTick + 1);
        assertEquals(5.0, MomentumField.headOffsetFor(sub, 5, 0, takeoverTick + 1, 0.0, 1.0), 1e-6);
    }

    /** Stale frames stop contributing and are reclaimed by sweep. */
    @Test
    void staleMomentumFrameExpires() {
        String sub = "craft-disassembled";
        double dt = 0.05;
        MomentumField.record(sub, 1L, 0, 0, 0, 0, 64, 0, dt, 10);
        MomentumField.record(sub, 1L, 0.5, 0, 0, 0, 64, 0, dt, 11);
        assertTrue(MomentumField.headOffsetFor(sub, 5, 0, 12, 0.0, 1.0) > 0);

        // Beyond STALE_TICKS (40): returns 0 and evicts.
        assertEquals(0.0, MomentumField.headOffsetFor(sub, 5, 0, 100, 0.0, 1.0), EPS);
    }
}
