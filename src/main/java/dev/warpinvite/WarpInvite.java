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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;

import com.destroystokyo.paper.profile.PlayerProfile;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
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
import org.bukkit.event.player.PlayerJoinEvent;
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
    private final Map<UUID, Player> online = new HashMap<>();
    private final Map<UUID, Warmup> warmups = new ConcurrentHashMap<>();
    private final long startedAt = System.nanoTime();
    private Configuration configuration;
    private ToggleStore toggles;

    private record Peer(Player player, Location location, boolean eligible, PlayerProfile profile) {
        World world() {
            return location.getWorld();
        }
    }

    private static final class Warmup {
        final Requests.Request request;
        final Position start;
        final UUID anchorWorld;
        final long deadline;
        int shownSeconds = -1;
        ScheduledTask moverTask;
        ScheduledTask anchorTask;
        boolean checkingDestination;
        boolean teleporting;

        Warmup(Requests.Request request, Position start, UUID anchorWorld, long deadline) {
            this.request = request;
            this.start = start;
            this.anchorWorld = anchorWorld;
            this.deadline = deadline;
        }

        void cancelTasks() {
            if (moverTask != null) {
                moverTask.cancel();
            }
            if (anchorTask != null) {
                anchorTask.cancel();
            }
        }
    }

    @Override
    public synchronized void onEnable() {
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
        Bukkit.getOnlinePlayers().forEach(player -> online.put(player.getUniqueId(), player));
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getGlobalRegionScheduler().runAtFixedRate(this, task -> expireRequests(), 1, 20);
    }

    @Override
    public synchronized void onDisable() {
        getServer().getGlobalRegionScheduler().cancelTasks(this);
        requests.drain();
        warmups.values().forEach(Warmup::cancelTasks);
        warmups.clear();
        lastSend.clear();
        List.copyOf(online.values()).stream().filter(Bukkit::isOwnedByCurrentRegion).forEach(this::closeMenu);
        online.clear();
    }

    @Override
    public synchronized boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (sender instanceof Player player && !Bukkit.isOwnedByCurrentRegion(player)) {
            onPlayer(player, current -> onCommand(current, command, label, args), () -> {});
            return true;
        }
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
            case "tpa" -> begin(player, named(args[0]), Requests.Direction.TPA);
            case "tpahere" -> begin(player, named(args[0]), Requests.Direction.TPAHERE);
            case "tpaccept", "tpdeny" -> reply(player, args.length == 0 ? null : args[0], name.equals("tpaccept"), now);
            case "tpacancel" -> cancel(player);
            case "tpatoggle" -> toggle(player);
            default -> throw new IllegalStateException("Unexpected command " + name);
        }
        return true;
    }

    @Override
    public synchronized List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1 || sender instanceof Player player && !Bukkit.isOwnedByCurrentRegion(player)) {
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
        return online.values().stream()
                .filter(target -> target != player && canSee(player, target))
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
                for (var warmup : List.copyOf(warmups.values())) {
                    if (!warmup.teleporting) {
                        affected.add(warmup.request.sender());
                        affected.add(warmup.request.recipient());
                        removeWarmup(warmup);
                    }
                }
                for (var player : List.copyOf(online.values())) {
                    onPlayer(player, current -> {
                        if (current.getOpenInventory().getTopInventory().getHolder(false) instanceof ConfirmationMenu menu
                                && menu.configuration != configuration.current()) {
                            current.closeInventory();
                        }
                    }, () -> {});
                }
                affected.forEach(id -> tell(online.get(id), "reload-cancelled"));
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

    private void begin(Player sender, Player target, Requests.Direction direction) {
        if (sender == target) {
            tell(sender, "self");
            return;
        }
        checkPeer(sender, target, settings().menu().enabled(), peer -> {
            if (!canSend(sender, peer, now())) {
                return;
            }
            if (settings().menu().enabled()) {
                sender.openInventory(new ConfirmationMenu(sender, peer.player(), peer.profile(), direction,
                        configuration.current()).getInventory());
            } else {
                send(sender, peer.player(), direction, now());
            }
        }, () -> tell(sender, "unavailable"));
    }

    private boolean canSend(Player sender, Peer peer, long now) {
        expire(now);
        if (!sender.hasPermission(USE)) {
            return reject(sender, "no-permission");
        }
        var senderId = sender.getUniqueId();
        var recipient = peer.player().getUniqueId();
        if (!peer.eligible() || toggles.blocked(recipient)) {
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
        return worldsAllowed(sender.getWorld(), peer.world()) || reject(sender, "world-restricted");
    }

    private void send(Player sender, Player target, Requests.Direction direction, long now) {
        var request = requests.create(sender.getUniqueId(), sender.getName(), target.getUniqueId(), target.getName(),
                direction, now, settings().expirySeconds() * 1000L);
        lastSend.put(request.sender(), now);
        tell(sender, "sent", playerName(target.getName()));
        tell(target, direction == Requests.Direction.TPA ? "incoming-tpa" : "incoming-tpahere", playerName(sender.getName()));
        sendMessage(target, messages().requestActions(request.id()));
    }

    private List<Requests.Request> incoming(Player player, String name, long now) {
        return requests.matching(player.getUniqueId(), name, now).stream()
                .filter(request -> canSee(player, online.get(request.sender()))).toList();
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
        checkPeer(recipient, online.get(request.sender()), false, peer -> {
            expire(now());
            if (!recipient.hasPermission(USE)) {
                tell(recipient, "no-permission");
                return;
            }
            if (!requests.consume(request)) {
                tell(recipient, "no-request");
                return;
            }
            if (!accept) {
                tell(recipient, "denied", playerName(request.senderName()));
                tell(peer.player(), "denied-by", playerName(recipient.getName()));
            } else if (!eligible(recipient) || !peer.eligible()) {
                notifyBoth(request, "unavailable");
            } else if (!worldsAllowed(recipient.getWorld(), peer.world())) {
                notifyBoth(request, "world-restricted");
            } else {
                prepareWarmup(request, recipient.getLocation(), peer.location());
            }
        }, () -> tell(recipient, "no-request"));
    }

    private void prepareWarmup(Requests.Request request, Location recipient, Location sender) {
        if (warmups.containsKey(request.mover())) {
            notifyBoth(request, "busy");
            return;
        }
        var mover = online.get(request.mover());
        var anchor = online.get(request.anchor());
        if (!connected(mover) || !connected(anchor)) {
            notifyBoth(request, "disconnected");
            return;
        }
        var start = request.direction() == Requests.Direction.TPA ? sender : recipient;
        var anchorStart = request.direction() == Requests.Direction.TPA ? recipient : sender;
        var warmup = new Warmup(request, position(start), anchorStart.getWorld().getUID(),
                now() + settings().warmupSeconds() * 1000L);
        warmups.put(request.mover(), warmup);
        warmup.anchorTask = anchor.getScheduler().runAtFixedRate(this, task -> monitorAnchor(warmup, anchor),
                null, 1, 1);
        warmup.moverTask = mover.getScheduler().runAtFixedRate(this, task -> monitorMover(warmup, mover),
                null, 1, 1);
        if (warmup.anchorTask == null || warmup.moverTask == null) {
            stop(warmup, "disconnected");
            return;
        }
        tell(online.get(request.sender()), "accepted", playerName(request.recipientName()));
    }

    private void cancel(Player sender) {
        var id = sender.getUniqueId();
        var pending = requests.outgoing(id);
        var accepted = warmups.values().stream()
                .filter(warmup -> !warmup.teleporting && warmup.request.sender().equals(id)).toList();
        if (pending == null && accepted.isEmpty()) {
            tell(sender, "no-outgoing");
            return;
        }
        if (pending != null && requests.consume(pending)) {
            tell(sender, "cancelled-outgoing");
            tell(online.get(pending.recipient()), "cancelled-by", playerName(sender.getName()));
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
                    tell(online.get(request.sender()), "toggle-cancelled", playerName(player.getName()));
                }
            }
            tell(player, blocked ? "toggle-off" : "toggle-on");
        } catch (IOException ex) {
            getLogger().log(Level.WARNING, "Could not save player toggles", ex);
            tell(player, "toggle-failed");
        }
    }

    private synchronized void expireRequests() {
        expire(now());
    }

    private void expire(long now) {
        for (var request : requests.expire(now)) {
            tell(online.get(request.sender()), "expired", playerName(request.recipientName()));
            tell(online.get(request.recipient()), "expired-incoming", playerName(request.senderName()));
        }
    }

    private synchronized void monitorMover(Warmup warmup, Player mover) {
        if (!pending(warmup)) {
            return;
        }
        if (!mover.getWorld().getUID().equals(warmup.start.world())) {
            stop(warmup, "changed-world");
        } else if (hasMoved(warmup, mover.getLocation())) {
            stop(warmup, "moved");
        } else if (!eligible(mover)) {
            stop(warmup, "unavailable");
        } else if (!warmup.checkingDestination) {
            long remaining = warmup.deadline - now();
            if (remaining > 0) {
                countdown(warmup, mover, remaining);
            } else {
                checkDestination(warmup, mover);
            }
        }
    }

    private synchronized void monitorAnchor(Warmup warmup, Player anchor) {
        if (!pending(warmup)) {
            return;
        }
        if (!anchor.getWorld().getUID().equals(warmup.anchorWorld)) {
            stop(warmup, "changed-world");
        } else if (!eligible(anchor)) {
            stop(warmup, "unavailable");
        }
    }

    private void countdown(Warmup warmup, Player mover, long remaining) {
        int seconds = (int) ((remaining + 999) / 1000);
        if (seconds != warmup.shownSeconds) {
            warmup.shownSeconds = seconds;
            mover.sendActionBar(messages().message("countdown", seconds(remaining)));
        }
    }

    private void checkDestination(Warmup warmup, Player mover) {
        warmup.checkingDestination = true;
        var anchor = online.get(warmup.request.anchor());
        if (!canSee(mover, anchor)) {
            stop(warmup, "unavailable");
            return;
        }
        double width = mover.getWidth();
        double height = mover.getHeight();
        var origin = mover.getWorld();
        onPlayer(anchor, player -> {
            if (!pending(warmup)) {
                return;
            }
            if (!eligible(player) || !canSee(player, mover)) {
                stop(warmup, "unavailable");
                return;
            }
            var destination = player.getLocation();
            if (!destination.getWorld().getUID().equals(warmup.anchorWorld)) {
                stop(warmup, "changed-world");
                return;
            }
            if (!worldsAllowed(origin, destination.getWorld())) {
                stop(warmup, "world-restricted");
                return;
            }
            if (settings().safetyChecks() && !DestinationSafety.safe(width, height, destination)) {
                stop(warmup, "unsafe");
                return;
            }
            onPlayer(mover, current -> teleport(warmup, current, destination), () -> stop(warmup, "disconnected"));
        }, () -> stop(warmup, "disconnected"));
    }

    private void teleport(Warmup warmup, Player mover, Location destination) {
        if (!pending(warmup)) {
            return;
        }
        var anchor = online.get(warmup.request.anchor());
        if (!eligible(mover) || !canSee(mover, anchor)) {
            stop(warmup, "unavailable");
        } else if (!mover.getWorld().getUID().equals(warmup.start.world())) {
            stop(warmup, "changed-world");
        } else if (hasMoved(warmup, mover.getLocation())) {
            stop(warmup, "moved");
        } else if (!worldsAllowed(mover.getWorld(), destination.getWorld())) {
            stop(warmup, "world-restricted");
        } else {
            warmup.teleporting = true;
            warmup.cancelTasks();
            mover.sendActionBar(Component.empty());
            try {
                mover.teleportAsync(destination, PlayerTeleportEvent.TeleportCause.PLUGIN)
                        .whenComplete((success, failure) -> teleportFinished(warmup, success, failure));
            } catch (RuntimeException ex) {
                teleportFinished(warmup, false, ex);
            }
        }
    }

    private synchronized void teleportFinished(Warmup warmup, Boolean success, Throwable failure) {
        if (!warmups.remove(warmup.request.mover(), warmup)) {
            return;
        }
        if (failure != null) {
            getLogger().log(Level.WARNING, "Teleport failed for request " + warmup.request.id(), failure);
        }
        notifyBoth(warmup.request, Boolean.TRUE.equals(success) ? "teleport-complete" : "teleport-failed");
    }

    private boolean pending(Warmup warmup) {
        return !warmup.teleporting && warmups.get(warmup.request.mover()) == warmup;
    }

    private void removeWarmup(Warmup warmup) {
        warmups.remove(warmup.request.mover());
        warmup.cancelTasks();
        var mover = online.get(warmup.request.mover());
        onPlayer(mover, player -> {
            if (!warmups.containsKey(player.getUniqueId())) {
                player.sendActionBar(Component.empty());
            }
        }, () -> {});
    }

    private void stop(Warmup warmup, String cause) {
        if (pending(warmup)) {
            removeWarmup(warmup);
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
        if (warmups.containsKey(event.getPlayer().getUniqueId())) {
            checkMovement(event);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        onMove(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent event) {
        onMove(event);
    }

    private synchronized void checkMovement(PlayerMoveEvent event) {
        var warmup = warmups.get(event.getPlayer().getUniqueId());
        var destination = event.getTo();
        if (warmup != null && pending(warmup) && destination != null && hasMoved(warmup, destination)) {
            stop(warmup, warmup.start.world().equals(destination.getWorld().getUID()) ? "moved" : "changed-world");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public synchronized void onJoin(PlayerJoinEvent event) {
        var player = event.getPlayer();
        online.put(player.getUniqueId(), player);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public synchronized void onQuit(PlayerQuitEvent event) {
        var player = event.getPlayer();
        online.remove(player.getUniqueId(), player);
        for (var request : requests.involving(player.getUniqueId())) {
            if (requests.consume(request)) {
                var other = request.sender().equals(player.getUniqueId()) ? request.recipient() : request.sender();
                tell(online.get(other), "disconnected");
            }
        }
        stopInvolving(player, "disconnected");
        var inFlight = warmups.get(player.getUniqueId());
        if (inFlight != null && inFlight.teleporting) {
            warmups.remove(player.getUniqueId(), inFlight);
            tell(online.get(inFlight.request.anchor()), "disconnected");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public synchronized void onDeath(PlayerDeathEvent event) {
        stopInvolving(event.getEntity(), "died");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public synchronized void onWorldChange(PlayerChangedWorldEvent event) {
        stopInvolving(event.getPlayer(), "changed-world");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && event.getFinalDamage() > 0
                && warmups.containsKey(player.getUniqueId())) {
            cancelForDamage(player);
        }
    }

    private synchronized void cancelForDamage(Player player) {
        var warmup = warmups.get(player.getUniqueId());
        if (warmup != null && settings().cancelOnDamage()) {
            stop(warmup, "damage");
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
        player.getScheduler().execute(this, () -> confirmMenu(player, menu, slot), null, 1);
    }

    private synchronized void confirmMenu(Player player, ConfirmationMenu menu, int slot) {
        if (!connected(player) || menu.configuration != configuration.current()
                || player.getOpenInventory().getTopInventory().getHolder(false) != menu) {
            return;
        }
        player.closeInventory();
        if (slot == menu.sendSlot) {
            checkPeer(player, online.get(menu.target), false, peer -> {
                if (menu.configuration == configuration.current() && canSend(player, peer, now())) {
                    send(player, peer.player(), menu.direction, now());
                }
            }, () -> tell(player, "unavailable"));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMenuDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof ConfirmationMenu) {
            event.setCancelled(true);
        }
    }

    private void closeMenu(Player player) {
        if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof ConfirmationMenu) {
            player.closeInventory();
        }
    }

    private boolean worldsAllowed(World origin, World target) {
        return (settings().crossWorld() || origin.equals(target))
                && !settings().blockedWorlds().contains(origin.getName().toLowerCase(Locale.ROOT))
                && !settings().blockedWorlds().contains(target.getName().toLowerCase(Locale.ROOT));
    }

    private Player named(String name) {
        for (var player : online.values()) {
            if (player.getName().equalsIgnoreCase(name)) {
                return player;
            }
        }
        return null;
    }

    private boolean connected(Player player) {
        return player != null && online.get(player.getUniqueId()) == player;
    }

    private boolean canSee(Player observer, Player target) {
        return connected(observer) && connected(target) && observer.canSee(target);
    }

    private boolean eligible(Player player) {
        return connected(player) && !player.isDead() && player.hasPermission(USE);
    }

    private void checkPeer(Player local, Player remote, boolean includeProfile, Consumer<Peer> checked, Runnable unavailable) {
        if (!canSee(local, remote)) {
            unavailable.run();
            return;
        }
        var snapshot = configuration.current();
        onPlayer(remote, player -> {
            if (snapshot != configuration.current()) {
                return;
            }
            if (!canSee(player, local)) {
                unavailable.run();
                return;
            }
            var peer = new Peer(player, player.getLocation(), eligible(player),
                    includeProfile ? player.getPlayerProfile() : null);
            onPlayer(local, caller -> {
                if (snapshot != configuration.current()) {
                    return;
                }
                if (canSee(caller, player)) {
                    checked.accept(peer);
                } else {
                    unavailable.run();
                }
            }, () -> {});
        }, unavailable);
    }

    // Shared state uses the plugin monitor. Entity work is dispatched without waiting for another region.
    private void onPlayer(Player player, Consumer<Player> action, Runnable unavailable) {
        if (!isEnabled() || !connected(player)) {
            unavailable.run();
        } else if (Bukkit.isOwnedByCurrentRegion(player)) {
            action.accept(player);
        } else if (!player.getScheduler().execute(this, () -> runOnPlayer(player, action, unavailable), null, 1)) {
            unavailable.run();
        }
    }

    private synchronized void runOnPlayer(Player player, Consumer<Player> action, Runnable unavailable) {
        if (isEnabled() && connected(player)) {
            action.accept(player);
        } else {
            unavailable.run();
        }
    }

    private void notifyBoth(Requests.Request request, String key) {
        tell(online.get(request.sender()), key);
        tell(online.get(request.recipient()), key);
    }

    private boolean reject(CommandSender sender, String key, TagResolver... placeholders) {
        tell(sender, key, placeholders);
        return false;
    }

    private void tell(CommandSender sender, String key, TagResolver... placeholders) {
        if (sender != null) {
            sendMessage(sender, messages().message(key, placeholders));
        }
    }

    private void sendMessage(CommandSender sender, Component message) {
        if (sender instanceof Player player) {
            onPlayer(player, recipient -> recipient.sendMessage(message), () -> {});
        } else {
            sender.sendMessage(message);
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
