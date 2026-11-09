# Fluid Traits — Droplets and Continuous Surface Meshes

Fluid components use Core's fluid simulation. Without `fluid.surface`, the renderer draws individual sphere droplets. With `fluid.surface`, it reconstructs one density surface from the component's particles and draws that mesh with a vanilla Minecraft shader. The particles remain simulation samples inside the surface.

The surface path does not add a custom visual shader. Compatibility with a particular Iris version or shader pack still requires a real client check with that combination.

---

## 1. Quick Example: Complete Valid Liquid Effect

Below is a complete, standalone Quick VDF effect definition (`vdfrunrender:audit/liquid_water`) demonstrating a bounded 3D droplet cluster falling under gravity, interacting with solid ground, and fading before expiration.

```json
{
  "vdf_version": 1,
  "id": "vdfrunrender:audit/liquid_water",
  "paths": [
    {
      "id": "drop_origin",
      "kind": "LINEAR",
      "space": "LOCAL",
      "start": [0, 2.5, 0],
      "end": [0, 2.5, 0]
    }
  ],
  "geometries": [
    {
      "id": "droplet_sphere",
      "kind": "SPHERE",
      "radius": 0.08,
      "facets": 8
    }
  ],
  "materials": [
    {
      "id": "water_mat",
      "color": [0.25, 0.75, 1.0, 0.85],
      "blend": "ALPHA",
      "lighting": "FULLBRIGHT"
    }
  ],
  "components": [
    {
      "id": "water_emitter",
      "role": "CORE",
      "geometry": "droplet_sphere",
      "material": "water_mat",
      "path": "drop_origin",
      "drivers": [],
      "emission": {
        "burst_count": 64,
        "rate_per_second": 0,
        "element_lifetime_seconds": 3.0,
        "motion": {
          "spawn_shape": "SPHERE",
          "dimensions": [0.2, 0.2, 0.2],
          "velocity": [0, -0.5, 0],
          "velocity_variation": [0.08, 0.08, 0.08],
          "acceleration": [0, 0, 0],
          "drag": 0.0,
          "seed": 47001
        },
        "particle_simulation": {
          "capacity": 128,
          "particle_lifetime_seconds": 3.0,
          "simulation_space": "WORLD",
          "size_over_life": {
            "interpolation": "LINEAR",
            "keys": [
              { "time": 0.0, "value": 1.0 },
              { "time": 1.0, "value": 1.0 }
            ]
          },
          "opacity_over_life": {
            "interpolation": "LINEAR",
            "keys": [
              { "time": 0.0, "value": 0.85 },
              { "time": 0.8, "value": 0.85 },
              { "time": 1.0, "value": 0.0 }
            ]
          },
          "collision_response": {
            "mode": "BOUNCE",
            "restitution": 0.2,
            "friction": 0.3
          },
          "fluid": {
            "smoothing_radius": 0.45,
            "particle_mass": 0.02,
            "rest_density": 2.0,
            "stiffness": 4.0,
            "viscosity": 0.05,
            "max_step_seconds": 0.005,
            "surface_tension": 0.02,
            "iterations": 2
          }
        }
      }
    }
  ],
  "composition": {
    "initial_phase": "fluid_phase",
    "phases": [
      {
        "id": "fluid_phase",
        "components": [
          "water_emitter"
        ],
        "completion": {
          "kind": "ALL_COMPONENTS"
        }
      }
    ],
    "transitions": []
  }
}
```

---

## 2. Authoring Parameters & Schema

Fluid droplet clusters are authored within `emission.particle_simulation.fluid` and `geometries` (SPHERE).

