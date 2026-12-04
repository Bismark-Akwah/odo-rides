import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

// Throwaway probe: drives the ORIGINAL BatchTally (unmodified) and inspects its HashMap
// after each run, looking only at runs where NO worker crashed, so any loss is from the
// map itself, not from an abandoned file.
public class HashMapProbe {
    public static void main(String[] a) throws Exception {
        int runs = Integer.parseInt(a[0]), threads = Integer.parseInt(a[1]);
        BatchTally ref = new BatchTally();
        ref.tally(1);                                   // single thread = correct reference
        Map<String, Long> expected = new TreeMap<>(ref.totals);
        System.out.println("reference per-driver totals (1 thread): " + expected);

        AtomicInteger crashes = new AtomicInteger();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> crashes.incrementAndGet());
        int clean = 0, cleanWrong = 0, clobbered = 0, sizeMismatch = 0, shown = 0;
        for (int i = 0; i < runs; i++) {
            int before = crashes.get();
            BatchTally job = new BatchTally();
            job.tally(threads);
            if (crashes.get() != before) continue;      // skip runs where a worker died
            clean++;
            int iterated = 0;
            for (Map.Entry<String, Long> e : job.totals.entrySet()) iterated++;
            boolean bad = !job.totals.equals(expected);
            if (bad) cleanWrong++;
            if (iterated != job.totals.size() || job.totals.size() != expected.size()) { if (sizeMismatch++ < 4) { List<String> ks = new ArrayList<>(); for (String k : job.totals.keySet()) ks.add(k); Collections.sort(ks); System.out.println("run " + i + " (no crash): size()=" + job.totals.size() + ", iterated=" + iterated + ", keys=" + ks); } }
            List<String> nearZero = new ArrayList<>();
            for (var e : expected.entrySet()) {
                long got = job.totals.getOrDefault(e.getKey(), 0L);
                if (got < e.getValue() / 2) nearZero.add(e.getKey() + "=" + got + " (exp " + e.getValue() + ")");
            }
            if (!nearZero.isEmpty()) {
                clobbered++;
                if (shown++ < 5) System.out.println("run " + i + " (no crash): size()=" + job.totals.size()
                        + ", entries iterated=" + iterated + ", drivers below half: " + nearZero);
            }
        }
        System.out.println("--- " + runs + " runs x " + threads + " threads; crash-free runs: " + clean
                + "; crash-free but wrong: " + cleanWrong
                + "; crash-free with a driver below half its earnings: " + clobbered
                + "; size()/entry-count anomalies: " + sizeMismatch);
    }
}
