package dev.archetype.vfx.core.authoring;

import dev.archetype.vfx.core.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Bounded deterministic spatial patterns lowered into ordinary component transforms. */
final class QuickVdfPatternAuthoring {
    private QuickVdfPatternAuthoring() {}
    static JsonArray expand(JsonObject layer, String location) {
        JsonArray result = new JsonArray();
        if (!layer.has("pattern")) { result.add(layer); return result; }
        require(!layer.has("repeat_along_path"), "CORE_QUICK_PATTERN", location,
                "pattern and repeat_along_path cannot be combined");
        JsonObject pattern = obj(layer.get("pattern"));
        String kind = token(pattern, "kind", "RING", "ROW", "GRID");
        exact(pattern, location + ".pattern", switch (kind) {
            case "RING" -> new String[]{"kind", "count", "radius", "plane", "start_degrees", "arc_degrees", "delay"};
            case "ROW" -> new String[]{"kind", "count", "spacing", "axis", "delay"};
            default -> new String[]{"kind", "rows", "columns", "spacing", "plane", "delay"};
        });
        int rows = kind.equals("GRID") ? (int) integer(pattern, "rows", 1, 128) : 1;
        int columns = (int) (kind.equals("GRID") ? integer(pattern, "columns", 1, 128) : integer(pattern, "count", 1, 128));
        int count = rows * columns;
        require(count <= 128, "CORE_QUICK_PATTERN", location, "A pattern supports at most 128 elements");
        double delay = pattern.has("delay") ? number(pattern.get("delay"), 0, 3600, location) : 0;
        double activation = layer.has("activation") ? number(layer.get("activation"), 0, 3600, location) : 0;
        double[] offset = layer.has("offset") ? vector(layer.get("offset"), location) : new double[3];
        String plane = pattern.has("plane") ? token(pattern, "plane", "XY", "XZ", "YZ") : "XZ";
        String axis = pattern.has("axis") ? token(pattern, "axis", "X", "Y", "Z") : "X";
        double radius = kind.equals("RING") ? number(pattern.get("radius"), 0.000001, 1_000_000, location) : 0;
        double start = pattern.has("start_degrees") ? number(pattern.get("start_degrees"), -360000, 360000, location) : 0;
        double arc = pattern.has("arc_degrees") ? number(pattern.get("arc_degrees"), 0.000001, 360, location) : 360;
        double dx = 0, dy = 0;
        if (kind.equals("ROW")) dx = number(pattern.get("spacing"), 0.000001, 1_000_000, location);
        if (kind.equals("GRID")) {
            require(pattern.has("spacing") && pattern.get("spacing").isJsonArray()
                            && pattern.getAsJsonArray("spacing").size() == 2,
                    "CORE_QUICK_PATTERN", location, "Grid spacing requires two numbers");
            dx = number(pattern.getAsJsonArray("spacing").get(0), 0.000001, 1_000_000, location);
            dy = number(pattern.getAsJsonArray("spacing").get(1), 0.000001, 1_000_000, location);
        }
        for (int i = 0; i < count; i++) {
            double a, b;
            if (kind.equals("RING")) {
                double fraction = arc == 360 ? (double) i / count : count == 1 ? 0 : (double) i / (count - 1);
                double angle = Math.toRadians(start + arc * fraction);
                a = radius * Math.cos(angle); b = radius * Math.sin(angle);
            } else {
                a = ((i % columns) - (columns - 1) * 0.5) * dx;
                b = ((i / columns) - (rows - 1) * 0.5) * dy;
            }
            double x = offset[0], y = offset[1], z = offset[2];
            if (kind.equals("ROW")) {
                switch (axis) { case "X" -> x += a; case "Y" -> y += a; default -> z += a; }
            } else {
                switch (plane) { case "XY" -> { x += a; y += b; } case "YZ" -> { y += a; z += b; }
                    default -> { x += a; z += b; } }
            }
            JsonObject item = layer.deepCopy();
            item.remove("pattern");
            item.addProperty("id", text(layer, "id") + "_" + (i + 1));
            JsonArray position = new JsonArray(); position.add(x); position.add(y); position.add(z);
            item.add("offset", position);
            require(activation + i * delay <= 3600, "CORE_QUICK_PATTERN", location, "Pattern activation exceeds 3600 seconds");
            item.addProperty("activation", activation + i * delay);
            result.add(item);
        }
        return result;
    }
    private static double number(JsonElement value, double min, double max, String location) {
        require(value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber(),
                "CORE_QUICK_PATTERN", location, "Finite numeric pattern value required");
        double number = value.getAsDouble();
        require(Double.isFinite(number) && number >= min && number <= max,
                "CORE_QUICK_PATTERN", location, "Pattern value outside its allowed range");
        return number;
    }
    private static double[] vector(JsonElement value, String location) {
        require(value.isJsonArray() && value.getAsJsonArray().size() == 3,
                "CORE_QUICK_PATTERN", location, "Pattern offset requires three numbers");
        double[] result = new double[3];
        for (int i = 0; i < 3; i++) result[i] = number(value.getAsJsonArray().get(i), -1_000_000, 1_000_000, location);
        return result;
    }
}
