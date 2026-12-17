package dev.warpinvite;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

final class Messages {
    private static final MiniMessage MINI = MiniMessage.builder().strict(true).build();
    private static final List<String> PLAIN = List.of(
            "prefix", "no-permission", "players-only", "usage-tpa", "usage-tpahere", "usage-tpaccept",
            "usage-tpdeny", "usage-tpacancel", "usage-tpatoggle", "help", "help-reload", "reload-ok",
            "reload-cancelled", "unavailable", "self", "not-accepting", "pending-outgoing", "incoming-full",
            "world-restricted", "accept-button", "deny-button", "no-request", "no-outgoing",
            "cancelled-outgoing", "toggle-on", "toggle-off", "toggle-failed", "busy", "moved",
            "damage", "disconnected", "died", "changed-world", "warmup-cancelled", "unsafe",
            "teleport-failed", "teleport-complete", "gui.tpa-title", "gui.tpahere-title", "gui.tpa-send",
            "gui.tpahere-send", "gui.cancel");
    private static final List<String> PLAYER = List.of(
            "sent", "incoming-tpa", "incoming-tpahere", "expired", "expired-incoming", "denied",
            "denied-by", "cancelled-by", "toggle-cancelled", "accepted", "gui.head");
    private static final Map<String, List<String>> PLACEHOLDERS = Map.of(
            "version", List.of("version"),
            "reload-failed", List.of("file", "key", "error"),
            "cooldown", List.of("seconds"),
            "countdown", List.of("seconds"),
            "ambiguous", List.of("players"),
            "request-actions", List.of("accept", "deny"));
    private static final List<String> LORE = List.of("gui.send-lore", "gui.head-lore", "gui.cancel-lore");

    private final Map<String, String> text;
    private final Map<String, List<String>> lore;
    private final Component prefix;

    private Messages(Map<String, String> text, Map<String, List<String>> lore) {
        this.text = Map.copyOf(text);
        this.lore = Map.copyOf(lore);
        this.prefix = render("prefix");
    }

    static Messages load(Path file) throws YamlFile.Problem {
        var yaml = new YamlFile(file);
        var text = new HashMap<String, String>();
        for (var key : PLAIN) {
            text.put(key, validate(yaml, key, yaml.string(key), List.of()));
        }
        for (var key : PLAYER) {
            text.put(key, validate(yaml, key, yaml.string(key), List.of("player")));
        }
        for (var entry : PLACEHOLDERS.entrySet()) {
            var key = entry.getKey();
            text.put(key, validate(yaml, key, yaml.string(key), entry.getValue()));
        }
        var lore = new HashMap<String, List<String>>();
        for (var key : LORE) {
            var lines = yaml.strings(key);
            for (int i = 0; i < lines.size(); i++) {
                validate(yaml, key + "[" + i + "]", lines.get(i), List.of("player"));
            }
            lore.put(key, lines);
        }
        yaml.rejectUnknownKeys();
        return new Messages(text, lore);
    }

    private static String validate(YamlFile yaml, String key, String input, List<String> placeholders)
            throws YamlFile.Problem {
        try {
            MINI.deserialize(input, placeholders.stream()
                    .map(name -> Placeholder.unparsed(name, "example"))
                    .toArray(TagResolver[]::new));
        } catch (ParsingException | IllegalArgumentException ex) {
            throw yaml.problem(key, ex.getMessage());
        }
        return input;
    }

    Component render(String key, TagResolver... placeholders) {
        return MINI.deserialize(text.get(key), placeholders);
    }

    Component message(String key, TagResolver... placeholders) {
        return Component.join(JoinConfiguration.noSeparators(), prefix, render(key, placeholders));
    }

    Component requestActions(UUID requestId) {
        return message("request-actions",
                Placeholder.component("accept", requestButton("accept", requestId)),
                Placeholder.component("deny", requestButton("deny", requestId)));
    }

    private Component requestButton(String action, UUID requestId) {
        // MiniMessage uses the server's click event implementation on both Adventure 4 and 5.
        var template = "<click:run_command:'/warpinvite:tp" + action + " #" + requestId + "'><label></click>";
        return MINI.deserialize(template, Placeholder.component("label", render(action + "-button")));
    }

    List<Component> lore(String key, TagResolver... placeholders) {
        return lore.get(key).stream().map(line -> MINI.deserialize(line, placeholders)).toList();
    }
}
