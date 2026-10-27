package dev.archetype.vfx.core.geometry;

import dev.archetype.vfx.core.CoreException;

import java.util.regex.Pattern;

/**
 * P6 pilot (ARCHITECTURE_DEBT_REPAIR_PLAN mục P6.5): the resource-identifier
 * validation rules were duplicated across Model nested records
 * (CustomMeshGeometry.resource, TextureSet channels) — same pattern, same
 * length bound, same traversal/format guards. This helper owns those rules
 * once, following the existing SdfModelSupport pattern. Public Model records
 * remain the façade contract; no type moved, no alias created.
 */
public final class ResourceIdentifiers {
    private static final Pattern RESOURCE_PATTERN = Pattern.compile("^[a-z0-9_.-]+:[a-z0-9/._-]+$");
    private static final int MAX_LENGTH = 256;

    private ResourceIdentifiers() {}

    /** Blank identifiers are rejected with the caller's error code and field. */
    public static void requireText(String value, String errorCode, String field, String what) {
        if (value == null || value.isBlank()) {
            throw new CoreException(errorCode, field, what + " cannot be blank");
        }
        if (value.length() > MAX_LENGTH) {
            throw new CoreException(errorCode, field, what + " exceeds 256 characters");
        }
    }

    /** Format/traversal validation shared by mesh resources and texture channels. */
    public static void requireResourceFormat(String value, String errorCode, String field, String what) {
        if (!RESOURCE_PATTERN.matcher(value).matches()
                || value.contains("..")
                || value.contains("\\")
                || value.contains(":/")) {
            throw new CoreException(errorCode, field, "Invalid " + what + ": " + value);
        }
    }
}