| JSON Key | Valid Range | Physical Role & Description |
|---|---|---|
| `fluid.viscosity` | $[0.0, 100.0]$ | Fluid shear dissipation resistance. Suppresses relative velocity jitter within the droplet cluster. Distinct from atmospheric air drag. |
| `fluid.surface_tension` | $[0.0, 100.0]$ | Cohesion and curvature forces between nearby simulation samples; this is not a force toward a computed cluster centroid. |
| `fluid.smoothing_radius` | $[0.05, 8.0]$ (default 0.45) | SPH kernel support radius $h$. Defines the neighborhood range for pressure, viscosity, and surface tension calculations. |
| `fluid.particle_mass` | $[0.000001, 100.0]$ (default 0.02) | Mass of each individual simulation droplet. |
| `fluid.rest_density` | $[0.001, 10000.0]$ (default 2.0) | Target equilibrium density $\rho_0$ for fluid pressure forces. |
| `fluid.stiffness` | $[0.0, 100.0]$ (default 4.0) | WCSPH uses linear pressure $P = k \max(0, \rho - \rho_0)$. Zero disables this pressure term; this is not the seventh-power Tait equation. |
| `fluid.max_step_seconds` | WCSPH: $[0.001, 0.01]$, default 0.005; PBF: $[0.001, 1/30]$, default $1/60$ | Substep ceiling; stability rules may select smaller steps. |
| `collision_response.mode` | `"BOUNCE"` / `"SLIDE"` | Surface reaction behavior on contact with solid blocks/entities. |
| `collision_response.restitution` | $[0.0, 1.0]$ | Velocity bounce restitution along the surface contact normal. |
| `collision_response.friction` | $[0.0, 1.0]$ | Tangential velocity damping upon surface contact. |
| `geometries[].radius` | $[0.005, 2.0]$ | Visible render radius of each spherical droplet. Distinct from smoothing radius. |
| `size_over_life` | Each key remains within the Core range $[0, 64]$; `geometries[].radius` × maximum key value must be $≤ 8.0$ | Particle size can vary over its lifetime while keeping the effective sphere radius within the supported collision-query bound. |
| `geometries[].facets` | $[3, 8]$ | Sphere subdivision count. Capped at 8 facets for droplet clusters to guarantee strict vertex budget. |
| `particle_simulation.capacity`| $\le 128$ | Maximum live droplet particles per component in the 3D sphere cluster pipeline. |


`fluid.solver` is `WCSPH` (default) or `PBF`. Both are simulation choices, not
render quality tiers. The table describes the bounds enforced by
[SphFluidSpec](../../src/core/java/dev/archetype/vfx/core/SphFluidSpec.java);
[SphFluidSolver](../../src/core/java/dev/archetype/vfx/core/SphFluidSolver.java)
and the full-spec
[CPU backend](../../src/core/java/dev/archetype/vfx/core/compute/CpuFallbackComputeBackend.java)
use the linear WCSPH pressure law above. PBF uses density constraints instead.
Do not compare different solvers as if they must produce identical trajectories.

---

## Continuous Surface Mesh

Add this object inside `emission.particle_simulation.fluid`:

```json
"surface": {
  "resolution": 24,
  "iso_level": 0.08,
  "max_triangles": 16384
}
```

`resolution` controls the density grid (8–32 samples per axis in this runtime). Each axis fits the particle extent plus kernel support separately, with a 3:1 cell aspect limit to bound sampling cost while preserving thickness detail in shallow layers. `iso_level` selects the density boundary (0.001–20): a lower value generally expands the surface and joins nearby lobes. `max_triangles` is a hard output limit (128–16384). Separated groups share it: when full detail exceeds the cap, their density grids lower presentation detail before emission. Singleton iso-spheres remain complete. If the minimum detail still cannot fit, the mesh reports truncation; retune the effect instead of treating truncated output as a complete surface.

The mesh is rebuilt from interpolated particle positions, separately for each component. Compact-support kernels are grouped by overlap (center distance at most twice the smoothing radius). A connected body retains its original grid; separated groups use local grids so spray diameter does not dictate droplet sampling detail. A standalone kernel has an analytic Poly6 iso-sphere, tessellated into the same surface mesh. All groups share one triangle cap. This does not add carrier-sphere rendering. A very long, thin connected chain still shares one bounded grid and can lose detail; this path is not an adaptive sparse-grid solver. Rendering does not feed back into the solver. Visibility bounds include the kernel radius and a grid-cell margin. Color and opacity are averaged over the visible particles and multiplied by the component's material tint; this mode does not reproduce separate colors for individual droplets. Surface normals provide smooth shading through vertex colors, using the existing vanilla rendering pipeline.

