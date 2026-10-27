package dev.archetype.vfx.core.v2.benchmark;

import dev.archetype.vfx.core.v2.collision.*;
import org.junit.jupiter.api.Test;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

public class CcdMilestone1BaselineTest {
    private static volatile double consumed;
    static final class GroupStats {
        final String name;
        int totalCases, rawContact, rawSeparated, queryUnresolved, judgedUnresolved;
        int correctContact, correctSeparated, falseSeparated, falseContactTypeA, falseContactTypeB;
        int earlyContact, lateContact, invalidUnresolved, oracleInconclusive, analyticalCases;
        double maxToiError, sumToiError;
        int toiErrorCount;
        final int[][] matrix = new int[3][3];
        final List<Integer> evaluations = new ArrayList<>();
        GroupStats(String name) { this.name=name; }
    }

    static void classify(GroupStats s, ContinuousCapsuleResult q, IndependentIntervalOracle.OracleResult o) {
        s.totalCases++;
        s.matrix[o.status.ordinal()][q.status.ordinal()]++;
        if (q.status==QueryStatus.CONTACT) s.rawContact++;
        else if(q.status==QueryStatus.SEPARATED) s.rawSeparated++;
        else s.queryUnresolved++;
        if(o.status==IndependentIntervalOracle.OracleStatus.ORACLE_UNRESOLVED) {
            s.oracleInconclusive++;
            return;
        }
        if(q.status==QueryStatus.UNRESOLVED) {
            s.judgedUnresolved++;
            if(o.status==IndependentIntervalOracle.OracleStatus.CONTACT
                    && (q.tIntervalMin>o.toiLower+ContinuousCapsuleQuery.TIME_TOLERANCE
                    || q.tIntervalMax<o.toiUpper-ContinuousCapsuleQuery.TIME_TOLERANCE)) s.invalidUnresolved++;
            return;
        }
        if(o.status==IndependentIntervalOracle.OracleStatus.SEPARATED) {
            if(q.status==QueryStatus.CONTACT) s.falseContactTypeA++; else s.correctSeparated++;
            return;
        }
        if(q.status==QueryStatus.SEPARATED) { s.falseSeparated++; return; }
        double error=Math.max(0,Math.max(o.toiLower-q.toi,q.toi-o.toiUpper));
        s.maxToiError=Math.max(s.maxToiError,error);
        s.sumToiError+=error; s.toiErrorCount++;
        if (!Double.isFinite(q.toi) || q.toi<0 || q.toi>1 || error>ContinuousCapsuleQuery.TIME_TOLERANCE) {
            s.falseContactTypeB++;
            if(q.toi<o.toiLower) s.earlyContact++; else s.lateContact++;
        } else s.correctContact++;
    }

    static void query(CcdBenchmarkCorpus.CcdTestCase c,ContinuousCapsuleWorkspace w,ContinuousCapsuleResult r) {
        ContinuousCapsuleQuery.queryContinuous(c.s0x(),c.s0y(),c.s0z(),c.e0x(),c.e0y(),c.e0z(),
                c.s1x(),c.s1y(),c.s1z(),c.e1x(),c.e1y(),c.e1z(),c.radius(),
                c.a0x(),c.a0y(),c.a0z(),c.b0x(),c.b0y(),c.b0z(),c.c0x(),c.c0y(),c.c0z(),
                c.a1x(),c.a1y(),c.a1z(),c.b1x(),c.b1y(),c.b1z(),c.c1x(),c.c1y(),c.c1z(),w,r);
    }

