package dev.vdfrunrender.network;

import dev.vdfrunrender.runtime.WakeSequencePlayback;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * Diagnostic helper for extracting canonical wake presentation state,
 * computing quantized SHA-256 parity digests, and generating structured diffs.
 * Isolated from production hot loops to preserve zero-allocation compliance.
 */
public final class WakeStateProbeHelper {

    private WakeStateProbeHelper() {}

    public record CanonicalDome(
            long birthSeq,
            double x, double y, double z,
            float dirX, float dirY, float dirZ,
            double birthTime, double age,
            double scaleRadius, double scaleLength,
            float bodyAlpha, float rimAlpha, float baseAlpha
    ) {}

    public record QuantizedDome(
            long birthSeq,
            long x, long y, long z,
            long dirX, long dirY, long dirZ,
            long birthTime, long age,
            long scaleRadius, long scaleLength,
            long bodyAlpha, long rimAlpha, long baseAlpha
    ) {
        public static QuantizedDome from(CanonicalDome d) {
            return new QuantizedDome(
                    d.birthSeq(),
                    quantize(d.x()), quantize(d.y()), quantize(d.z()),
                    quantize(d.dirX()), quantize(d.dirY()), quantize(d.dirZ()),
                    quantize(d.birthTime()), quantize(d.age()),
                    quantize(d.scaleRadius()), quantize(d.scaleLength()),
                    quantize(d.bodyAlpha()), quantize(d.rimAlpha()), quantize(d.baseAlpha())
            );
        }
    }

    /**
     * Quantizes a double value to fixed 1e-4 units: round(val * 10000.0).
     * Validates finite bounds before rounding.
     */
    public static long quantize(double val) {
        if (!Double.isFinite(val)) {
            throw new IllegalArgumentException("Non-finite value cannot be quantized: " + val);
        }
        if (val < -9e13 || val > 9e13) {
            throw new IllegalArgumentException("Value out of range for quantization: " + val);
        }
        return Math.round(val * 10000.0);
    }

    /**
     * Extracts canonical wake domes at the given timelineTime, sorted strictly by birthSeq ascending.
     */
    public static List<CanonicalDome> extract(WakeSequencePlayback playback, double timelineTime,
                                             double scaleRadius, double scaleLength,
                                             float bodyAlpha, float rimAlpha, float baseAlpha) {
        playback.prepareSubtick(timelineTime);
        int count = playback.getVisibleDomeCount();
        var list = new ArrayList<CanonicalDome>(count);

        for (int i = 0; i < count; i++) {
            long birthSeq = playback.getVisibleDomeBirthSeq(i);
            double x = playback.getVisibleDomePosX(i);
            double y = playback.getVisibleDomePosY(i);
            double z = playback.getVisibleDomePosZ(i);
            float dirX = playback.getVisibleDomeDirX(i);
            float dirY = playback.getVisibleDomeDirY(i);
            float dirZ = playback.getVisibleDomeDirZ(i);
            double birthTime = playback.getVisibleDomeBirthTime(i);
            double deathTime = playback.getVisibleDomeDeathTime(i);
            double age = Math.max(0.0, timelineTime - birthTime);
            double lifetime = deathTime - birthTime;
            float lifeProgress = lifetime > 0.0 ? (float) Math.clamp(age / lifetime, 0.0, 1.0) : 1.0f;

            double dynamicRadius = scaleRadius * (1.0 + 0.3 * lifeProgress);
            double dynamicLength = scaleLength;
            float effBaseAlpha = baseAlpha * (1.0f - lifeProgress);
            float effBodyAlpha = bodyAlpha * (1.0f - lifeProgress);
            float effRimAlpha = rimAlpha * (1.0f - lifeProgress);

            list.add(new CanonicalDome(
                    birthSeq, x, y, z, dirX, dirY, dirZ,
                    birthTime, age, dynamicRadius, dynamicLength,
                    effBodyAlpha, effRimAlpha, effBaseAlpha
            ));
        }

        // Camera-independent canonical ordering: strictly by birthSeq ascending
        list.sort(Comparator.comparingLong(CanonicalDome::birthSeq));
        return list;
    }

    public static List<CanonicalDome> extract(WakeSequencePlayback playback, double timelineTime) {
        return extract(playback, timelineTime, 1.0, 1.0, 0.12f, 0.95f, 1.0f);
    }

    public static List<CanonicalDome> extract(dev.vdfrunrender.runtime.VdfInstance instance, double timelineTime) {
        if (instance == null || instance.wakePlayback == null) {
            return List.of();
        }
        return extract(instance.definition(), instance.wakePlayback, timelineTime);
    }

    public static List<CanonicalDome> extract(dev.archetype.vfx.core.Model.Definition def, WakeSequencePlayback playback, double timelineTime) {
        var p = def.defaultParameters();
        double scaleRadius = p.getOrDefault("wake_scale_radius", 1.0);
        double scaleLength = p.getOrDefault("wake_scale_length", 1.0);
        float bodyA = (float) (double) p.getOrDefault("wake_body_alpha", p.getOrDefault("body_alpha", 0.12));
        float rimA = (float) (double) p.getOrDefault("wake_rim_alpha", p.getOrDefault("rim_alpha", 0.95));
        float baseAlpha = (float) (double) p.getOrDefault("wake_base_alpha", 1.0);
        return extract(playback, timelineTime, scaleRadius, scaleLength, bodyA, rimA, baseAlpha);
    }