The carrier `SPHERE` geometry supplies the collision radius, rather than the rendered shape. Its radius multiplied by every `size_over_life` value must be at least `fluid.smoothing_radius`. This conservative support covers the density kernels, but grid interpolation is approximate and it can leave a visible gap between the density boundary and a solid surface. It is not a mesh-against-world contact solver or world clipping pass. Check the rendered surface against the target terrain. Use opacity to fade the body; shrinking its carrier below this support radius is rejected.

Surface mode retains the sphere fluid restrictions: at most 128 particles per component, constant unit component scale, untextured FULLBRIGHT material, no coupling, trails or sub-emitters. It does not provide refraction, reflections, or an elastic skin. A thinning cloud can separate into lobes or disappear below the density threshold.

The mesh water example uses 128 samples at mass 0.01, smoothing radius 0.18, carrier radius 0.22, stiffness 8.0, viscosity 0.005 and surface tension 0.0005. Collision restitution 0.5 supplies upward motion, while impact splash strength 0.5 redirects part of the lost normal energy into tangential spray. Friction 0.12 damps repeated contacts. The surface uses resolution 24 and iso level 0.025; it starts as a compact falling body and separates into droplets after impact.

## Impact Splash

For fluid particles using a `BOUNCE` or `SLIDE` collision response, add this optional object inside `emission.particle_simulation.fluid`:

```json
"impact_splash": {
  "strength": 0.75,
  "min_speed": 1.2
}
```

`strength` is required, finite, and within 0–1. `min_speed` is the closing speed along the contact normal in blocks per second; it defaults to 1.2 and must be finite and at least 0.1. A contact at or below this threshold keeps the ordinary collision response. Omitting the object, or setting strength to zero, retains the previous behavior.

Splash redirects a fraction `strength²` of the normal kinetic energy lost by the collision into tangential motion. It preserves the normal bounce/slide response and does not add kinetic energy. Incoming tangential flow determines the spray direction with a small deterministic turn; a normal-only impact gets a direction derived from the instance seed and particle identity. It does not prescribe a radial crown or change the mesh directly. Restitution still controls upward bounce; high restitution can make the whole body rebound. The speed threshold prevents ordinary floor-support microcontacts from continuously spraying particles.

Use low viscosity and surface tension to let droplets separate. The density mesh still needs suitable support radius, iso level, and grid resolution to display the separated droplets; live simulation samples do not guarantee visible mesh islands on a coarse grid. Validate the falling body and the splash together rather than tuning only the final frame.

## 3. The Three Reference Liquid Presets

Three audited presets are included in `src/next/resources/assets/vdfrunrender/vdf/audit/`:

| Liquid Preset | Resource ID | Viscosity $\mu$ | Surface Tension $\sigma$ | Contact Response | Visual Appearance |
|---|---|---|---|---|---|
| **Water** | `vdfrunrender:audit/liquid_water` | $0.05$ | $0.02$ | `BOUNCE` ($e=0.2, f=0.3$) | Thin, agile, translucent cyan/blue droplets that splash and disperse widely upon floor impact. |
| **Oil** | `vdfrunrender:audit/liquid_oil` | $0.50$ | $0.08$ | `SLIDE` ($e=0.05, f=0.4$) | Amber/golden droplets with higher viscosity than water, authored to slide with reduced bounce. |
| **Slime** | `vdfrunrender:audit/liquid_slime` | $2.00$ | $0.20$ | `SLIDE` ($e=0.0, f=0.8$) | Highly cohesive lime-green cluster with strong surface tension, minimal dispersion, and sticky sliding friction. |

---

## 4. Commands & Testing

### Playing Effects in Client
Use the vanilla `/vdf play` command:
```text
/vdf play vdfrunrender:audit/liquid_water
/vdf play vdfrunrender:audit/liquid_oil
/vdf play vdfrunrender:audit/liquid_slime
/vdf play vdfrunrender:audit/liquid_surface_mesh_water
```
Or open the **Effect Browser Screen** (`VdfEffectBrowserScreen`) to search, inspect parameters, preview from different camera angles, and scrub playback.

