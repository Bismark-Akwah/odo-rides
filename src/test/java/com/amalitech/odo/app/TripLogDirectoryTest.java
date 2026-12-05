package com.amalitech.odo.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TripLogDirectoryTest {

    @TempDir
    Path dir;

    @Test
    void listsOnlyTheLogFilesSortedByName() throws Exception {
        Files.writeString(dir.resolve("trips_002.log"), "");
        Files.writeString(dir.resolve("trips_001.log"), "");
        Files.writeString(dir.resolve("EXPECTED.txt"), "");
        Files.writeString(dir.resolve("notes.log.bak"), "");
        TripLogDirectory logs = new TripLogDirectory(dir);

        assertEquals(List.of(dir.resolve("trips_001.log"), dir.resolve("trips_002.log")), logs.list());
        assertEquals(dir, logs.path());
    }

    @Test
    void sortsByNameWhateverOrderTheFileSystemListsIn() {
        Path a = dir.resolve("trips_001.log"), b = dir.resolve("trips_002.log"), c = dir.resolve("trips_010.log");
        assertEquals(List.of(a, b, c), TripLogDirectory.inNameOrder(List.of(c, a, b)));
    }

    @Test
    void listingAMissingFolderFails() {
        assertThrows(NoSuchFileException.class, () -> new TripLogDirectory(dir.resolve("missing")).list());
    }

    @Test
    void opensALogAndCountsReadersOpenedAndClosed() throws Exception {
        Path f = Files.writeString(dir.resolve("a.log"), "DRIVER_01,T1,STANDARD,1000\n");
        TripLogDirectory logs = new TripLogDirectory(dir);

        BufferedReader reader = logs.open(f);
        assertEquals(1, logs.readersOpened());
        assertEquals(0, logs.readersClosed());
        assertEquals("DRIVER_01,T1,STANDARD,1000", reader.readLine());

        reader.close();
        assertEquals(1, logs.readersClosed());
        assertThrows(IOException.class, reader::read, "closing the counted reader really closes the file");

        logs.resetReaderCounts();
        assertEquals(0, logs.readersOpened());
        assertEquals(0, logs.readersClosed());
    }

    /** As in the original program, an attempt is counted even if the file cannot be opened. */
    @Test
    void aFailedOpenIsCountedAsAnAttempt() {
        TripLogDirectory logs = new TripLogDirectory(dir);
        assertThrows(FileNotFoundException.class, () -> logs.open(dir.resolve("gone.log")));
        assertEquals(1, logs.readersOpened());
        assertEquals(0, logs.readersClosed());
    }
}
