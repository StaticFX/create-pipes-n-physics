package de.devin.pipesnphysics.engine.motion;

import de.devin.pipesnphysics.PipesNPhysicsConfig;
import de.devin.pipesnphysics.compat.SableCompat;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Adds a momentum term to a cell's effective elevation on an ACCELERATING contraption: when the
 * frame's horizontal linear velocity changes, fluid feels a pseudo-gravity opposite the
 * acceleration and piles toward the back — water sloshing in a braking cart. This is the linear
 * (d'Alembert) counterpart of the rotational {@link CentrifugeField}, and the two add cleanly
 * because this one is sourced from the rigid body's TRANSLATIONAL velocity while the centrifuge
 * reads pure rotation around its center.
 *
 * <p>Only HORIZONTAL acceleration {@code (a_x, a_z)} tilts the free surface: vertical acceleration
 * {@code a_y} scales effective gravity rather than tilting the level. Including {@code a_y · Δy / g}
 * stretched vertical elevations without stretching tank column heights, lifting high pipes on tall
 * tanks above the liquid at lift-off. The horizontal potential is {@code a_x · Δx + a_z · Δz}, so
 * the head offset in blocks is {@code (a_x · Δx + a_z · Δz) / g}, ADDED to elevation.
 *
 * <p>A frame is keyed per sub-level ({@code ServerSubLevel.getUniqueId()}). Because Sable invokes
 * {@code sable$physicsTick} on EVERY tank controller on the same contraption within each physics
 * substep, {@link #record} pins one designated reporter tank per sub-level (failing over
 * automatically if that tank is removed) so multiple tanks never dilute the smoothed acceleration
 * with zero-delta reads or flicker the reference origin mid-tick.
 */
public final class MomentumField {
    /** Real gravity, converting the A·r potential (m²/s²) into blocks of head (m). */
    static final double GRAVITY = 9.8;
    /** Clamp, so a pathological reading can never mint an absurd head. */
    static final double MAX_OFFSET = 64.0;
    /** Ignore horizontal accelerations below this (m/s²) as derivative noise on a barely-moving body. */
    static final double NOISE_FLOOR = 0.1;
    /** Exponential smoothing on the acceleration, since differentiating a velocity amplifies jitter. */
    static final double SMOOTHING = 0.3;
    /** Drop a contraption's frame if no physics tick has refreshed it for this long (disassembled/gone). */
    private static final int STALE_TICKS = 40;
    /** Let another tank take over reporting if the designated reporter has been silent this long. */
    static final int REPORTER_STALE_TICKS = 4;

    private record State(long reporterPos,
                         double lastVelX, double lastVelZ,
                         double accelX, double accelZ,
                         double originX, double originZ,
                         long tick, boolean hasAccel) {}

    private static final Map<String, State> STATES = new ConcurrentHashMap<>();

    private MomentumField() {}

    /**
     * Record a contraption's rigid-body linear velocity and reference position for this physics
     * substep; called (possibly off-thread) from the tank physics tick. Only the designated
     * {@code reporterPos} updates a sub-level's derivative while active, so a craft carrying
     * multiple tanks still differentiates exactly once per physics substep without dropping
     * sub-tick physics steps. Vertical velocity/origin components are accepted for caller clarity
     * and ignored for surface tilt.
     */
    public static void record(String subLevelId, long reporterPos,
                              double velocityX, double velocityY, double velocityZ,
                              double originX, double originY, double originZ,
                              double timeStep, long tick) {
        STATES.compute(subLevelId, (id, prev) -> {
            if (prev == null) {
                return new State(reporterPos, velocityX, velocityZ, 0, 0, originX, originZ, tick, false);
            }
            if (prev.reporterPos() != reporterPos) {
                if (tick - prev.tick() <= REPORTER_STALE_TICKS) {
                    return prev; // another tank already owns reporting for this contraption
                }
                // Previous reporter tank was removed or merged: fail over and re-seed cleanly.
                return new State(reporterPos, velocityX, velocityZ, 0, 0, originX, originZ, tick, false);
            }
            if (timeStep <= 1e-6) {
                return new State(reporterPos, velocityX, velocityZ,
                        prev.accelX(), prev.accelZ(), originX, originZ, tick, prev.hasAccel());
            }
            if (tick - prev.tick() > STALE_TICKS) {
                return new State(reporterPos, velocityX, velocityZ, 0, 0, originX, originZ, tick, false);
            }
            double rawAccelX = (velocityX - prev.lastVelX()) / timeStep;
            double rawAccelZ = (velocityZ - prev.lastVelZ()) / timeStep;
            double accelX = prev.hasAccel()
                    ? prev.accelX() + (rawAccelX - prev.accelX()) * SMOOTHING : rawAccelX;
            double accelZ = prev.hasAccel()
                    ? prev.accelZ() + (rawAccelZ - prev.accelZ()) * SMOOTHING : rawAccelZ;
            return new State(reporterPos, velocityX, velocityZ, accelX, accelZ, originX, originZ, tick, true);
        });
    }

    /**
     * Blocks to ADD to a cell's elevation for the horizontal momentum tilt, 0 when its own frame
     * is not horizontally accelerating. Positive raises the cell's effective elevation, so fluid
     * drains away from it toward the low side.
     */
    public static double headOffset(Level level, BlockPos pos) {
        if (level.isClientSide() || !PipesNPhysicsConfig.ENABLE_MOMENTUM_HEAD.get() || STATES.isEmpty()) {
            return 0;
        }
        String id = SableCompat.getSubLevelId(level, pos);
        if (id == null) return 0; // a main-level cell rides no rigid body — inert by construction
        return headOffsetForId(id, level, pos, null);
    }

    /**
     * Blocks to ADD to a specific world-space point's elevation (e.g. a multiblock tank's
     * geometric center) on {@code subLevelPos}'s sub-level.
     */
    public static double headOffset(Level level, BlockPos subLevelPos, Vec3 worldPos) {
        if (level.isClientSide() || !PipesNPhysicsConfig.ENABLE_MOMENTUM_HEAD.get() || STATES.isEmpty()) {
            return 0;
        }
        String id = SableCompat.getSubLevelId(level, subLevelPos);
        if (id == null) return 0;
        return headOffsetForId(id, level, subLevelPos, worldPos);
    }

    private static double headOffsetForId(String id, Level level, BlockPos pos, Vec3 worldPos) {
        State state = STATES.get(id);
        if (state == null || !state.hasAccel()) return 0;
        if (level.getGameTime() - state.tick() > STALE_TICKS) {
            STATES.remove(id, state);
            return 0;
        }
        double minAccel = PipesNPhysicsConfig.MOMENTUM_MIN_ACCEL.get();
        double accel = Math.sqrt(sq(state.accelX()) + sq(state.accelZ()));
        if (accel < NOISE_FLOOR || accel < minAccel) return 0;

        Vec3 world = worldPos != null ? worldPos : SableCompat.getWorldPos(level, pos);
        return offsetFromState(state, world.x, world.z, PipesNPhysicsConfig.MOMENTUM_STRENGTH.get());
    }

    /**
     * Pure-math lookup for a recorded sub-level frame at world coordinates {@code (worldX, worldZ)}.
     * Package-private for unit tests.
     */
    static double headOffsetFor(String subLevelId, double worldX, double worldZ,
                                long gameTime, double minAccel, double strength) {
        State state = STATES.get(subLevelId);
        if (state == null || !state.hasAccel()) return 0;
        if (gameTime - state.tick() > STALE_TICKS) {
            STATES.remove(subLevelId, state);
            return 0;
        }
        double accel = Math.sqrt(sq(state.accelX()) + sq(state.accelZ()));
        if (accel < NOISE_FLOOR || accel < minAccel || strength <= 0) return 0;
        return offsetFromState(state, worldX, worldZ, strength);
    }

    private static double offsetFromState(State state, double worldX, double worldZ, double strength) {
        double potential = state.accelX() * (worldX - state.originX())
                + state.accelZ() * (worldZ - state.originZ());
        return Math.clamp(potential / GRAVITY * strength, -MAX_OFFSET, MAX_OFFSET);
    }

    /**
     * Reclaim frames of contraptions that stopped reporting (disassembled) and whose cells are
     * never queried again. Runs on the same slow server-tick cadence as the graph-cache sweep.
     */
    public static void sweep(long now) {
        STATES.entrySet().removeIf(entry -> now - entry.getValue().tick() > STALE_TICKS);
    }

    private static double sq(double value) {
        return value * value;
    }

    public static void clear() {
        STATES.clear();
    }
}
