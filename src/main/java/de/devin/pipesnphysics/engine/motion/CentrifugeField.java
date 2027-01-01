package de.devin.pipesnphysics.engine.motion;

import de.devin.pipesnphysics.PipesNPhysicsConfig;
import de.devin.pipesnphysics.compat.SableCompat;
import de.devin.pipesnphysics.compat.SubLevelPose;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;

/**
 * Adds a centrifugal term to a cell's effective elevation on a spinning contraption, so fluid is
 * flung toward the faster-moving (outer) end and settles there instead of equalizing by height.
 *
 * <p>The centrifugal potential per unit mass is ½·v² where {@code v = |ω × r|} is the point's
 * rotational orbital speed around the sub-level's center of rotation ({@code r = worldPos −
 * pose.position()}), so the head offset (in blocks, matching the engine's elevation-as-head units)
 * is ½·v²/g. The solver subtracts this from elevation, so a lower effective elevation pulls fluid
 * outward like a downhill slope.
 *
 * <p>Angular velocity {@code ω} (world-space rad/s) is derived per sub-level from its logical
 * orientation quaternion delta tick-over-tick ({@code q_rel = q_cur · conj(q_prev)}). Measuring
 * pure rigid-body rotation instead of raw world-position displacement means:
 * <ul>
 *   <li>Straight-line flight (at any speed or acceleration) has {@code ω = 0} and produces zero
 *       centrifugal offset — truly inert on anything not rotating.</li>
 *   <li>Curved flight does not double-count the center-of-mass centripetal acceleration that
 *       {@link MomentumField} already captures.</li>
 *   <li>Every cell, pipe opening, and multiblock tank center on the same contraption shares the
 *       exact same {@code ω} on the same tick, with one cached entry per sub-level rather than per
 *       cell.</li>
 *   <li>Both kinematic (bearing-driven) and physics-driven spin are measured identically.</li>
 * </ul>
 *
 * <p>Server main-thread only (client levels return 0); one spin measurement per sub-level, cached
 * per tick so repeated same-tick lookups agree. Stale sub-levels are swept so a disassembled
 * contraption leaves nothing behind.
 */
public final class CentrifugeField {
    /** Real gravity, converting the ½v² potential (m²/s²) into blocks of head (m). */
    static final double GRAVITY = 9.8;
    /** Ignore angular speeds below this (rad/s, ~0.2 RPM) as pose jitter on a non-spinning craft. */
    static final double MIN_ANGULAR_NOISE = 0.02;
    /** Clamp, so a pathological reading can never mint an absurd head. */
    static final double MAX_OFFSET = 64.0;
    /** Drop a sub-level's measurement once nothing has solved it for this long (disassembled/gone). */
    private static final int STALE_TICKS = 1200;

    private static final Map<String, Spin> LAST_SPINS = new HashMap<>();

    private CentrifugeField() {}

    /**
     * One sub-level's last orientation sample and derived world-space angular velocity (rad/s).
     */
    record Spin(double quatX, double quatY, double quatZ, double quatW,
                double omegaX, double omegaY, double omegaZ,
                double angularSpeed, long tick) {}

    /** No rotation: zero angular velocity, zero orbital speed. */
    static final Spin STILL = new Spin(0, 0, 0, 1, 0, 0, 0, 0, 0);

    /** Blocks to SUBTRACT from a cell's elevation for the centrifugal pull, 0 when not spinning fast enough. */
    public static double headOffset(Level level, BlockPos pos, long gameTime) {
        if (level.isClientSide() || !PipesNPhysicsConfig.ENABLE_CENTRIFUGE.get()) return 0;
        SubLevelPose pose = SableCompat.getSubLevelPose(level, pos);
        if (pose == null) return 0;
        Vec3 world = SableCompat.getWorldPos(level, pos);
        return headOffsetForPose(pose, world, gameTime);
    }

    /**
     * Blocks to SUBTRACT from a point's elevation for the centrifugal pull, evaluated at a
     * specific world-space point (e.g. a multiblock tank's geometric center) on {@code subLevelPos}'s
     * sub-level.
     */
    public static double headOffset(Level level, BlockPos subLevelPos, Vec3 worldPos, long gameTime) {
        if (level.isClientSide() || !PipesNPhysicsConfig.ENABLE_CENTRIFUGE.get()) return 0;
        SubLevelPose pose = SableCompat.getSubLevelPose(level, subLevelPos);
        if (pose == null) return 0;
        return headOffsetForPose(pose, worldPos, gameTime);
    }

    private static double headOffsetForPose(SubLevelPose pose, Vec3 world, long gameTime) {
        Spin spin = measureSpin(pose.id(), pose.quatX(), pose.quatY(), pose.quatZ(), pose.quatW(), gameTime);
        return headOffsetFor(spin,
                world.x - pose.posX(), world.y - pose.posY(), world.z - pose.posZ(),
                PipesNPhysicsConfig.CENTRIFUGE_MIN_ANGULAR_SPEED.get(),
                PipesNPhysicsConfig.CENTRIFUGE_STRENGTH.get());
    }

