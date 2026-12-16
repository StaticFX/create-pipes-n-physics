package de.devin.pipesnphysics.physics;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure math for computing fluid tank mass and gravitational impulses.
 * Used by the Sable dynamic tank mass feature.
 */
public final class TankMassFormulas {

    private TankMassFormulas() {}

    /**
     * Compute fluid mass in kilograms from fluid amount, density, and config.
     *
     * @param fluidAmountMb  fluid amount in millibuckets
     * @param fluidDensity   fluid density (water = 1000, lava = 3000)
     * @param massPerBucket  config: kg per bucket of water-density fluid
     * @return mass in kg, scaled by density ratio
     */
    public static double fluidMassKg(int fluidAmountMb, int fluidDensity, double massPerBucket) {
        double densityRatio = fluidDensity / 1000.0;
        double buckets = fluidAmountMb / 1000.0;
        return buckets * massPerBucket * densityRatio;
    }

    /**
     * Net vertical mass contribution of a tank's fluid, in kg: positive = downward weight (a
     * liquid), negative = upward lift (a lighter-than-air gas acting like a balloon).
     *
     * <p>Lift is density-INDEPENDENT — a gas cell lifts by its fill volume, not by its tiny
     * sub-zero density. Scaling buoyancy by {@code density/1000} floors it at ~1% of gravity, the
     * exact regression CLAUDE.md §4 warns against for the gas head model, so a gas would just weigh
     * a hair less than nothing instead of lifting.
     *
     * @param lighterThanAir whether the fluid is lighter than air AND buoyancy is enabled
     * @param liftPerBucket  config: kg of lift per bucket of gas
     */
    public static double netMassKg(int fluidAmountMb, int fluidDensity, boolean lighterThanAir,
                                   double massPerBucket, double liftPerBucket) {
        if (lighterThanAir) {
            double buckets = fluidAmountMb / 1000.0;
            return -buckets * liftPerBucket;
        }
        return fluidMassKg(fluidAmountMb, fluidDensity, massPerBucket);
    }

    /**
     * Compute fill fraction from fluid amount and tank capacity.
     *
     * @return 0.0–1.0 fill level, or 0 if capacity is zero
     */
    public static double fillFraction(int fluidAmount, int capacity) {
        return capacity > 0 ? (double) fluidAmount / capacity : 0.0;
    }

    /** Columns per axis the settled fluid is integrated over. */
    private static final int COLUMNS = 24;

    /**
     * Where the fluid in a box-shaped tank has its centre of mass once it has settled toward
     * {@code down}: the box cut by the level plane that leaves {@code fill} of its volume on the
     * down side, and the centroid of that part. Box-local coordinates, 0..size on each axis.
     *
     * The box is cut into columns along the axis gravity acts on most, where a column's fluid is a
     * plain interval; the level is found by bisection on the volume. A gas is the same question
     * with {@code down} pointing up. An empty or full box answers its centre.
     *
     * @param fill share of the box holding fluid, 0..1
     * @param downX,downY,downZ the direction the fluid settles toward, in the box's own frame
     */
    public static double[] fluidCentroid(double sizeX, double sizeY, double sizeZ, double fill,
                                         double downX, double downY, double downZ) {
        double[] size = {sizeX, sizeY, sizeZ};
        double[] centre = {sizeX / 2, sizeY / 2, sizeZ / 2};
        double length = Math.sqrt(downX * downX + downY * downY + downZ * downZ);
        if (!(fill > 0) || fill >= 1 || !(length > 1e-9)) return centre;
        double[] up = {-downX / length, -downY / length, -downZ / length};

        int k = Math.abs(up[1]) >= Math.abs(up[0]) && Math.abs(up[1]) >= Math.abs(up[2]) ? 1
                : Math.abs(up[0]) >= Math.abs(up[2]) ? 0 : 2;
        int a = (k + 1) % 3;
        int b = (k + 2) % 3;

        double low = 0;
        double high = 0;
        for (int axis = 0; axis < 3; axis++) {
            double reach = up[axis] * size[axis];
            if (reach < 0) low += reach; else high += reach;
        }
        double target = fill * sizeX * sizeY * sizeZ;
        for (int i = 0; i < 50; i++) {
            double level = (low + high) / 2;
            if (settledVolume(size, up, k, a, b, level, null) < target) low = level; else high = level;
        }
        double[] moment = new double[3];
        double volume = settledVolume(size, up, k, a, b, (low + high) / 2, moment);
        if (!(volume > 0)) return centre;
        return new double[] {moment[0] / volume, moment[1] / volume, moment[2] / volume};
    }

    /** Volume under the level plane, column by column; fills {@code moment} with its first moments. */
    private static double settledVolume(double[] size, double[] up, int k, int a, int b,
                                        double level, double[] moment) {
        double stepA = size[a] / COLUMNS;
        double stepB = size[b] / COLUMNS;
        double volume = 0;
        for (int i = 0; i < COLUMNS; i++) {
            double posA = (i + 0.5) * stepA;
            for (int j = 0; j < COLUMNS; j++) {
                double posB = (j + 0.5) * stepB;
                double cut = Math.clamp((level - up[a] * posA - up[b] * posB) / up[k], 0, size[k]);
                // Fluid lies on the DOWN side of the cut: below it when up points along +k.
                double from = up[k] > 0 ? 0 : cut;
                double to = up[k] > 0 ? cut : size[k];
                double part = (to - from) * stepA * stepB;
                volume += part;
                if (moment == null) continue;
                moment[a] += part * posA;
                moment[b] += part * posB;
                moment[k] += part * (from + to) / 2;
            }
        }
        return volume;
    }

    /**
     * One share of a point mass handed to a block: the block's index on each axis and its weight.
     */
    public record Share(int x, int y, int z, double weight) {}

    /**
     * Spread a point mass over the block CENTRES around it so that their weighted mean is the point
     * itself — a physics engine that only takes mass per block then still gets the right centre.
     * Blocks are the unit cells {@code 0..count-1} per axis with centres at {@code index + 0.5}; a
     * point nearer a wall than half a block is held at the outermost centre. Weights sum to 1.
     */
    public static List<Share> spreadOverBlocks(double x, double y, double z,
                                               int countX, int countY, int countZ) {
        double[] point = {x, y, z};
        int[] count = {countX, countY, countZ};
        int[] base = new int[3];
        double[] far = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            double centred = Math.clamp(point[axis] - 0.5, 0, Math.max(0, count[axis] - 1));
            base[axis] = (int) Math.min(Math.floor(centred), Math.max(0, count[axis] - 2));
            far[axis] = count[axis] > 1 ? centred - base[axis] : 0;
        }
        List<Share> shares = new ArrayList<>(8);
        for (int corner = 0; corner < 8; corner++) {
            double weight = 1;
            int[] index = new int[3];
            for (int axis = 0; axis < 3; axis++) {
                boolean upper = (corner >> axis & 1) == 1;
                weight *= upper ? far[axis] : 1 - far[axis];
                index[axis] = base[axis] + (upper ? 1 : 0);
            }
            if (weight > 1e-9) shares.add(new Share(index[0], index[1], index[2], weight));
        }
        return shares;
    }
}
