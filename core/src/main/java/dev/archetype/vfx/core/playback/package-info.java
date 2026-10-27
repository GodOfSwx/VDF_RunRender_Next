/**
 * Single-owner playback implementation: clocks, parameter rebinding, emission, particles,
 * presentation and checkpoint validation share one authoritative state graph.
 *
 * <p>{@link dev.archetype.vfx.core.CoreEffectInstance} remains the public compatibility API.
 * The engine and opaque checkpoint are the only cross-package implementation gateways;
 * mutable stores, event queues and scheduling helpers stay package-private here.
 */
package dev.archetype.vfx.core.playback;
