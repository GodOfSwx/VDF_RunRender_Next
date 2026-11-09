package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample;
import dev.archetype.vfx.core.Model.SplineMeshGeometry;
import dev.archetype.vfx.core.PresentationChannels;
import dev.archetype.vfx.core.SplineFrameBuffer;
import dev.archetype.vfx.core.SplineMeshTemplate;
import dev.archetype.vfx.core.SplineMeshTemplateBuilder;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * G4 (S5 bước 4, review F1-F6): render state for SPLINE_MESH components.
 *
 * Ownership: the immutable {@link SplineMeshTemplate} cache holds STRONG
 * references (a GC-collected entry would force a rebuild mid-run and drop
 * the accounting); the map key is the geometry record so definitions die with
 * their WeakHashMap entry. Per-instance row state is keyed by the component
 * id String (review F3: row indices get reused across geometries; an Integer
 * box also misses outside the cache range) and the owning effect map is
 * identity-keyed with the effect held WEAKLY so expiry releases state without
 * an explicit caller.
 *
 * Data flow: the renderer READS what Core evaluated at the render fraction —
 * never a second evaluator. Prepare order: prepare(row) deforms once;
 * visibility/quality/bounds/submission re-read the state.
 */
final class SplineMeshRenderer {
    private static final long MAX_COLOR_VERTICES = 65_536; // policy: color vertices/component incl. caps

    private static final class CachedTemplate {
        final SplineMeshTemplate template;
        final long colorVertices;
        final long retainedBytes;
        CachedTemplate(SplineMeshGeometry geometry) {
            // Review v3-1: no strong ref back to the key — a value→key chain
            // would keep the weak key alive and defeat the map's reclamation.
            // Eviction stability comes from the LRU entry list below instead.
            this.template = SplineMeshTemplateBuilder.build(geometry);
            this.colorVertices = SplineMeshTemplateBuilder.vertexCount(geometry);
            this.retainedBytes = template.retainedBytes();
        }
    }

    /**
     * Review v4: a real LRU with eviction that RUNS when full. get() promotes
     * the entry to the back (most-recent); put() evicts least-recent entries
     * FIRST and only refuses when the new entry alone exceeds the ceiling or
     * nothing remains to evict. The count view stays in sync with eviction.
     */
    private static final class TemplateCache {
        private static final int MAX_ENTRIES = 256;
        private final java.util.ArrayDeque<SplineMeshGeometry> order = new java.util.ArrayDeque<>();
        private final Map<SplineMeshGeometry, CachedTemplate> map = new java.util.HashMap<>();
        /** Review v5-2: count-only entries share the SAME LRU order list and
         *  MAX_ENTRIES cap as templates — a count query that never built a
         *  template still registers its geometry in the order list, so both
         *  maps evict together and neither grows unbounded. */
        private final Map<SplineMeshGeometry, Long> counts = new java.util.HashMap<>();
        private long payloadBytes;

        /** LRU lookup: promotes the entry to most-recent on hit. */
        CachedTemplate get(SplineMeshGeometry geometry) {
            CachedTemplate entry = map.get(geometry);
            if (entry != null) {
                order.remove(geometry);
                order.addLast(geometry);
            }
            return entry;
        }
        /** Count lookup (promotes too); null when absent. */
        Long cachedCount(SplineMeshGeometry geometry) {
            Long count = counts.get(geometry);
            if (count != null) { order.remove(geometry); order.addLast(geometry); }
            return count;
        }
        void rememberCount(SplineMeshGeometry geometry, long count) {
            if (counts.put(geometry, count) == null && !map.containsKey(geometry)) {
                // First-seen count-only geometry: register in the LRU order so
                // the shared cap governs it, evicting the least-recent entry.
                while (order.size() >= MAX_ENTRIES) evictLeastRecent();
                order.addLast(geometry);
            }
        }
        /** Evicts the least-recent entry from BOTH maps and the order list. */
        private void evictLeastRecent() {
            var oldest = order.pollFirst();
            if (oldest == null) return;
            var removed = map.remove(oldest);
            counts.remove(oldest);
            if (removed != null) payloadBytes -= removed.retainedBytes;
        }
        /**
         * Inserts after evicting least-recent entries. Refuses ONLY when the
         * new entry alone exceeds the ceiling (nothing evicted could fit it)
         * — the full-cache case still runs the eviction loop below.
         */
        boolean put(SplineMeshGeometry geometry, CachedTemplate entry) {
            if (map.containsKey(geometry)) return true; // idempotent
            if (entry.retainedBytes > SplineMeshRenderer.PAYLOAD_LIMIT) return false;
            // Entry cap: evict least-recent until a slot frees.
            while (order.size() >= MAX_ENTRIES) evictLeastRecent();
            // Byte ceiling: evict least-recent until the payload fits.
            while (payloadBytes + entry.retainedBytes > SplineMeshRenderer.PAYLOAD_LIMIT && !order.isEmpty()) evictLeastRecent();
            if (payloadBytes + entry.retainedBytes > SplineMeshRenderer.PAYLOAD_LIMIT) return false;
            order.remove(geometry); // count-only entry promoted to template: keep one order slot
            order.addLast(geometry);
            map.put(geometry, entry);
            payloadBytes += entry.retainedBytes;
            return true;
        }
        long payloadBytes() { return payloadBytes; }
        int size() { return map.size(); }
        int countEntries() { return counts.size(); }
        void clear() { order.clear(); map.clear(); counts.clear(); payloadBytes = 0; }
    }

