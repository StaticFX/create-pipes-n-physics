package de.devin.pipesnphysics.compat;

/**
 * One Sable sub-level's logical rigid-body pose flattened to plain math: its unique id,
 * world-space position (center of rotation / mass), and orientation quaternion. Used by
 * motion-head fields without exposing Sable's own types to the engine.
 */
public record SubLevelPose(String id,
                           double posX, double posY, double posZ,
                           double quatX, double quatY, double quatZ, double quatW) {}