    /**
     * Computes a canonical SHA-256 hex digest of the quantized domes.
     */
    public static String computeStateHash(List<CanonicalDome> domes) {
        if (domes.isEmpty()) {
            return "empty:0";
        }
        try {
            var md = MessageDigest.getInstance("SHA-256");
            var buf = ByteBuffer.allocate(domes.size() * 14 * Long.BYTES);
            for (var d : domes) {
                var q = QuantizedDome.from(d);
                buf.putLong(q.birthSeq());
                buf.putLong(q.x()); buf.putLong(q.y()); buf.putLong(q.z());
                buf.putLong(q.dirX()); buf.putLong(q.dirY()); buf.putLong(q.dirZ());
                buf.putLong(q.birthTime()); buf.putLong(q.age());
                buf.putLong(q.scaleRadius()); buf.putLong(q.scaleLength());
                buf.putLong(q.bodyAlpha()); buf.putLong(q.rimAlpha()); buf.putLong(q.baseAlpha());
            }
            return HexFormat.of().formatHex(md.digest(buf.array()));
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 digest unavailable", e);
        }
    }

    /**
     * Compares host and guest canonical dome lists and produces a detailed, field-by-field diff.
     */
    public static String generateDiff(List<CanonicalDome> host, List<CanonicalDome> guest) {
        if (host.equals(guest)) {
            return "MATCH (exact float match, count=" + host.size() + ")";
        }

        var sb = new StringBuilder();
        if (host.size() != guest.size()) {
            sb.append("Dome count mismatch: host=").append(host.size())
                    .append(" vs guest=").append(guest.size()).append("\n");
        }

        var hostMap = new LinkedHashMap<Long, CanonicalDome>();
        for (var d : host) hostMap.put(d.birthSeq(), d);

        var guestMap = new LinkedHashMap<Long, CanonicalDome>();
        for (var d : guest) guestMap.put(d.birthSeq(), d);

        var allSeqs = new TreeSet<Long>();
        allSeqs.addAll(hostMap.keySet());
        allSeqs.addAll(guestMap.keySet());

        int mismatchCount = 0;
        for (long seq : allSeqs) {
            var h = hostMap.get(seq);
            var g = guestMap.get(seq);

            if (h == null) {
                sb.append("Dome[birthSeq=").append(seq).append("]: missing on host\n");
                mismatchCount++;
                continue;
            }
            if (g == null) {
                sb.append("Dome[birthSeq=").append(seq).append("]: missing on guest\n");
                mismatchCount++;
                continue;
            }

            var qh = QuantizedDome.from(h);
            var qg = QuantizedDome.from(g);

            if (qh.equals(qg)) {
                continue;
            }

            mismatchCount++;
            sb.append("Dome[birthSeq=").append(seq).append("]:\n");
            checkField(sb, "posX", qh.x(), qg.x(), h.x(), g.x());
            checkField(sb, "posY", qh.y(), qg.y(), h.y(), g.y());
            checkField(sb, "posZ", qh.z(), qg.z(), h.z(), g.z());
            checkField(sb, "dirX", qh.dirX(), qg.dirX(), h.dirX(), g.dirX());
            checkField(sb, "dirY", qh.dirY(), qg.dirY(), h.dirY(), g.dirY());
            checkField(sb, "dirZ", qh.dirZ(), qg.dirZ(), h.dirZ(), g.dirZ());
            checkField(sb, "birthTime", qh.birthTime(), qg.birthTime(), h.birthTime(), g.birthTime());
            checkField(sb, "age", qh.age(), qg.age(), h.age(), g.age());
            checkField(sb, "scaleRadius", qh.scaleRadius(), qg.scaleRadius(), h.scaleRadius(), g.scaleRadius());
            checkField(sb, "scaleLength", qh.scaleLength(), qg.scaleLength(), h.scaleLength(), g.scaleLength());
            checkField(sb, "bodyAlpha", qh.bodyAlpha(), qg.bodyAlpha(), h.bodyAlpha(), g.bodyAlpha());
            checkField(sb, "rimAlpha", qh.rimAlpha(), qg.rimAlpha(), h.rimAlpha(), g.rimAlpha());
            checkField(sb, "baseAlpha", qh.baseAlpha(), qg.baseAlpha(), h.baseAlpha(), g.baseAlpha());
        }

        if (mismatchCount == 0 && host.size() == guest.size()) {
            return "MATCH (quantized 1e-4 parity, count=" + host.size() + ")";
        }
        return sb.toString();
    }

    private static void checkField(StringBuilder sb, String name, long qA, long qB, double rawA, double rawB) {
        if (qA != qB) {
            sb.append("  ").append(name).append(" mismatch: host=")
                    .append(String.format(Locale.ROOT, "%.4f (raw=%f)", qA / 10000.0, rawA))
                    .append(" vs guest=")
                    .append(String.format(Locale.ROOT, "%.4f (raw=%f)", qB / 10000.0, rawB))
                    .append("\n");
        }
    }
}
