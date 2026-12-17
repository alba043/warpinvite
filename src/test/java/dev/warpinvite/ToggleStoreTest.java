package dev.warpinvite;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ToggleStoreTest {
    @TempDir Path directory;

    @Test
    void persistsBothToggleStatesForTheSameUuid() throws Exception {
        var file = directory.resolve("blocked-players.txt");
        var id = UUID.randomUUID();
        assertTrue(new ToggleStore(file).toggle(id));
        var reopened = new ToggleStore(file);
        assertTrue(reopened.blocked(id));
        assertFalse(reopened.toggle(id));
        assertFalse(new ToggleStore(file).blocked(id));
    }
}
