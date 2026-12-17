package dev.warpinvite;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class WarpInvite extends JavaPlugin implements Listener {
    private static final String USE = "warpinvite.use";
    private static final String RELOAD = "warpinvite.admin.reload";
    private static final List<String> COMMANDS = List.of(
            "tpa", "tpahere", "tpaccept", "tpdeny", "tpacancel", "tpatoggle", "warpinvite");

    private final Requests requests = new Requests();
    private final Map<UUID, Long> lastSend = new HashMap<>();
    private final Map<UUID, Warmup> warmups = new HashMap<>();
    private final long startedAt = System.nanoTime();
    private Configuration configuration;
    private ToggleStore toggles;

    private static final class Warmup {
        final Requests.Request request;
        final Position start;
        final long deadline;
        int shownSeconds = -1;

        Warmup(Requests.Request request, Position start, long deadline) {
            this.request = request;
            this.start = start;
            this.deadline = deadline;
        }
    }

    @Override
    public void onEnable() {
        var directory = getDataFolder().toPath();
        try {
            saveDefaultConfig();
            if (!directory.resolve("messages.yml").toFile().exists()) {
                saveResource("messages.yml", false);
            }
            configuration = new Configuration(directory);
            configuration.reload();
            toggles = new ToggleStore(directory.resolve("blocked-players.txt"));
        } catch (YamlFile.Problem ex) {
            getLogger().severe(ex.file() + " at " + ex.key() + ": " + ex.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        } catch (IOException | RuntimeException ex) {
            getLogger().log(Level.SEVERE, "Could not load WarpInvite data", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        for (var name : COMMANDS) {
            var command = Objects.requireNonNull(getCommand(name));
            command.setExecutor(this);
            command.setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 1, 1);
    }

    @Override
    public void onDisable() {
        getServer().getScheduler().cancelTasks(this);
        requests.drain();
        warmups.clear();
        lastSend.clear();
        closeMenus();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        var name = command.getName();
        if (name.equals("warpinvite")) {
            admin(sender, args);
            return true;
        }
        if (!(sender instanceof Player player)) {
            tell(sender, "players-only");
            return true;
        }
        if (!player.hasPermission(USE)) {
            tell(player, "no-permission");
            return true;
        }
        int min = name.equals("tpa") || name.equals("tpahere") ? 1 : 0;
        int max = name.equals("tpacancel") || name.equals("tpatoggle") ? 0 : 1;
        if (args.length < min || args.length > max) {
            tell(player, "usage-" + name);
            return true;
        }
        long now = now();
        expire(now);
        switch (name) {
            case "tpa" -> begin(player, Bukkit.getPlayerExact(args[0]), Requests.Direction.TPA, now);
            case "tpahere" -> begin(player, Bukkit.getPlayerExact(args[0]), Requests.Direction.TPAHERE, now);
            case "tpaccept", "tpdeny" -> reply(player, args.length == 0 ? null : args[0], name.equals("tpaccept"), now);
            case "tpacancel" -> cancel(player);
            case "tpatoggle" -> toggle(player);
            default -> throw new IllegalStateException("Unexpected command " + name);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) {
            return List.of();
        }
        var name = command.getName();
        var prefix = args[0].toLowerCase(Locale.ROOT);
        if (name.equals("warpinvite")) {
            var options = new ArrayList<>(List.of("help", "version"));
            if (canReload(sender)) {
                options.add("reload");
            }
            return options.stream().filter(option -> option.startsWith(prefix)).toList();
        }
        if (!(sender instanceof Player player) || !player.hasPermission(USE)) {
            return List.of();
        }
        if (name.equals("tpaccept") || name.equals("tpdeny")) {
            return incoming(player, null, now()).stream().map(Requests.Request::senderName)
                    .filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix)).sorted().toList();
        }
        if (!name.equals("tpa") && !name.equals("tpahere")) {
            return List.of();
        }
        return Bukkit.getOnlinePlayers().stream()
                .filter(target -> !target.getUniqueId().equals(player.getUniqueId()) && visible(player, target))
                .map(Player::getName).filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix))
                .sorted().toList();
    }

    private void admin(CommandSender sender, String[] args) {
        var action = args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "help";
        switch (action) {
            case "version" -> tell(sender, "version", Placeholder.unparsed("version", getPluginMeta().getVersion()));
            case "reload" -> {
                if (!canReload(sender)) {
                    tell(sender, "no-permission");
                    return;
                }
                try {
                    configuration.reload();
                } catch (YamlFile.Problem ex) {
                    tell(sender, "reload-failed", Placeholder.unparsed("file", ex.file()),
                            Placeholder.unparsed("key", ex.key()), Placeholder.unparsed("error", ex.getMessage()));
                    return;
                }
                var affected = new HashSet<UUID>();
                for (var request : requests.drain()) {
                    affected.add(request.sender());
                    affected.add(request.recipient());
                }
                for (var warmup : warmups.values()) {
                    affected.add(warmup.request.sender());
                    affected.add(warmup.request.recipient());
                    clearBar(warmup.request.mover());
                }
                warmups.clear();
                closeMenus();
                affected.forEach(id -> tell(Bukkit.getPlayer(id), "reload-cancelled"));
                tell(sender, "reload-ok");
            }
            default -> {
                tell(sender, "help");
                if (canReload(sender)) {
                    tell(sender, "help-reload");
                }
            }
        }
    }

    private boolean canReload(CommandSender sender) {
        return sender instanceof org.bukkit.command.ConsoleCommandSender || sender.hasPermission(RELOAD);
    }

    private void begin(Player sender, Player target, Requests.Direction direction, long now) {
        if (!canSend(sender, target, now)) {
            return;
        }
        if (settings().menu().enabled()) {
            sender.openInventory(new ConfirmationMenu(sender, target, direction, configuration.current()).getInventory());
        } else {
            send(sender, target, direction, now);
        }
    }

    private boolean canSend(Player sender, Player target, long now) {
        if (!sender.hasPermission(USE)) {
            return reject(sender, "no-permission");
        }
        if (!visible(sender, target)) {
            return reject(sender, "unavailable");
        }
        var senderId = sender.getUniqueId();
        var recipient = target.getUniqueId();
        if (senderId.equals(recipient)) {
            return reject(sender, "self");
        }
        if (!target.hasPermission(USE) || toggles.blocked(recipient)) {
            return reject(sender, "not-accepting");
        }
        if (requests.outgoing(senderId) != null) {
            return reject(sender, "pending-outgoing");
        }
        var last = lastSend.get(senderId);
        long cooldown = settings().cooldownSeconds() * 1000L;
        if (last != null && now - last < cooldown) {
            return reject(sender, "cooldown", seconds(cooldown - (now - last)));
        }
        int limit = settings().incomingLimit();
        if (limit > 0 && requests.incoming(recipient).size() >= limit) {
            return reject(sender, "incoming-full");
        }
        return worldsAllowed(sender, target) || reject(sender, "world-restricted");
    }

    private void send(Player sender, Player target, Requests.Direction direction, long now) {
        var request = requests.create(sender.getUniqueId(), sender.getName(), target.getUniqueId(), target.getName(),
                direction, now, settings().expirySeconds() * 1000L);
        lastSend.put(request.sender(), now);
        tell(sender, "sent", playerName(target.getName()));
        tell(target, direction == Requests.Direction.TPA ? "incoming-tpa" : "incoming-tpahere", playerName(sender.getName()));
        var messages = messages();
        var accept = messages.render("accept-button").clickEvent(ClickEvent.runCommand("/warpinvite:tpaccept #" + request.id()));
        var deny = messages.render("deny-button").clickEvent(ClickEvent.runCommand("/warpinvite:tpdeny #" + request.id()));
        tell(target, "request-actions", Placeholder.component("accept", accept), Placeholder.component("deny", deny));
    }

    private List<Requests.Request> incoming(Player player, String name, long now) {
        return requests.matching(player.getUniqueId(), name, now).stream()
                .filter(request -> visible(player, Bukkit.getPlayer(request.sender()))).toList();
    }

    private void reply(Player recipient, String argument, boolean accept, long now) {
        var matches = incoming(recipient, argument, now);
        if (matches.size() > 1) {
            var names = matches.stream().map(Requests.Request::senderName).sorted().toList();
            tell(recipient, "ambiguous", Placeholder.unparsed("players", String.join(", ", names)));
            return;
        }
        if (matches.isEmpty()) {
            tell(recipient, "no-request");
            return;
        }
        var request = matches.getFirst();
        if (!requests.consume(request)) {
            tell(recipient, "no-request");
            return;
        }
        var sender = Bukkit.getPlayer(request.sender());
        if (!accept) {
            tell(recipient, "denied", playerName(request.senderName()));
            tell(sender, "denied-by", playerName(recipient.getName()));
            return;
        }
        if (!eligible(sender, recipient)) {
            notifyBoth(request, "unavailable");
            return;
        }
        if (!worldsAllowed(sender, recipient)) {
            notifyBoth(request, "world-restricted");
            return;
        }
        if (warmups.containsKey(request.mover())) {
            notifyBoth(request, "busy");
            return;
        }
        var mover = Bukkit.getPlayer(request.mover());
        int seconds = settings().warmupSeconds();
        var warmup = new Warmup(request, position(mover.getLocation()), now + seconds * 1000L);
        if (seconds == 0) {
            finish(warmup);
            return;
        }
        warmups.put(request.mover(), warmup);
        tell(sender, "accepted", playerName(recipient.getName()));
        countdown(warmup, now);
    }

    private void cancel(Player sender) {
        var id = sender.getUniqueId();
        var pending = requests.outgoing(id);
        var accepted = warmups.values().stream().filter(warmup -> warmup.request.sender().equals(id)).toList();
        if (pending == null && accepted.isEmpty()) {
            tell(sender, "no-outgoing");
            return;
        }
        if (pending != null && requests.consume(pending)) {
            tell(sender, "cancelled-outgoing");
            tell(Bukkit.getPlayer(pending.recipient()), "cancelled-by", playerName(sender.getName()));
        }
        accepted.forEach(warmup -> stop(warmup, "warmup-cancelled"));
    }

    private void toggle(Player player) {
        var id = player.getUniqueId();
        try {
            boolean blocked = toggles.toggle(id);
            if (blocked) {
                for (var request : requests.incoming(id)) {
                    requests.consume(request);
                    tell(Bukkit.getPlayer(request.sender()), "toggle-cancelled", playerName(player.getName()));
                }
            }
            tell(player, blocked ? "toggle-off" : "toggle-on");
        } catch (IOException ex) {
            getLogger().log(Level.WARNING, "Could not save player toggles", ex);
            tell(player, "toggle-failed");
        }
    }

    private void tick() {
        long now = now();
        expire(now);
        for (var warmup : List.copyOf(warmups.values())) {
            if (now >= warmup.deadline) {
                if (warmups.remove(warmup.request.mover(), warmup)) {
                    finish(warmup);
                }
            } else {
                countdown(warmup, now);
            }
        }
    }

    private void expire(long now) {
        for (var request : requests.expire(now)) {
            tell(Bukkit.getPlayer(request.sender()), "expired", playerName(request.recipientName()));
            tell(Bukkit.getPlayer(request.recipient()), "expired-incoming", playerName(request.senderName()));
        }
    }

    private void countdown(Warmup warmup, long now) {
        long remaining = warmup.deadline - now;
        int seconds = (int) ((remaining + 999) / 1000);
        if (seconds != warmup.shownSeconds) {
            warmup.shownSeconds = seconds;
            var mover = Bukkit.getPlayer(warmup.request.mover());
            if (mover != null) {
                mover.sendActionBar(messages().message("countdown", seconds(remaining)));
            }
        }
    }

    private void finish(Warmup warmup) {
        var request = warmup.request;
        clearBar(request.mover());
        var mover = Bukkit.getPlayer(request.mover());
        var anchor = Bukkit.getPlayer(request.anchor());
        if (!eligible(mover, anchor)) {
            notifyBoth(request, "unavailable");
            return;
        }
        if (hasMoved(warmup, mover.getLocation())) {
            notifyBoth(request, "moved");
            return;
        }
        if (!worldsAllowed(mover, anchor)) {
            notifyBoth(request, "world-restricted");
            return;
        }
        var destination = anchor.getLocation();
        if (settings().safetyChecks() && !DestinationSafety.safe(mover, destination)) {
            notifyBoth(request, "unsafe");
            return;
        }
        boolean teleported;
        try {
            teleported = mover.teleport(destination, PlayerTeleportEvent.TeleportCause.PLUGIN);
        } catch (RuntimeException ex) {
            getLogger().log(Level.WARNING, "Teleport failed for request " + request.id(), ex);
            teleported = false;
        }
        notifyBoth(request, teleported ? "teleport-complete" : "teleport-failed");
    }

    private void stop(Warmup warmup, String cause) {
        if (warmups.remove(warmup.request.mover(), warmup)) {
            clearBar(warmup.request.mover());
            notifyBoth(warmup.request, cause);
        }
    }

    private void stopInvolving(Player player, String cause) {
        var id = player.getUniqueId();
        warmups.values().stream().filter(warmup -> warmup.request.involves(id)).toList()
                .forEach(warmup -> stop(warmup, cause));
    }

    private boolean hasMoved(Warmup warmup, Location destination) {
        return warmup.start.movedTo(position(destination), settings().tolerance());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        checkMovement(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        checkMovement(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent event) {
        checkMovement(event);
    }

    private void checkMovement(PlayerMoveEvent event) {
        var warmup = warmups.get(event.getPlayer().getUniqueId());
        var destination = event.getTo();
        if (warmup != null && destination != null && hasMoved(warmup, destination)) {
            stop(warmup, warmup.start.world().equals(destination.getWorld().getUID()) ? "moved" : "changed-world");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        var player = event.getPlayer();
        for (var request : requests.involving(player.getUniqueId())) {
            if (requests.consume(request)) {
                var other = request.sender().equals(player.getUniqueId()) ? request.recipient() : request.sender();
                tell(Bukkit.getPlayer(other), "disconnected");
            }
        }
        stopInvolving(player, "disconnected");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        stopInvolving(event.getEntity(), "died");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        stopInvolving(event.getPlayer(), "changed-world");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && settings().cancelOnDamage() && event.getFinalDamage() > 0) {
            var warmup = warmups.get(player.getUniqueId());
            if (warmup != null) {
                stop(warmup, "damage");
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof ConfirmationMenu menu)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !player.getUniqueId().equals(menu.owner)
                || event.getClick() != ClickType.LEFT || menu.handled) {
            return;
        }
        int slot = event.getRawSlot();
        if (slot != menu.sendSlot && slot != menu.cancelSlot) {
            return;
        }
        menu.handled = true;
        getServer().getScheduler().runTask(this, () -> {
            if (!player.isOnline() || player.getOpenInventory().getTopInventory().getHolder(false) != menu) {
                return;
            }
            var snapshot = configuration.current();
            player.closeInventory();
            if (slot == menu.sendSlot && snapshot == configuration.current()) {
                var target = Bukkit.getPlayer(menu.target);
                long now = now();
                expire(now);
                if (canSend(player, target, now)) {
                    send(player, target, menu.direction, now);
                }
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMenuDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof ConfirmationMenu) {
            event.setCancelled(true);
        }
    }

    private void closeMenus() {
        for (var player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof ConfirmationMenu) {
                player.closeInventory();
            }
        }
    }

    private boolean worldsAllowed(Player first, Player second) {
        var origin = first.getWorld();
        var target = second.getWorld();
        return (settings().crossWorld() || origin.equals(target))
                && !settings().blockedWorlds().contains(origin.getName().toLowerCase(Locale.ROOT))
                && !settings().blockedWorlds().contains(target.getName().toLowerCase(Locale.ROOT));
    }

    private static boolean visible(Player first, Player second) {
        return first != null && second != null && first.isOnline() && second.isOnline()
                && first.canSee(second) && second.canSee(first);
    }

    private static boolean eligible(Player first, Player second) {
        return visible(first, second) && !first.isDead() && !second.isDead()
                && first.hasPermission(USE) && second.hasPermission(USE);
    }

    private void notifyBoth(Requests.Request request, String key) {
        tell(Bukkit.getPlayer(request.sender()), key);
        tell(Bukkit.getPlayer(request.recipient()), key);
    }

    private void clearBar(UUID mover) {
        var player = Bukkit.getPlayer(mover);
        if (player != null) {
            player.sendActionBar(Component.empty());
        }
    }

    private boolean reject(CommandSender sender, String key, TagResolver... placeholders) {
        tell(sender, key, placeholders);
        return false;
    }

    private void tell(CommandSender sender, String key, TagResolver... placeholders) {
        if (sender != null) {
            sender.sendMessage(messages().message(key, placeholders));
        }
    }

    private Settings settings() {
        return configuration.current().settings();
    }

    private Messages messages() {
        return configuration.current().messages();
    }

    private long now() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    private static Position position(Location location) {
        return new Position(location.getWorld().getUID(), location.getX(), location.getZ());
    }

    private static TagResolver playerName(String name) {
        return Placeholder.unparsed("player", name);
    }

    private static TagResolver seconds(long millis) {
        return Placeholder.unparsed("seconds", Long.toString((millis + 999) / 1000));
    }
}