    @Test
    void runMilestone1FullBaseline() throws Exception {
        var corpus=CcdBenchmarkCorpus.generateStandardCorpus();
        assertEquals(600,corpus.size());
        var oracle=new IndependentIntervalOracle();
        var numericalResult=new IndependentIntervalOracle.OracleResult();
        var ws=new ContinuousCapsuleWorkspace(); var q=new ContinuousCapsuleResult();
        ws.trackEvaluations=true;
        Map<String,GroupStats> groups=new LinkedHashMap<>();
        StringBuilder outcomes=new StringBuilder("group,case,query,oracle,reference,toi,oracle_lower,oracle_upper,distance_evaluations\n");
        for(var c:corpus) {
            var s=groups.computeIfAbsent(c.groupName(),GroupStats::new);
            var o=AnalyticalCcdReference.solve(c);
            boolean analytical=o!=null;
            if(analytical) s.analyticalCases++;
            else o=oracle.solve(c.s0x(),c.s0y(),c.s0z(),c.e0x(),c.e0y(),c.e0z(),
                    c.s1x(),c.s1y(),c.s1z(),c.e1x(),c.e1y(),c.e1z(),c.radius(),
                    c.a0x(),c.a0y(),c.a0z(),c.b0x(),c.b0y(),c.b0z(),c.c0x(),c.c0y(),c.c0z(),
                    c.a1x(),c.a1y(),c.a1z(),c.b1x(),c.b1y(),c.b1z(),c.c1x(),c.c1y(),c.c1z(),numericalResult);
            query(c,ws,q);
            if(q.status==QueryStatus.CONTACT) {
                assertTrue(Double.isFinite(q.toi) && q.toi>=0 && q.toi<=1,c.description());
                double distance=distanceAt(c,q.toi);
                assertTrue(Double.isFinite(distance)
                        && distance<=Math.max(1e-6,c.radius())+ContinuousCapsuleQuery.DISTANCE_TOLERANCE,
                        "Independent contact witness distance: "+c.description());
            } else if(q.status==QueryStatus.UNRESOLVED) {
                assertTrue(Double.isFinite(q.tIntervalMin) && Double.isFinite(q.tIntervalMax)
                        && q.tIntervalMin>=0 && q.tIntervalMax<=1 && q.tIntervalMin<=q.tIntervalMax,
                        "Unresolved interval must be finite, ordered and inside [0,1]: "+c.description());
            }
            s.evaluations.add(ws.distanceEvaluations);
            classify(s,q,o);
            outcomes.append(String.format(Locale.ROOT,"%s,%d,%s,%s,%s,%.17g,%.17g,%.17g,%d%n",
                    c.groupName(),c.caseId(),q.status,o.status,analytical?"exact-polynomial/support-plane":"double-interval-search",
                    q.toi,o.toiLower,o.toiUpper,ws.distanceEvaluations));
        }
        for(var s:groups.values()) {
            assertEquals(0,s.falseSeparated,"False SEPARATED: "+s.name);
            assertEquals(0,s.falseContactTypeA,"Ghost CONTACT: "+s.name);
            assertEquals(0,s.falseContactTypeB,"Early/late TOI: "+s.name);
            assertEquals(0,s.invalidUnresolved,"Unresolved interval excludes first contact: "+s.name);
            assertEquals(s.totalCases,s.rawContact+s.rawSeparated+s.queryUnresolved);
            if(s.name.equals(CcdBenchmarkCorpus.GROUP_MULTIPLE_WINDOWS)) assertEquals(100,s.analyticalCases);
        }

        // Performance is descriptive, not an environment-independent timing assertion.
        ws.trackEvaluations=false;
        double checksum=0;
        for(int i=0;i<50000;i++) { query(corpus.get(i%corpus.size()),ws,q); checksum+=q.toi; }
        consumed=checksum;
        long[] timings=new long[100000]; checksum=0;
        for(int i=0;i<timings.length;i++) {
            var c=corpus.get(i%corpus.size());
            long before=System.nanoTime(); query(c,ws,q); timings[i]=System.nanoTime()-before;
            checksum+=q.toi;
        }
        consumed=checksum;
        Arrays.sort(timings);
        long allocated=-1;
        var managementBean=ManagementFactory.getThreadMXBean();
        if(managementBean instanceof com.sun.management.ThreadMXBean bean && bean.isThreadAllocatedMemorySupported()) {
            if(!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
            long id=Thread.currentThread().threadId();
            long before=bean.getThreadAllocatedBytes(id);
            checksum=0;
            for(int i=0;i<20000;i++) { query(corpus.get(i%corpus.size()),ws,q); checksum+=q.toi; }
            long after=bean.getThreadAllocatedBytes(id);
            consumed=checksum;
            assertTrue(before>=0 && after>=before,"Allocation counter must be available and monotonic");
            allocated=after-before;
            assertEquals(0,allocated,"Steady-state query allocation");
        }
        writeReport(corpus,groups,timings,allocated,outcomes.toString());
    }

    private static void writeReport(List<CcdBenchmarkCorpus.CcdTestCase> corpus,Map<String,GroupStats> groups,
            long[] timings,long allocated,String outcomes) throws Exception {
        int totalUnresolved=0, inconclusive=0, analytical=0;
        StringBuilder report=new StringBuilder("# CCD Milestone 1 — corrected baseline\n\n");
        report.append("Generated: ").append(Instant.now()).append("\n\n");
        report.append("JVM: ").append(System.getProperty("java.vm.name")).append(" / ")
                .append(System.getProperty("java.runtime.version")).append(" / ").append(System.getProperty("java.vendor"))
                .append("; OS: ").append(System.getProperty("os.name")).append(" ").append(System.getProperty("os.version"))
                .append(" ").append(System.getProperty("os.arch")).append("; logical processors: ")
                .append(Runtime.getRuntime().availableProcessors()).append("\n\n");
        report.append("Corpus revision: 2; seed: `0x5EED_2026_1004`; cases: 600; SHA-256: `")
                .append(corpusHash(corpus)).append("`\n\n");
        report.append("Reference: exact BigDecimal polynomial signs / support plane for supported families; independent double-precision interval search otherwise. The latter is not a formal outward-rounded interval arithmetic proof. Oracle unknowns are excluded from correctness judgments, never from raw query counts.\n\n");
        report.append("Contract: time tolerance = 1e-7 normalized time; effective radius = max(1e-6, radius). TOI error is distance to the reference bracket; both early and late results are checked. Every CONTACT also checks independent feature distance at its reported TOI against effective radius + 1e-6 distance tolerance; every U interval must be finite, ordered and inside [0,1]. These witness checks run even when earliest-TOI reference is unknown.\n\n");
        report.append("| Group | Cases | Raw C | Raw S | Raw U | U % | Oracle unknown | Exact references | Correct C/S | False S | Ghost C | Early/late C | Invalid U |\n")
                .append("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        for(var s:groups.values()) {
            totalUnresolved+=s.queryUnresolved; inconclusive+=s.oracleInconclusive; analytical+=s.analyticalCases;
            report.append(String.format(Locale.ROOT,"| %s | %d | %d | %d | %d | %.2f | %d | %d | %d/%d | %d | %d | %d/%d | %d |%n",
                    s.name,s.totalCases,s.rawContact,s.rawSeparated,s.queryUnresolved,100.0*s.queryUnresolved/s.totalCases,
                    s.oracleInconclusive,s.analyticalCases,s.correctContact,s.correctSeparated,s.falseSeparated,
                    s.falseContactTypeA,s.earlyContact,s.lateContact,s.invalidUnresolved));
        }
        report.append(String.format(Locale.ROOT,"%nRaw query UNRESOLVED: **%d/600 (%.2f%%)**. Oracle unknown: **%d/600**. Judged cases: **%d/600**; exact-reference cases: **%d/600**. Zero observed errors on judged cases is not a universal correctness proof.%n%n",
                totalUnresolved,100.0*totalUnresolved/600,inconclusive,600-inconclusive,analytical));
        report.append("## Query × oracle status\n\n| Group | Oracle | Query CONTACT | Query SEPARATED | Query UNRESOLVED |\n|---|---|---:|---:|---:|\n");
        for(var s:groups.values()) for(var o:IndependentIntervalOracle.OracleStatus.values()) {
            int[] row=s.matrix[o.ordinal()];
            report.append(String.format(Locale.ROOT,"| %s | %s | %d | %d | %d |%n",s.name,o,
                    row[QueryStatus.CONTACT.ordinal()],row[QueryStatus.SEPARATED.ordinal()],row[QueryStatus.UNRESOLVED.ordinal()]));
        }
        report.append("\n## Distance evaluations and TOI error\n\n| Group | Min calls | Avg calls | p99 calls | Max calls | TOI samples | Mean bracket error | Max bracket error |\n|---|---:|---:|---:|---:|---:|---:|---:|\n");
        for(var s:groups.values()) {
            var sorted=new ArrayList<>(s.evaluations); Collections.sort(sorted);
            double average=sorted.stream().mapToInt(Integer::intValue).average().orElse(0);
            report.append(String.format(Locale.ROOT,"| %s | %d | %.2f | %d | %d | %d | %s | %s |%n",s.name,
                    sorted.getFirst(),average,sorted.get((int)Math.ceil(.99*sorted.size())-1),sorted.getLast(),s.toiErrorCount,
                    s.toiErrorCount==0?"n/a":String.format(Locale.ROOT,"%.12g",s.sumToiError/s.toiErrorCount),
                    s.toiErrorCount==0?"n/a":String.format(Locale.ROOT,"%.12g",s.maxToiError)));
        }
        double avg=Arrays.stream(timings).average().orElse(0);
        report.append(String.format(Locale.ROOT,"%n## Timing and allocation%n%n50,000 warm-up queries; 100,000 timed queries in cyclic corpus order; instrumentation flag disabled. nanoTime per query includes timer overhead/quantization; one JVM run, no hardware-independent timing gate.%n%nAvg: %.2f ns; p50: %d ns; p90: %d ns; p99: %d ns; min/max: %d/%d ns.%n%nThread allocation over 20,000 steady-state queries: %s. This does not measure other threads or global GC activity.%n%n",
                avg,timings[49999],timings[89999],timings[98999],timings[0],timings[timings.length-1],
                allocated<0?"unavailable":allocated+" bytes"));
        report.append("Acceptance: compare identical corpus hashes and budgets; improve raw U rate without false separated/ghost/early/late contact or invalid U intervals on judged cases; retain or improve oracle coverage. Compare repeated performance measurements on the same host. Do not interpret instrumentation disabled as proof that the JIT removed all counter overhead.\n");
        Path dir=Path.of("build/v2-review"); Files.createDirectories(dir);
        Files.writeString(dir.resolve("CCD-PHASE1-BASELINE-REPORT.md"),report,StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("CCD-PHASE1-BASELINE-OUTCOMES.csv"),outcomes,StandardCharsets.UTF_8);
        System.out.printf(Locale.ROOT,"CCD baseline: raw U=%d/600 (%.2f%%), oracle unknown=%d, exact references=%d, allocation=%d%n",totalUnresolved,100.0*totalUnresolved/600,inconclusive,analytical,allocated);
    }

    private static String corpusHash(List<CcdBenchmarkCorpus.CcdTestCase> corpus) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        for(var c:corpus) {
            digest.update((c.groupName()+":"+c.caseId()+":").getBytes(StandardCharsets.UTF_8));
            double[] values={c.s0x(),c.s0y(),c.s0z(),c.e0x(),c.e0y(),c.e0z(),c.s1x(),c.s1y(),c.s1z(),c.e1x(),c.e1y(),c.e1z(),c.radius(),
                    c.a0x(),c.a0y(),c.a0z(),c.b0x(),c.b0y(),c.b0z(),c.c0x(),c.c0y(),c.c0z(),c.a1x(),c.a1y(),c.a1z(),c.b1x(),c.b1y(),c.b1z(),c.c1x(),c.c1y(),c.c1z()};
            for(double v:values) digest.update((Double.toHexString(v)+";").getBytes(StandardCharsets.UTF_8));
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static double distanceAt(CcdBenchmarkCorpus.CcdTestCase c,double t) {
        return IndependentIntervalOracle.computeExactDistanceAtTime(t,
                c.s0x(),c.s0y(),c.s0z(),c.e0x(),c.e0y(),c.e0z(),
                c.s1x()-c.s0x(),c.s1y()-c.s0y(),c.s1z()-c.s0z(),
                c.e1x()-c.e0x(),c.e1y()-c.e0y(),c.e1z()-c.e0z(),
                c.a0x(),c.a0y(),c.a0z(),c.b0x(),c.b0y(),c.b0z(),c.c0x(),c.c0y(),c.c0z(),
                c.a1x()-c.a0x(),c.a1y()-c.a0y(),c.a1z()-c.a0z(),
                c.b1x()-c.b0x(),c.b1y()-c.b0y(),c.b1z()-c.b0z(),
                c.c1x()-c.c0x(),c.c1y()-c.c0y(),c.c1z()-c.c0z());
    }
}
