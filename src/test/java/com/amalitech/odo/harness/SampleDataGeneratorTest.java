package com.amalitech.odo.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SampleDataGeneratorTest {

    private static final Path COMMITTED = Path.of("data");

    @TempDir
    Path dir;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    private void generate(Path into) throws Exception {
        new SampleDataGenerator(into, new PrintStream(out, true, StandardCharsets.UTF_8)).generate();
    }

    private static List<String> names(Path folder) throws Exception {
        try (Stream<Path> s = Files.list(folder)) {
            return s.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    /** Line endings aside (Git may check data/ out with CRLF), the output is the committed sample data. */
    private static String normalised(Path f) throws Exception {
        return Files.readString(f).replace("\r\n", "\n");
    }

    @Test
    void reproducesTheCommittedSampleDataExactly() throws Exception {
        Path fresh = dir.resolve("new").resolve("data");          // folders are created as needed
        generate(fresh);

        List<String> files = names(fresh);
        assertEquals(names(COMMITTED), files);
        assertEquals(SampleDataGenerator.FILES + 1, files.size());
        for (String name : files) {
            assertEquals(normalised(COMMITTED.resolve(name)), normalised(fresh.resolve(name)), name);
        }
        assertEquals("Generated 150 files. Expected: grand total 31961066, pool fares 2916834, "
                + "662 pool settlement notes." + System.lineSeparator(), out.toString(StandardCharsets.UTF_8));
    }

    @Test
    void replacesOldLogsButLeavesOtherFilesAlone() throws Exception {
        Files.writeString(dir.resolve("trips_999_h99.log"), "old");
        Files.writeString(dir.resolve("README.txt"), "keep me");

        generate(dir);

        assertFalse(Files.exists(dir.resolve("trips_999_h99.log")));
        assertEquals("keep me", Files.readString(dir.resolve("README.txt")));
        assertTrue(Files.exists(dir.resolve("trips_150_h20.log")));
        assertEquals(60, Files.readAllLines(dir.resolve("trips_150_h20.log")).size());
        assertEquals(60, SampleDataGenerator.RECORDS_PER_FILE);
    }
}