    /** A cell's rotational orbital speed (m/s), {@code |ω × r|} relative to its sub-level's center. */
    public static double orbitalSpeed(Level level, BlockPos pos, long gameTime) {
        if (level.isClientSide()) return 0;
        SubLevelPose pose = SableCompat.getSubLevelPose(level, pos);
        if (pose == null) return 0;
        Spin spin = measureSpin(pose.id(), pose.quatX(), pose.quatY(), pose.quatZ(), pose.quatW(), gameTime);
        Vec3 world = SableCompat.getWorldPos(level, pos);
        return orbitalSpeedFor(spin,
                world.x - pose.posX(), world.y - pose.posY(), world.z - pose.posZ());
    }

    /** A sub-level's rigid-body spin rate (rad/s), derived from its orientation quaternion delta. */
    public static double angularSpeed(Level level, BlockPos pos, long gameTime) {
        if (level.isClientSide()) return 0;
        SubLevelPose pose = SableCompat.getSubLevelPose(level, pos);
        if (pose == null) return 0;
        return measureSpin(pose.id(), pose.quatX(), pose.quatY(), pose.quatZ(), pose.quatW(), gameTime)
                .angularSpeed();
    }

    /**
     * Pure-math spin measurement for one sub-level: differentiates orientation quaternion
     * tick-over-tick and caches per tick. Package-private for unit tests.
     */
    static Spin measureSpin(String subLevelId, double qx, double qy, double qz, double qw, long gameTime) {
        Spin last = LAST_SPINS.get(subLevelId);
        if (last != null && last.tick() == gameTime) return last;

        double qLen = Math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw);
        if (qLen > 1e-12) {
            qx /= qLen;
            qy /= qLen;
            qz /= qLen;
            qw /= qLen;
        } else {
            qx = 0; qy = 0; qz = 0; qw = 1;
        }

        double omegaX = 0, omegaY = 0, omegaZ = 0, angular = 0;
        if (last != null && gameTime > last.tick() && gameTime - last.tick() <= STALE_TICKS) {
            double dt = (gameTime - last.tick()) / 20.0;
            // World-space relative rotation: q_rel = q_cur * conj(q_prev).
            double px = last.quatX(), py = last.quatY(), pz = last.quatZ(), pw = last.quatW();
            double rw = qw * pw + qx * px + qy * py + qz * pz;
            double rx = -qw * px + qx * pw - qy * pz + qz * py;
            double ry = -qw * py + qx * pz + qy * pw - qz * px;
            double rz = -qw * pz - qx * py + qy * px + qz * pw;
            if (rw < 0) {
                rw = -rw;
                rx = -rx;
                ry = -ry;
                rz = -rz;
            }
            double sinHalf = Math.sqrt(rx * rx + ry * ry + rz * rz);
            if (sinHalf > 1e-12) {
                double angle = 2.0 * Math.atan2(sinHalf, rw);
                angular = angle / dt;
                double scale = angular / sinHalf;
                omegaX = rx * scale;
                omegaY = ry * scale;
                omegaZ = rz * scale;
            }
        }
        Spin spin = new Spin(qx, qy, qz, qw, omegaX, omegaY, omegaZ, angular, gameTime);
        LAST_SPINS.put(subLevelId, spin);
        return spin;
    }

    /** Rotational orbital speed {@code |ω × r|} (m/s) for an offset relative to the body center. */
    static double orbitalSpeedFor(Spin spin, double relX, double relY, double relZ) {
        if (spin.angularSpeed() <= 0) return 0;
        double vx = spin.omegaY() * relZ - spin.omegaZ() * relY;
        double vy = spin.omegaZ() * relX - spin.omegaX() * relZ;
        double vz = spin.omegaX() * relY - spin.omegaY() * relX;
        return Math.sqrt(vx * vx + vy * vy + vz * vz);
    }

    /** Centrifugal head offset (blocks to subtract) for a measured spin and offset from body center. */
    static double headOffsetFor(Spin spin, double relX, double relY, double relZ,
                                double minAngularSpeed, double strength) {
        double omega = spin.angularSpeed();
        if (omega < MIN_ANGULAR_NOISE || omega < minAngularSpeed || strength <= 0) return 0;
        double speed = orbitalSpeedFor(spin, relX, relY, relZ);
        if (speed <= 0) return 0;
        return Math.min(MAX_OFFSET, 0.5 * speed * speed / GRAVITY * strength);
    }

    /**
     * Reclaim measurements of contraptions nothing solves any more — a disassembled contraption
     * fires no block event, so its entry is simply never asked again. Runs on the same slow
     * server-tick cadence as the momentum-frame sweep.
     */
    public static void sweep(long now) {
        LAST_SPINS.values().removeIf(spin -> now - spin.tick() > STALE_TICKS);
    }

    /** Drops every cached per-sub-level spin measurement; called on server stop. */
    public static void clear() {
        LAST_SPINS.clear();
    }
}
