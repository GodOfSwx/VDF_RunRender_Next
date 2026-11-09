package dev.vdfrunrender.gameplay;

import java.util.UUID;

/**
 * One damage pulse of a live laser. A pulse carries the release-locked cast and the authoritative
 * server tick it belongs to, so the adapter resolves targets from live world state for that tick.
 */
public record LaserPulse(LaserCast cast, long pulseTick) {
    public LaserPulse {
        if (cast == null) throw new IllegalArgumentException("cast is required");
    }
}
