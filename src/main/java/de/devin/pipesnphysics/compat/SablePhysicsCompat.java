package de.devin.pipesnphysics.compat;

import de.devin.pipesnphysics.PipesNPhysics;
import de.devin.pipesnphysics.PipesNPhysicsConfig;
import de.devin.pipesnphysics.physics.TankMassFormulas;
import dev.ryanhcode.sable.api.physics.force.ForceGroup;
import dev.ryanhcode.sable.api.physics.force.ForceGroups;
import dev.ryanhcode.sable.api.physics.mass.MassTracker;
import dev.ryanhcode.sable.physics.config.dimension_physics.DimensionPhysicsData;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SablePhysicsCompat {
    /** The tilt change, as a cosine (2 degrees), past which a tank's settled fluid is placed afresh. */
    private static final double RESETTLE_COS = Math.cos(Math.toRadians(2));
    private static final double MASS_EPSILON_KG = 0.001;

    /** One block's share of a tank's fluid mass, as it was handed to the mass tracker. */
    private record Placed(BlockPos pos, double massKg) {}

    /** What a tank's fluid currently weighs on its contraption, and the state it was placed for. */
    private record Applied(double massKg, Vector3d down, BlockPos origin, int sizeX, int sizeY, int sizeZ,
                           List<Placed> placed) {
        boolean stillFits(double massKg, Vector3d down, BlockPos origin, int sizeX, int sizeY, int sizeZ,
                          boolean settles) {
            return Math.abs(this.massKg - massKg) < MASS_EPSILON_KG
                    && this.origin.equals(origin)
                    && this.sizeX == sizeX && this.sizeY == sizeY && this.sizeZ == sizeZ
                    && (!settles || this.down.dot(down) > RESETTLE_COS);
        }
    }

    private static final Map<String, Applied> applied = new HashMap<>();

    /** A gas tank's pocket centre and the state it was found for, reused like a liquid's placement. */
    private record Pocket(double fill, Vector3d down, int sizeX, int sizeY, int sizeZ, boolean settles, double[] centre) {
        boolean stillFits(double fill, Vector3d down, int sizeX, int sizeY, int sizeZ, boolean settles) {
            return Math.abs(this.fill - fill) < 0.001 && this.settles == settles
                    && this.sizeX == sizeX && this.sizeY == sizeY && this.sizeZ == sizeZ
                    && (!settles || this.down.dot(down) > RESETTLE_COS);
        }
    }

    private static final Map<String, Pocket> pockets = new HashMap<>();

    /**
     * Put a tank's fluid on its contraption: a liquid as real mass at the fluid's own centre, a
     * lighter-than-air gas as lift at the gas pocket's. The tank is the box of {@code size} blocks
     * whose lowest corner is {@code origin} (its controller).
     */
    public static void applyFluidWeight(ServerSubLevel subLevel, BlockPos origin,
                                        int sizeX, int sizeY, int sizeZ,
                                        double fillFraction, double massKg, double timeStep) {
        if (massKg == 0) return;
        Vector3d down = localDown(subLevel);

        // Buoyant lift (a lighter-than-air gas) is the ONE case applied as a force: it pushes UP, and a
        // negative mass in the tracker could drive the contraption's total mass through zero → an
        // inverse-mass singularity → NaN/launch. Drop any mass this tank applied while it
        // held a liquid so a liquid→gas swap doesn't leak it (cheap once the key is gone —
        // withdraw early-returns).
        if (massKg < 0) {
            withdrawMass(subLevel, origin);
            applyBuoyantLift(subLevel, origin, gasPocket(subLevel, origin, sizeX, sizeY, sizeZ, fillFraction, down),
                    massKg, timeStep);
            return;
        }

        // Positive weight is a real MASS on the tracker, so a full tank actually shifts the
        // contraption's center of gravity — a downward force would sink it without tipping, which felt
        // wrong. EXPERIMENTAL_TANK_COG then only chooses WHERE the mass sits (with the settled fluid
        // vs the middle of the tank).
        applyViaMassTracker(subLevel, origin, sizeX, sizeY, sizeZ, fillFraction, massKg, down);
    }

    /** Where a gas pocket's centre sits; it hangs under whatever is the ceiling right now. */
    private static double[] gasPocket(ServerSubLevel subLevel, BlockPos origin, int sizeX, int sizeY, int sizeZ,
                                      double fill, Vector3d down) {
        Vector3d up = down.negate(new Vector3d());
        boolean settles = PipesNPhysicsConfig.EXPERIMENTAL_TANK_COG.get();
        String key = key(subLevel, origin);
        Pocket cached = pockets.get(key);
        if (cached != null && cached.stillFits(fill, up, sizeX, sizeY, sizeZ, settles)) return cached.centre();
        double[] centre = settledCentre(sizeX, sizeY, sizeZ, fill, up);
        pockets.put(key, new Pocket(fill, up, sizeX, sizeY, sizeZ, settles, centre));
        return centre;
    }

    /** World-down in the contraption's own frame — the way its fluid settles as the hull tilts. */
    private static Vector3d localDown(ServerSubLevel subLevel) {
        Vector3d worldDown = new Vector3d(0, -1, 0);
        Pose3dc pose = subLevel.logicalPose();
        return pose != null ? pose.transformNormalInverse(worldDown, new Vector3d()) : worldDown;
    }

    /** The settled fluid's centre in the tank's box, or the box centre with the settling switched off. */
    private static double[] settledCentre(int sizeX, int sizeY, int sizeZ, double fillFraction, Vector3d down) {
        if (!PipesNPhysicsConfig.EXPERIMENTAL_TANK_COG.get()) {
            return new double[] {sizeX / 2.0, sizeY / 2.0, sizeZ / 2.0};
        }
        return TankMassFormulas.fluidCentroid(sizeX, sizeY, sizeZ, fillFraction, down.x, down.y, down.z);
    }

    /**
     * Buoyant lift for a gas tank: an upward gravitational impulse (gravity·mass·dt — magnitude scales
     * with gravity and the substep, NOT the raw mass, which would over-scale by 1/(g·dt) and rocket the
     * ship off) applied AT the gas pocket's centre, so an off-centre gas cell tips that side up rather than
     * lifting the contraption evenly — the force counterpart of a liquid's COG-shifting mass. Routed
     * through Sable's LEVITATION force group exactly like Aeronautics' balloons; never a negative
     * tracker mass, which could zero the total mass → an inverse-mass singularity.
     */
    private static void applyBuoyantLift(ServerSubLevel subLevel, BlockPos origin, double[] pocket,
                                         double massKg, double timeStep) {
        // gravity·mass·dt is the gravitational impulse as a vector; massKg < 0 (a gas) flips it to UP.
        Vector3d worldForce = DimensionPhysicsData.getGravity(subLevel.getLevel())
                .mul(massKg * timeStep, new Vector3d());

        // Sable's force accumulator works in the contraption's own (unrotated) frame, so rotate the
        // world impulse into it — the lift stays vertical as the ship pitches (identity when level).
        Pose3dc pose = subLevel.logicalPose();
        Vector3d localForce = pose != null
                ? pose.transformNormalInverse(worldForce, new Vector3d())
                : worldForce;

        ForceGroup group = levitationGroup();
        if (group == null) return;

        // Apply at the gas pocket's centre; applyImpulseAtPoint adds torque = (point − centre of mass) × F.
        Vector3d point = new Vector3d(origin.getX() + pocket[0], origin.getY() + pocket[1], origin.getZ() + pocket[2]);
        subLevel.getOrCreateQueuedForceGroup(group)
                .getForceTotal()
                .applyImpulseAtPoint(subLevel, point, localForce);
    }

    /**
     * The LEVITATION force group, resolved from the registry by id (cached). Avoids touching Sable's
     * Veil-based {@code RegistryObject}, which isn't on our compile classpath; the registry is populated
     * long before any physics tick runs.
     */
    private static ForceGroup levitationGroup;

    private static ForceGroup levitationGroup() {
        if (levitationGroup == null) {
            levitationGroup = ForceGroups.REGISTRY.get(ResourceLocation.fromNamespaceAndPath("sable", "levitation"));
        }
        return levitationGroup;
    }

    /**
     * Place the fluid's mass where the fluid is. Sable's tracker takes mass per BLOCK, at that
     * block's centre (the fifth argument of {@code addBlockMass} is the block's inertia, not a
     * position), so the mass is shared out over the tank blocks around the fluid's centre in the
     * proportions that put their common centre exactly there. It is placed afresh when the amount
     * changes, when the tank changes shape, and when the hull has tilted far enough for the fluid
     * to have run to another side — Sable re-reads the tracker every physics step.
     */
    private static void applyViaMassTracker(ServerSubLevel subLevel, BlockPos origin,
                                            int sizeX, int sizeY, int sizeZ,
                                            double fillFraction, double massKg, Vector3d down) {
        MassTracker tracker = subLevel.getSelfMassTracker();
        if (tracker == null) return;

        String key = key(subLevel, origin);
        pockets.remove(key);
        boolean settles = PipesNPhysicsConfig.EXPERIMENTAL_TANK_COG.get();
        Applied previous = applied.get(key);
        if (previous != null && previous.stillFits(massKg, down, origin, sizeX, sizeY, sizeZ, settles)) return;

        double[] centre = settledCentre(sizeX, sizeY, sizeZ, fillFraction, down);
        try {
            var level = subLevel.getLevel();
            List<Placed> placed = new ArrayList<>(8);
            // The new mass goes on before the old comes off, so the tracker never dips below what
            // the blocks themselves weigh.
            for (TankMassFormulas.Share share : TankMassFormulas.spreadOverBlocks(
                    centre[0], centre[1], centre[2], sizeX, sizeY, sizeZ)) {
                BlockPos pos = origin.offset(share.x(), share.y(), share.z());
                double shareKg = massKg * share.weight();
                tracker.addBlockMass(level, level.getBlockState(pos), pos, shareKg, null);
                placed.add(new Placed(pos, shareKg));
            }
            if (previous != null) remove(subLevel, tracker, previous);
            applied.put(key, new Applied(massKg, new Vector3d(down), origin.immutable(),
                    sizeX, sizeY, sizeZ, placed));
        } catch (Exception e) {
            // The tracker's true state is now unknown, so drop our bookkeeping: the next tick then
            // places from a clean slate instead of taking off mass that may never have gone on.
            applied.remove(key);
            PipesNPhysics.LOGGER.warn("Failed to apply fluid tank mass at {}", origin, e);
        }
    }

    /** Remove any mass previously applied for a tank that has drained to empty. */
    public static void withdraw(ServerSubLevel subLevel, BlockPos origin) {
        pockets.remove(key(subLevel, origin));
        withdrawMass(subLevel, origin);
    }

    private static void withdrawMass(ServerSubLevel subLevel, BlockPos origin) {
        Applied previous = applied.remove(key(subLevel, origin));
        if (previous == null) return;
        MassTracker tracker = subLevel.getSelfMassTracker();
        if (tracker == null) return;
        try {
            remove(subLevel, tracker, previous);
        } catch (Exception e) {
            PipesNPhysics.LOGGER.warn("Failed to withdraw fluid tank mass at {}", origin, e);
        }
    }

    private static void remove(ServerSubLevel subLevel, MassTracker tracker, Applied previous) {
        var level = subLevel.getLevel();
        for (Placed share : previous.placed()) {
            tracker.addBlockMass(level, level.getBlockState(share.pos()), share.pos(), -share.massKg(), null);
        }
    }

    private static String key(ServerSubLevel subLevel, BlockPos origin) {
        return subLevel.getUniqueId() + ":" + origin.toShortString();
    }

    /** Drop the applied-mass bookkeeping — the tracker is rebuilt from blocks on world load. */
    public static void clear() {
        applied.clear();
        pockets.clear();
    }
}
