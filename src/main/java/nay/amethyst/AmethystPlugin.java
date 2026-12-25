package nay.amethyst;

import nay.amethyst.api.PlayerViolationEvent;
import nay.amethyst.check.CheckType;
import nay.amethyst.network.MovementSessionRegistry;
import nay.amethyst.network.PacketListener;
import nay.amethyst.player.PlayerData;
import org.powernukkitx.Player;
import org.powernukkitx.command.Command;
import org.powernukkitx.command.CommandSender;
import org.powernukkitx.event.Event;
import org.powernukkitx.event.EventHandler;
import org.powernukkitx.event.Listener;
import org.powernukkitx.plugin.MethodEventExecutor;
import org.powernukkitx.plugin.PluginBase;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class AmethystPlugin extends PluginBase {
    private final Map<UUID, PlayerData> players = new ConcurrentHashMap<>();
    private final AmethystCommand amethystCommand = new AmethystCommand(this, players);
    private MovementSessionRegistry movementSessions;
    private boolean alertsEnabled;
    private volatile AmethystSettings settings;
    private final AlertFormatter alertFormatter = new AlertFormatter();
    private final ContainerConcealer concealer = new ContainerConcealer();
    private int concealTicks;

    private static AmethystPlugin instance;

    public static AmethystPlugin getInstance() {
        return instance;
    }

    public PlayerData getPlayerData(Player player) {
        return player == null ? null : players.get(player.getUniqueId());
    }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        loadSettings();
        movementSessions = new MovementSessionRegistry(this);
        PacketListener listener = new PacketListener(this, players, movementSessions);
        movementSessions.setRejectionHandler(listener::handleEarlyMovementRejection);
        movementSessions.setTimelineProvider(listener::networkTimeline);
        registerEvents(listener);
        amethystCommand.registerParameters();
        getServer().getScheduler().scheduleRepeatingTask(this, listener::onServerTick, 1);
        getServer().getScheduler().scheduleRepeatingTask(this, this::concealContainers, 1);
        getLogger().info("Amethyst is enabled don't worry about hackers");
        if (getConfig().getBoolean("updates.check", true)) VersionChecker.checkAsync(this);
    }

    @Override
    public void onDisable() {
        if (movementSessions != null) {
            movementSessions.shutdown(getServer().getOnlinePlayers().values());
        }
        for (Player player : getServer().getOnlinePlayers().values()) {
            concealer.reveal(player);
        }
        concealer.clear();
        players.clear();
        instance = null;
    }

    void loadSettings() {
        reloadConfig();
        alertsEnabled = getConfig().getBoolean("alerts", true);
        boolean concealed = settings != null && settings.concealContainers();
        settings = AmethystSettings.load(getConfig());
        if (concealed && !settings.concealContainers()) {
            for (Player player : getServer().getOnlinePlayers().values()) {
                concealer.reveal(player);
            }
        }
    }

    public ContainerConcealer concealer() {
        return concealer;
    }

    private void concealContainers() {
        AmethystSettings current = settings;
        if (current == null || !current.concealContainers()
                || ++concealTicks % Math.max(1, current.concealInterval()) != 0) {
            return;
        }
        for (Player player : getServer().getOnlinePlayers().values()) {
            if ((player.isSurvival() || player.isAdventure()) && !player.hasPermission("amethyst.bypass")) {
                concealer.refresh(player, current);
            } else {
                concealer.reveal(player);
            }
        }
    }

    public AmethystSettings settings() {
        return settings;
    }

    public boolean alertsEnabled() {
        return alertsEnabled;
    }

    public void toggleAlerts() {
        alertsEnabled = !alertsEnabled;
    }

    public void alert(Player suspect, CheckType check, double vl, String detail) {
        if (settings().disabledCheck(check.id())) return;
        PlayerViolationEvent event = new PlayerViolationEvent(suspect, check, vl, detail);
        getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) return;
        if (!alertsEnabled) return;
        String shown = settings().devLogs() ? detail : "";
        String message = alertFormatter.format(suspect, check, vl, shown);
        getLogger().warning("[Amethyst] " + suspect.getName() + " failed " + check.id()
                + " (VL " + String.format("%.1f", vl) + ")"
                + (shown.isEmpty() ? "" : " " + shown));
        for (Player player : getServer().getOnlinePlayers().values()) {
            if (player.hasPermission("amethyst.alerts")) player.sendMessage(message);
        }
    }

    @SuppressWarnings("unchecked")
    private void registerEvents(Listener target) {
        for (var method : target.getClass().getMethods()) {
            EventHandler handler = method.getAnnotation(EventHandler.class);
            if (handler == null || method.getParameterCount() != 1
                    || !Event.class.isAssignableFrom(method.getParameterTypes()[0])) continue;
            getServer().getPluginManager().registerEvent(
                    (Class<? extends Event>) method.getParameterTypes()[0],
                    target,
                    handler.priority(),
                    new MethodEventExecutor(method),
                    this,
                    handler.ignoreCancelled());
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return amethystCommand.execute(sender, command, args);
    }
}