    /** Per-component render state; keyed by component id (rows can be reused). */
    private static final class RowState {
        final SplineMeshGeometry geometry; // guards stale state when a row changes geometry
        final SplineMeshTemplate template; // pins the template for this active row
        final SplineFrameBuffer frames;
        final double[] positions;
        final double[] normals;
        final float[] meshOut;
        final double[] controlScratch;
        /** Review v5-3: input identity of the LAST deformation — deforms only
         *  when the sampled control points or width/depth/twist actually
         *  changed, never merely because the fraction advanced. */
        private boolean deformed;
        private double width, depth, twist;
        private int pointCount = -1;
        private final double[] lastPoints;
        private int deformCount;
        RowState(SplineMeshGeometry geometry, SplineMeshTemplate template, int maxPoints) {
            this.geometry = geometry;
            this.template = template;
            this.frames = template.createFrameBuffer();
            this.positions = new double[template.nodeCount() * 3];
            this.normals = new double[template.nodeCount() * 3];
            this.meshOut = new float[template.vertexCount() * 8];
            this.controlScratch = new double[maxPoints * 3];
            this.lastPoints = new double[maxPoints * 3];
        }
        /** True when the sampled inputs differ from the last deformation. */
        boolean inputChanged(int count, double[] points, double w, double d, double t) {
            if (!deformed || count != pointCount || width != w || depth != d || twist != t) return true;
            for (int i = 0; i < count * 3; i++) if (points[i] != lastPoints[i]) return true;
            return false;
        }
        void recordDeformed(int count, double[] points, double w, double d, double t) {
            System.arraycopy(points, 0, lastPoints, 0, count * 3);
            pointCount = count; width = w; depth = d; twist = t; deformed = true;
            deformCount++;
        }
    }

    private final TemplateCache templates = new TemplateCache();
    private final WeakIdentityMap rowsByInstance = new WeakIdentityMap();
    private static final long PAYLOAD_LIMIT = 32L * 1024L * 1024L;
    /** Count plan-build counter for regression probes (review v4). */
    private long countPlanBuilds;
    /** Template-build counter for regression probes (review v5). */
    private long templateBuilds;

    /** The count provider this renderer offers to its backend's quality pass.
     *  Ownership flows backend→quality→topology explicitly (review v5-1):
     *  no static slot is involved. */
    SplineTopologyCountCache.Provider countProvider() {
        return this::countFor;
    }

    /** Count query routed through this renderer's cache; builds the plan at
     *  most once per geometry (the cache remembers; probes can count builds). */
    long countFor(SplineMeshGeometry geometry) {
        Long cached = templates.cachedCount(geometry);
        if (cached != null) return cached;
        countPlanBuilds++;
        long computed = SplineMeshTemplateBuilder.vertexCount(geometry);
        templates.rememberCount(geometry, computed);
        return computed;
    }

    /** How many times a count plan was actually built (regression probes). */
    long countPlanBuilds() { return countPlanBuilds; }

    /** How many times a TEMPLATE was actually built (regression probes, v5). */
    long templateBuilds() { return templateBuilds; }

    /** Deform count for one row (regression probes, v5): unchanged inputs
     *  must not deform again, changed inputs must deform exactly once. */
    int deformCount(VdfInstance effect, int row, SplineMeshGeometry geometry) {
        var state = stateFor(effect, row, geometry);
        return state != null ? state.deformCount : -1;
    }

