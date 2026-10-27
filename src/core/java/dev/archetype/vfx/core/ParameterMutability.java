package dev.archetype.vfx.core;

/**
 * Declares whether a parameter may change dynamically at runtime without topology changes
 * or whether it determines definition structure and requires a rebuild if altered.
 */
public enum ParameterMutability {
    RUNTIME,
    STRUCTURAL
}
