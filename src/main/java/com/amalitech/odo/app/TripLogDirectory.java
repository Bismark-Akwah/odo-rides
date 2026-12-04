package com.amalitech.odo.app;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The folder that holds one day's trip logs ({@code *.log}). Lists the logs in name order and
 * opens them, counting every reader opened and closed so the stress harness can show that none
 * leak. The counters are atomic because readers are opened and closed on worker threads.
 */
public final class TripLogDirectory {

    private final Path dir;
    private final AtomicInteger readersOpened = new AtomicInteger();
    private final AtomicInteger readersClosed = new AtomicInteger();

    public TripLogDirectory(Path dir) {
        this.dir = Objects.requireNonNull(dir, "dir");
    }

    public Path path() {
        return dir;
    }

    /** The day's logs, sorted by name, so files are always merged in the same order. */
    public List<Path> list() throws IOException {
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.log")) {
            for (Path p : ds) out.add(p);
        }
        out.sort(Comparator.naturalOrder());
        return out;
    }

    /** Opens one log. The caller must close the reader; closing it is counted. */
    public BufferedReader open(Path f) throws IOException {
        readersOpened.incrementAndGet();
        return new BufferedReader(new FileReader(f.toFile())) {
            @Override public void close() throws IOException {
                readersClosed.incrementAndGet();
                super.close();
            }
        };
    }

    public int readersOpened() {
        return readersOpened.get();
    }

    public int readersClosed() {
        return readersClosed.get();
    }

    public void resetReaderCounts() {
        readersOpened.set(0);
        readersClosed.set(0);
    }
}