    /** Test/probe convenience: submits and returns the submitted vertex count. */
    int submitAndCount(VdfInstance effect, int row, ComponentSample sample,
                       double[] matrix, Vec3 camera, Matrix4f view, boolean wire) {
        int[] counter = {0};
        var counting = new com.mojang.blaze3d.vertex.VertexConsumer() {
            @Override public com.mojang.blaze3d.vertex.VertexConsumer addVertex(float x, float y, float z) { counter[0]++; return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(float r, float g, float b, float a) { return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(int r, int g, int b, int a) { return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv(float u, float v) { return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv1(int u, int v) { return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv2(int u, int v) { return this; }
            @Override public com.mojang.blaze3d.vertex.VertexConsumer setNormal(float x, float y, float z) { return this; }
        };
        submit(counting, effect, row, sample, matrix, camera, view, wire);
        return counter[0];
    }

    /** Template lookup for planning (count/quality) without building render state. */
    SplineMeshTemplate templateFor(SplineMeshGeometry geometry) {
        return cacheTemplate(geometry).template;
    }

    /** Colored-vertex count for quality planning (planner/emitter shared source). */
    long colorVertices(SplineMeshGeometry geometry) {
        return cacheTemplate(geometry).colorVertices;
    }

    private CachedTemplate cacheTemplate(SplineMeshGeometry geometry) {
        var cached = templates.get(geometry);
        if (cached != null) return cached;
        templateBuilds++; // review v5: build counter at the actual build site
        cached = new CachedTemplate(geometry);
        // Review v3-2: an entry that does not fit is NOT cached — the caller
        // (prepare) keeps the built template in the ACTIVE RowState, so the
        // oversized geometry builds ONCE per admission, not once per frame.
        templates.put(geometry, cached);
        return cached;
    }

    /** Component id for the row (row indices get reused; ids are stable). */
    private static String componentId(VdfInstance effect, int row) {
        return effect.current.ids[row];
    }

    /** Immutable per-component PNG lookup for the real deformation path. */
    private static boolean textured(VdfInstance effect, int row) {
        var definition = effect.definition();
        var component = definition.components().get(effect.current.ids[row]);
        return definition.materials().get(component.material()).spec().texture() != null;
    }

    /** Existing state for the row's component — null when absent or the row's
     *  geometry changed (stale state must never be reused across geometries). */
    private RowState stateFor(VdfInstance effect, int row, SplineMeshGeometry geometry) {
        var instanceRows = rowsByInstance.get(effect);
        if (instanceRows == null) return null;
        var state = instanceRows.get(componentId(effect, row));
        return state != null && state.geometry.equals(geometry) ? state : null;
    }

    /** Whether the row already has prepared state for THIS geometry. */
    boolean hasPrepared(VdfInstance effect, int row, SplineMeshGeometry geometry) {
        return stateFor(effect, row, geometry) != null;
    }

    void prepare(VdfInstance effect, int row, ComponentSample sample) {
        var geometry = (SplineMeshGeometry) effect.definition()
                .geometries().get(effect.definition().components().get(effect.current.ids[row]).geometry()).spec();
        // Review v4: consult the ROW STATE first — an existing state pins its
        // template, so no cache lookup/build happens on the per-frame path.
        // Only a NEW state needs a template (cache hit or one build).
        var state = stateFor(effect, row, geometry);
        if (state == null) {
            var cached = cacheTemplate(geometry);
            state = new RowState(geometry, cached.template, 24);
            rowsByInstance.computeIfAbsent(effect, k -> new IdentityHashMap<>())
                    .put(componentId(effect, row), state);
        }

        // Data source per regime (design v3): Core evaluates DYNAMIC control
        // points into sample.splineControlPoints (count>0 only when the
        // geometry has controlPointPrograms — SplineControlPoints.evaluate
        // returns 0 for static splines). Static rows read their authored
        // points directly from the immutable geometry record.
        double[] points = state.controlScratch;
        int count;
        if (geometry.hasDynamicControlPoints()) {
            count = sample.splineControlPointCount;
            System.arraycopy(sample.splineControlPoints, 0, points, 0, count * 3);
        } else {
            count = geometry.controlPoints().size();
            for (int i = 0; i < count; i++) {
                var p = geometry.controlPoints().get(i);
                points[i * 3] = p.x();
                points[i * 3 + 1] = p.y();
                points[i * 3 + 2] = p.z();
            }
        }

        double width = sample.presentation[PresentationChannels.SPLINE_WIDTH];
        double depth = sample.presentation[PresentationChannels.SPLINE_DEPTH];
        double twist = sample.presentation[PresentationChannels.SPLINE_TWIST];
        // Review v5-3: ensurePrepared by ACTUAL geometry inputs — deforms only
        // when the sampled control points or width/depth/twist changed. The
        // backend's per-frame prepare call and RenderBounds' re-prepare both
        // funnel here, so an unchanged frame costs one comparison pass, and a
        // changed dynamic input deforms exactly once (no double deform).
        if (state.inputChanged(count, points, width, depth, twist)) {
            // Uniform dynamic or static: recompute frames from the sampled points.
            // Adaptive rows arrive with their authored static points (admission
            // rejects adaptive+dynamic), so update always matches the fixed set.
            state.frames.update(points, count);
            // Use the ROW's pinned template (state.template): even when the cache
            // evicted the entry (or refused to store an oversized one), the active
            // row keeps a stable template across frames — no per-frame rebuild.
            state.template.deformInto(width, depth, twist, state.positions, state.normals, state.meshOut, state.frames);
            if (textured(effect, row))
                state.template.writeNormalizedTextureUvsInto(state.meshOut, state.frames);
            state.recordDeformed(count, points, width, depth, twist);
        }
    }

    /** Submits the prepared deformed mesh for the row (no re-deform). */
    void submitTextured(VertexConsumer vertices, VdfInstance effect, int row, ComponentSample sample,
                        double[] matrix, Vec3 camera, Matrix4f view, int width, int height, boolean wire) {
        var geometry = (SplineMeshGeometry) effect.definition()
                .geometries().get(effect.definition().components().get(effect.current.ids[row]).geometry()).spec();
        var state = stateFor(effect, row, geometry);
        if (state == null) {
            prepare(effect, row, sample);
            state = stateFor(effect, row, geometry);
        }
        if (wire) {
            submit(vertices, effect, row, sample, matrix, camera, view, true);
            return;
        }
        float[] mesh = state.meshOut;
        // PNG UVs are written by prepare() inside its real inputChanged deform;
        // submit must not rewrite them per frame.
        int vertexCount = state.template.vertexCount();
        float r = (float) sample.colorR, g = (float) sample.colorG, b = (float) sample.colorB;
        float alpha = Math.clamp((float) sample.opacity, 0, 1);
        double ox = sample.x - camera.x, oy = sample.y - camera.y, oz = sample.z - camera.z;
        double sx = sample.scaleX, sy = sample.scaleY, sz = sample.scaleZ;
        float insetU = .5f / Math.max(1, width), insetV = .5f / Math.max(1, height);
        float spanU = 1 - 2 * insetU, spanV = 1 - 2 * insetV;
        for (int v = 0; v < vertexCount; v++) {
            int o = v * 8;
            double px = mesh[o] * sx, py = mesh[o + 1] * sy, pz = mesh[o + 2] * sz;
            float vx = (float) (ox + matrix[0] * px + matrix[3] * py + matrix[6] * pz);
            float vy = (float) (oy + matrix[1] * px + matrix[4] * py + matrix[7] * pz);
            float vz = (float) (oz + matrix[2] * px + matrix[5] * py + matrix[8] * pz);
            float u = Math.clamp(mesh[o + 6], 0, 1) * spanU + insetU;
            float w = Math.clamp(mesh[o + 7], 0, 1) * spanV + insetV;
            vertices.addVertex(view, vx, vy, vz).setColor(r, g, b, alpha).setUv(u, w).setUv2(240, 240);
        }
    }

    /** Submits the prepared deformed mesh for the row (no re-deform). */
    void submit(VertexConsumer vertices, VdfInstance effect, int row, ComponentSample sample,
                double[] matrix, Vec3 camera, Matrix4f view, boolean wire) {
        var geometry = (SplineMeshGeometry) effect.definition()
                .geometries().get(effect.definition().components().get(effect.current.ids[row]).geometry()).spec();
        var state = stateFor(effect, row, geometry);
        if (state == null) {
            prepare(effect, row, sample);
            state = stateFor(effect, row, geometry);
        }
        float[] mesh = state.meshOut;
        int vertexCount = state.template.vertexCount();
        float r = (float) sample.colorR, g = (float) sample.colorG, b = (float) sample.colorB;
        float alpha = Math.clamp((float) sample.opacity, 0, 1);
        double ox = sample.x - camera.x, oy = sample.y - camera.y, oz = sample.z - camera.z;
        double sx = sample.scaleX, sy = sample.scaleY, sz = sample.scaleZ;
        // Local xyz helper: writes the transformed world-space vertex once.
        if (wire) {
            // Wire draws the quad EDGES: per quad emit corner pairs
            // (0,1), (1,2), (2,3), (3,0) — 8 vertices per quad, matching the
            // wire count contract. The previous form emitted the same vertex
            // four times (zero-length edges).
            for (int q = 0; q < vertexCount; q += 4) {
                for (int e = 0; e < 4; e++) {
                    int a = q + e, c = q + (e + 1) % 4;
                    emitEdge(vertices, view, matrix, mesh, a, c, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
                }
            }
        } else {
            for (int v = 0; v < vertexCount; v++) {
                emit(vertices, view, matrix, mesh, v, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
            }
        }
    }

    private static void emit(VertexConsumer vertices, Matrix4f view, double[] matrix, float[] mesh,
                             int v, double ox, double oy, double oz,
                             double sx, double sy, double sz, float r, float g, float b, float alpha) {
        int o = v * 8;
        double px = mesh[o] * sx, py = mesh[o + 1] * sy, pz = mesh[o + 2] * sz;
        float vx = (float) (ox + matrix[0] * px + matrix[3] * py + matrix[6] * pz);
        float vy = (float) (oy + matrix[1] * px + matrix[4] * py + matrix[7] * pz);
        float vz = (float) (oz + matrix[2] * px + matrix[5] * py + matrix[8] * pz);
        vertices.addVertex(view, vx, vy, vz).setColor(r, g, b, alpha);
    }

    private static void emitEdge(VertexConsumer vertices, Matrix4f view, double[] matrix, float[] mesh,
                                 int a, int c, double ox, double oy, double oz,
                                 double sx, double sy, double sz, float r, float g, float b, float alpha) {
        emit(vertices, view, matrix, mesh, a, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
        emit(vertices, view, matrix, mesh, c, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
    }

    /** World-space bounds of the prepared deformed mesh (design v3 transform). */
    void boundsInto(RenderBounds bounds, VdfInstance effect, int row, ComponentSample sample, double[] matrix) {
        var geometry = (SplineMeshGeometry) effect.definition()
                .geometries().get(effect.definition().components().get(effect.current.ids[row]).geometry()).spec();
        var state = stateFor(effect, row, geometry);
        if (state == null) return; // nothing prepared → nothing to enclose
        double sx = sample.scaleX, sy = sample.scaleY, sz = sample.scaleZ;
        int nodeCount = state.positions.length / 3;
        for (int n = 0; n < nodeCount; n++) {
            double px = state.positions[n * 3] * sx, py = state.positions[n * 3 + 1] * sy, pz = state.positions[n * 3 + 2] * sz;
            double wx = sample.x + matrix[0] * px + matrix[3] * py + matrix[6] * pz;
            double wy = sample.y + matrix[1] * px + matrix[4] * py + matrix[7] * pz;
            double wz = sample.z + matrix[2] * px + matrix[5] * py + matrix[8] * pz;
            bounds.include(wx, wy, wz, 0, 0, 0);
        }
    }

    /** Releases all row state and the shared template cache (reload/reset/close). */
    void clear() {
        rowsByInstance.clear();
        templates.clear();
    }

    /** Drops one effect's row state (expiry/stop); templates stay shared. */
    void releaseInstance(VdfInstance effect) {
        rowsByInstance.remove(effect);
    }

    /** Payload accounting for the retained templates (bytes). */
    long payloadBytes() {
        return templates.payloadBytes();
    }

    /** Entry count of the template cache (regression probes). */
    int templateCacheSize() {
        return templates.size();
    }

    /** Live tracked instances after expiring WeakReferences (regression probes). */
    int trackedInstanceCount() {
        rowsByInstance.purgeCleared();
        return rowsByInstance.backingSize();
    }

    /** Identity-keyed map holding the KEY weakly — an expired effect's row
     *  state releases with the instance itself, no explicit caller needed. */
    private static final class WeakIdentityMap extends java.util.AbstractMap<VdfInstance, Map<String, RowState>> {
        private final Map<VdfInstance, Map<String, RowState>> backing = new WeakHashMap<>();
        @Override public Map<String, RowState> get(Object key) { return backing.get(key); }
        @Override public Map<String, RowState> put(VdfInstance key, Map<String, RowState> value) { return backing.put(key, value); }
        @Override public Map<String, RowState> remove(Object key) { return backing.remove(key); }
        @Override public void clear() { backing.clear(); }
        @Override public java.util.Set<Entry<VdfInstance, Map<String, RowState>>> entrySet() { return backing.entrySet(); }
        @Override public int size() { return backing.size(); }
        int backingSize() { return backing.size(); }
        void purgeCleared() { backing.entrySet().removeIf(e -> e.getKey() == null); }
        Map<String, RowState> computeIfAbsent(VdfInstance key, java.util.function.Function<VdfInstance, Map<String, RowState>> fn) {
            var existing = backing.get(key);
            if (existing != null) return existing;
            var created = fn.apply(key);
            backing.put(key, created);
            return created;
        }
    }
}