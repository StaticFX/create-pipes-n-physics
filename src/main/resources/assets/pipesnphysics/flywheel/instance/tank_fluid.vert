#include "pipesnphysics:tank_wave.glsl"

// The common half of a tank's fluid, shared by both of its meshes: the surface and the box whose
// submerged part is the volume under it. Everything here is what the two agree on, the box, the plane,
// the slosh, a basis to lay texture out in, and each material vertex shader then places its OWN mesh.
//
// The varyings are declared HERE rather than in the material shaders because Flywheel concatenates the
// instance shader FIRST, and their values come from FlwInstance, which only this stage can see. The
// material shaders (which come after, in the same compilation unit) write the ones that differ per mesh
// and read the plain globals below.

// Packed into vec4s: each varying takes a whole slot, and under a shader pack the pack's own
// varyings need them (NVIDIA C5041 "cannot locate suitable resource").
flat out vec4 pnp_boxV;    // centre, plane offset
flat out vec4 pnp_halfV;   // half extents, debug
flat out vec4 pnp_planeV;  // normal, cut-at-water (the material shader sets w)
flat out vec4 pnp_sprite;
flat out vec4 pnp_waveV;   // slosh, centre in plane coordinates
flat out vec4 pnp_waveW;   // ripple height, heave, extent, stir
out vec3 pnp_worldPos;
out vec4 pnp_uvV;          // plane uv (wave field), tank uv (texture)

// Not varyings, vertex-stage scratch the material shaders read back.
vec3 pnp_boxCenter;
vec3 pnp_boxHalf;
vec3 pnp_planeNormal;
float pnp_planeOffset;
vec2 pnp_slosh;
vec2 pnp_centreUv;
float pnp_waveAmp;
float pnp_heave;
float pnp_extent;
float pnp_stir;
vec3 pnp_tangent;
vec3 pnp_bitangent;
float pnp_radius;

/** Where a point lands in the plane's own two axes. */
vec2 pnp_toPlane(vec3 point) {
    return vec2(dot(point, pnp_tangent), dot(point, pnp_bitangent));
}

void flw_instanceVertex(in FlwInstance i) {
    vec3 n = normalize(i.normal);

    // World X in this tank's frame, handed to us rather than picked off the normal. A basis chosen here
    // could only be built from n, and every such basis turns with the ship (so the texture and the waves
    // swim as it turns) and snaps wherever the choice of seed axis flips. The pose gives a world-locked
    // one for nothing, and world X is perpendicular to world up whatever the ship is doing.
    pnp_tangent = normalize(i.tangent);
    pnp_bitangent = cross(n, pnp_tangent);
    // The box's own diagonal is the shortest radius covering it whatever way the plane is tilted.
    pnp_radius = length(i.halfExtent);

    flw_vertexColor *= i.color;
    // Some drivers reject uint over float division, so cast explicitly, as Flywheel's own types do.
    flw_vertexLight = max(vec2(i.light) / 256.0, flw_vertexLight);

    pnp_boxCenter = i.center;
    pnp_boxHalf = i.halfExtent;
    pnp_planeNormal = n;
    pnp_planeOffset = i.planeOffset;
    pnp_sprite = i.uv;
    // The slosh arrives as a vector in the tank's own frame, so that Java never has to reproduce this
    // basis and the two can never disagree about which way the water is leaning.
    pnp_slosh = pnp_toPlane(i.slosh);
    pnp_centreUv = pnp_toPlane(i.center);
    pnp_waveAmp = i.waveAmp;
    pnp_heave = i.heave;
    pnp_extent = pnp_radius;
    pnp_stir = i.stir;

    pnp_boxV = vec4(pnp_boxCenter, pnp_planeOffset);
    pnp_halfV = vec4(pnp_boxHalf, i.debug);
    pnp_planeV = vec4(n, 0.0);
    pnp_waveV = vec4(pnp_slosh, pnp_centreUv);
    pnp_waveW = vec4(pnp_waveAmp, pnp_heave, pnp_extent, pnp_stir);
}
