package dev.archetype.vfx.core.v2.benchmark;

import java.math.BigDecimal;
import static dev.archetype.vfx.core.v2.benchmark.IndependentIntervalOracle.*;

/** Exact polynomial signs for supported corpus families; never calls Core geometry. */
final class AnalyticalCcdReference {
    private static final BigDecimal TWO = BigDecimal.valueOf(2);
    private static BigDecimal exact(double x) { return new BigDecimal(x); }
    private static BigDecimal square(BigDecimal x) { return x.multiply(x); }

    static OracleResult solve(CcdBenchmarkCorpus.CcdTestCase c) {
        if (c.groupName().equals(CcdBenchmarkCorpus.GROUP_NEAR_MISS)) return separatedPlane(c);
        if (!c.groupName().equals(CcdBenchmarkCorpus.GROUP_MULTIPLE_WINDOWS)) return null;
        for (double x : new double[]{c.a0x(),c.a0y(),c.a0z(),c.b0x(),c.b0y(),c.b0z(),c.c0x(),c.c0y(),c.c0z(),
                c.a1x(),c.a1y(),c.a1z(),c.b1x(),c.b1y(),c.b1z(),c.c1x(),c.c1y(),c.c1z(),c.s0y(),c.s1y()}) {
            if (x != 0) return null;
        }
        if (c.s0z() != c.e0z() || c.s1z() != c.e1z()) return null;
        BigDecimal sx = exact(c.s0x()), dx = exact(c.s1x()).subtract(sx);
        BigDecimal y = exact(c.e0y()), dy = exact(c.e1y()).subtract(y);
        BigDecimal vx = exact(c.e0x()).subtract(sx);
        BigDecimal dvx = exact(c.e1x()).subtract(exact(c.s1x())).subtract(vx);
        BigDecimal z = exact(c.s0z()), dz = exact(c.s1z()).subtract(z);
        BigDecimal r = exact(Math.max(1e-6, c.radius()));
        if (dx.signum() <= 0 || dy.signum() <= 0 || y.signum() >= 0 || dz.signum() > 0) return null;
        double a = -c.e0y() / (c.e1y() - c.e0y());
        if (!(a > 0 && a < 1)) return null;
        BigDecimal hi = exact(a);
        while (y.add(dy.multiply(hi)).signum() > 0) { a = Math.nextDown(a); hi = exact(a); }
        BigDecimal vh = vx.add(dvx.multiply(hi));
        BigDecimal vMin = vx.min(vh), vMax = vx.max(vh);
        // |sx| and |y|/sqrt(vx²+y²) decrease up to a, while positive z is nonincreasing.
        // These checks also guarantee the closest projection stays inside the capsule axis.
        if (vMin.signum() <= 0 || sx.add(dx.multiply(hi)).signum() >= 0
                || z.add(dz.multiply(hi)).signum() <= 0
                || dy.multiply(vx).subtract(y.multiply(dvx)).signum() <= 0
                || square(vMin).add(sx.multiply(vMax)).signum() <= 0) return null;
        if (polynomial(BigDecimal.ZERO,sx,dx,y,dy,vx,dvx,z,dz,r).signum() <= 0
                || polynomial(hi,sx,dx,y,dy,vx,dvx,z,dz,r).signum() > 0) return null;
        BigDecimal lo = BigDecimal.ZERO;
        int nodes = 0;
        while (hi.subtract(lo).compareTo(new BigDecimal("1e-12")) > 0) {
            BigDecimal mid = lo.add(hi).divide(TWO);
            if (polynomial(mid,sx,dx,y,dy,vx,dvx,z,dz,r).signum() <= 0) hi=mid; else lo=mid;
            nodes++;
        }
        OracleResult out = new OracleResult();
        out.status = OracleStatus.CONTACT;
        out.toiLower = Math.max(0,Math.nextDown(lo.doubleValue()));
        out.toiUpper = Math.min(1,Math.nextUp(hi.doubleValue()));
        out.earliestToi = out.toiUpper;
        out.minUncertified = out.toiLower;
        out.nodesEvaluated = nodes;
        return out;
    }

    private static BigDecimal polynomial(BigDecimal t,BigDecimal sx,BigDecimal dx,BigDecimal y,BigDecimal dy,
            BigDecimal vx,BigDecimal dvx,BigDecimal z,BigDecimal dz,BigDecimal r) {
        BigDecimal xt=sx.add(dx.multiply(t)), yt=y.add(dy.multiply(t));
        BigDecimal vt=vx.add(dvx.multiply(t)), zt=z.add(dz.multiply(t));
        // (distance²-radius²)*axisLength², evaluated exactly on binary input values.
        return square(zt).subtract(square(r)).multiply(square(vt).add(square(yt)))
                .add(square(xt.multiply(yt)));
    }

    private static OracleResult separatedPlane(CcdBenchmarkCorpus.CcdTestCase c) {
        BigDecimal capMax = exact(c.s0x()).add(exact(c.s0y()))
                .max(exact(c.e0x()).add(exact(c.e0y())))
                .max(exact(c.s1x()).add(exact(c.s1y())))
                .max(exact(c.e1x()).add(exact(c.e1y())));
        BigDecimal triMin = exact(c.a0x()).add(exact(c.a0y()))
                .min(exact(c.b0x()).add(exact(c.b0y())))
                .min(exact(c.c0x()).add(exact(c.c0y())))
                .min(exact(c.a1x()).add(exact(c.a1y())))
                .min(exact(c.b1x()).add(exact(c.b1y())))
                .min(exact(c.c1x()).add(exact(c.c1y())));
        BigDecimal gap = triMin.subtract(capMax);
        BigDecimal r = exact(Math.max(1e-6,c.radius()));
        if (gap.signum() <= 0 || square(gap).compareTo(square(r).multiply(TWO)) <= 0) return null;
        OracleResult out=new OracleResult();
        out.status=OracleStatus.SEPARATED;
        return out;
    }
}
