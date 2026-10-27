package dev.archetype.vfx.core;

/** A user-facing validation or execution error, with a stable code and location. */
public final class CoreException extends IllegalArgumentException {
    private static final long serialVersionUID = 1L;
    private final String code;
    private final String path;
    public CoreException(String code, String path, String message) {
        super(code + " at " + path + ": " + message);
        this.code = code;
        this.path = path;
    }
    public String code() { return code; }
    public String path() { return path; }
}
