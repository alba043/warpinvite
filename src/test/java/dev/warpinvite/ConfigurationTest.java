package dev.warpinvite;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigurationTest {
    @TempDir Path directory;

    @Test
    void invalidMessagesKeepBothOldFilesActive() throws Exception {
        var config = defaults();
        var original = config.current();
        var settings = directory.resolve("config.yml");
        Files.writeString(settings, Files.readString(settings).replace("expiry-seconds: 45", "expiry-seconds: 60"));
        var messages = directory.resolve("messages.yml");
        Files.writeString(messages, Files.readString(messages).replace("Teleport complete.</green>", "Teleport complete."));
        var failure = assertThrows(YamlFile.Problem.class, config::reload);
        assertEquals("messages.yml", failure.file());
        assertEquals("teleport-complete", failure.key());
        assertSame(original, config.current());
        assertEquals(45, config.current().settings().expirySeconds());

        copyDefault("messages.yml");
        config.reload();
        assertNotSame(original, config.current());
        assertEquals(60, config.current().settings().expirySeconds());
    }

    @Test
    void reportsExactInvalidConfigKeyAndKeepsSettings() throws Exception {
        var config = defaults();
        var original = config.current();
        var settings = directory.resolve("config.yml");
        Files.writeString(settings, Files.readString(settings).replace("head-slot: 13", "head-slot: 99"));
        var failure = assertThrows(YamlFile.Problem.class, config::reload);
        assertEquals("config.yml", failure.file());
        assertEquals("gui.head-slot", failure.key());
        assertSame(original, config.current());
    }

    @Test
    void playerNamesAreInsertedAsLiteralText() throws Exception {
        var messages = defaults().current().messages();
        var component = messages.render("sent", Placeholder.unparsed("player", "<red>Alice</red>"));
        assertEquals("Request sent to <red>Alice</red>.", PlainTextComponentSerializer.plainText().serialize(component));
    }

    @Test
    void replyButtonsCarryTheirIndividualRequestCommand() throws Exception {
        var id = UUID.randomUUID();
        var actions = defaults().current().messages().requestActions(id);
        var serialized = GsonComponentSerializer.gson().serialize(actions);
        assertTrue(serialized.contains("/warpinvite:tpaccept #" + id));
        assertTrue(serialized.contains("/warpinvite:tpdeny #" + id));
    }

    private Configuration defaults() throws Exception {
        copyDefault("config.yml");
        copyDefault("messages.yml");
        var config = new Configuration(directory, material -> true);
        config.reload();
        return config;
    }

    private void copyDefault(String name) throws IOException {
        try (var input = Objects.requireNonNull(getClass().getResourceAsStream("/" + name))) {
            Files.copy(input, directory.resolve(name), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