`liquid_surface_mesh_water` is the continuous mesh example. The three original water/oil/slime presets retain their individual sphere rendering.

The mesh example begins fading after 1.152 seconds and its particles expire at 2.4 seconds. Its burst emitter lasts 0.05 seconds, so Core's `ALL_COMPONENTS` completion horizon retires the instance at 2.45 seconds.

After preparing the probe classes and client launch artifacts described in `AGENTS.md`, run `python tools/run-fluid-surface-probe.py`. It writes real-client captures and geometry, contact, pause, fade and natural-removal telemetry under `runtime/build/reports/fluid-surface-probe/`. This probe uses the vanilla development client; it does not test Iris or a shader pack.

### Hot-Reloading Assets
- In development client: Press `F3 + T` to reload resource packs and definitions.
- If modifying JSON source files under `src/next/resources/`, ensure `:runtime:processResources` runs or compile with Gradle so the updated files copy to build outputs.

---

## 5. Physical Invariants & Boundaries

1. **Viscosity vs Atmospheric Drag:**
   - `fluid.viscosity` acts strictly internally between neighbor fluid particles based on relative velocity $\mathbf{v}_j - \mathbf{v}_i$ across the kernel.
   - For ordinary particles, `motion.drag` damps velocity against the reference frame. The Core fluid integration path does not consume `motion.drag`, `motion.acceleration`, or ordinary particle `force_fields`; these are not fluid controls.
2. **Surface Tension as Cohesion:**
   - Surface tension models cohesion between simulation samples. The default presets below render discrete spheres; optional `fluid.surface` reconstructs a continuous density mesh from those samples.
3. **Render Geometry vs Smoothing Radius:**
   - In droplet mode, the visible sphere radius (`geometries[].radius` $\times$ particle `size`) governs rendering, bounds, and contact sweep offset. In surface mode it supplies only the collision envelope; density supplies the rendered shape, and visibility bounds cover the kernel support plus grid interpolation margin.
   - For sphere-fluid components, `geometries[].radius` must be a fixed finite value in $[0.005, 2.0]$ and component `scale` must be fixed unit scale. Runtime parameters and animated scale/radius expressions are rejected because the current contact path captures the sphere radius when the effect is created.
   - Particle `size` and `size_over_life` continue to change the effective droplet size. The validator checks every size-curve key and requires `geometries[].radius` × the largest key value $≤ 8.0$; the curve interpolation stays between its keys.
   - The solver `smoothing_radius` governs the neighborhood search radius for SPH force calculations.
4. **Gravity:**
   - Production fluid đường CPU dùng gravity hướng xuống thế giới cố định ($-9.81\text{ m/s}^2$,
     density-scaled) — hằng số này nằm trong `CpuFallbackComputeBackend`, **không** nằm trong
     `SphFluidSolver`; bản thân solver không có số hạng gravity.
5. **CPU Fallback Backend:**
   - OpenGL compute kernels (`Gl43ComputeBackend`) hiện chỉ nhận fluid **WCSPH, inviscid và
     không surface tension** — điều kiện thật là
     `solver() == WCSPH && surfaceTension() <= 0 && viscosity() <= 0`
     (`Gl43ComputeBackend.supportsFluidSpec`). Nghĩa là PBF cũng bị loại, không chỉ fluid có
     $\mu > 0$ hay $\sigma > 0$. Mọi trường hợp bị loại chạy trên backend CPU
     (`CpuFallbackComputeBackend`).
6. **Slime Model Scope:**
   - Slime in V1 is modeled as a viscous, cohesive droplet cluster. It does not include continuous viscoelastic sheet meshes, tensile stringing, or plastic shape retention.
7. **Solid Contact Only:**
   - Collision detection interacts with solid Minecraft blocks and entities via `MinecraftParticleCollisions`. It does not mix with or modify vanilla water/lava fluid blocks.
8. **Pure Core Boundary:**
   - Core simulation remains 100% pure Java without any platform or rendering dependencies.





