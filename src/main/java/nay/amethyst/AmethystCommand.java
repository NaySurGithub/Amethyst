package nay.amethyst;

import nay.amethyst.check.CheckType;
import nay.amethyst.player.PlayerData;
import org.cloudburstmc.protocol.bedrock.data.command.CommandParamType;
import org.powernukkitx.Player;
import org.powernukkitx.command.Command;
import org.powernukkitx.command.CommandSender;
import org.powernukkitx.command.PluginCommand;
import org.powernukkitx.command.data.CommandParameter;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

final class AmethystCommand {
    private static final String PREFIX = "§u[Amethyst] §f";

    private final AmethystPlugin plugin;
    private final Map<UUID, PlayerData> players;

    AmethystCommand(AmethystPlugin plugin, Map<UUID, PlayerData> players) {
        this.plugin = plugin;
        this.players = players;
    }

    void registerParameters() {
        PluginCommand<?> command = plugin.getPluginCommand("amethyst");
        if (command == null) return;
        command.getCommandParameters().clear();
        command.addCommandParameters("action", new CommandParameter[]{
                CommandParameter.newEnum("action", true, new String[]{"status", "reload", "alerts"})});
        command.addCommandParameters("data", new CommandParameter[]{
                CommandParameter.newEnum("data", new String[]{"data"}),
                CommandParameter.newType("player", true, CommandParamType.SELECTION)});
    }

    boolean execute(CommandSender sender, Command command, String[] args) {
        if (!command.getName().equalsIgnoreCase("amethyst")) return false;
        if (!sender.hasPermission("amethyst.alerts")) {
            sender.sendMessage(PREFIX + "§cYou are not allowed to use this.");
            return true;
        }
        String action = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "status" -> sender.sendMessage(PREFIX + "v" + plugin.getDescription().getVersion()
                    + " §7· §f" + players.size() + " §7tracked · alerts " + onOff(plugin.alertsEnabled()));
            case "reload" -> {
                plugin.loadSettings();
                sender.sendMessage(PREFIX + "Configuration reloaded.");
            }
            case "alerts" -> {
                plugin.toggleAlerts();
                sender.sendMessage(PREFIX + "Alerts " + onOff(plugin.alertsEnabled()));
            }
            case "data" -> sendData(sender, args);
            case "gc" -> {
                sender.sendMessage(PREFIX + "§7before §f" + memoryStatus());
                System.gc();
                plugin.getServer().getScheduler().scheduleDelayedTask(plugin,
                        () -> sender.sendMessage(PREFIX + "§7after §f" + memoryStatus()), 20);
            }
            default -> sender.sendMessage(PREFIX + "§7/amethyst §f[status|reload|alerts|data <player>]");
        }
        return true;
    }

    private static String onOff(boolean value) {
        return value ? "§aon" : "§coff";
    }

    /** What the data-gathering checks hold on a player, the sender when none is named. */
    private void sendData(CommandSender sender, String[] args) {
        Player target = args.length >= 2 ? plugin.getServer().getPlayer(args[1])
                : sender instanceof Player self ? self : null;
        PlayerData data = plugin.getPlayerData(target);
        if (data == null) {
            sender.sendMessage(PREFIX + "§cNo tracked player by that name.");
            return;
        }
        var hitbox = data.hitbox.snapshot();
        var backtrack = data.backtrack.snapshot();
        sender.sendMessage(PREFIX + target.getName());
        var placements = data.fastPlace().stats();
        sender.sendMessage(String.format(Locale.ROOT,
                " §uFastPlace-A §f%d §7clicks · §f%d §7held · §f%d §7confirmed · §f%d §7cancelled · VL §f%.1f",
                placements.clicks(), placements.repeats(), placements.placed(), placements.denied(),
                data.violations().level(CheckType.FAST_PLACE_A)));
        data.interactions().snapshot().forEach((check, sample) ->
                sender.sendMessage(" §u" + check.id() + " §f" + sample.flags() + " §7flags from §f"
                        + sample.samples() + " §7samples · VL §f" + data.violations().level(check)
                        + " §7· last " + sample.detail()));
        sender.sendMessage(String.format(Locale.ROOT,
                " §uHitbox-B §f%d §7hits · point avg §f%.3f §7max §f%.3f §7· over 0.1 §f%d §7· origin avg §f%.3f §7max §f%.3f",
                hitbox.hits(), hitbox.clickAverage(), hitbox.clickMax(), hitbox.beyondTenth(),
                hitbox.originAverage(), hitbox.originMax()));
        sender.sendMessage(String.format(Locale.ROOT,
                " §uBacktrack-B §f%d §7hits · §f%d §7receding · §f%d §7late (§f%.0f%%§7) · delay §f%.0fms §7max §f%.0fms §7· gain §f%.2f",
                backtrack.hits(), backtrack.receding(), backtrack.late(), backtrack.ratio() * 100.0,
                backtrack.delayMillis(), backtrack.longestDelayMillis(), backtrack.gain()));
    }

    private static long mib(long bytes) {
        return bytes / (1024 * 1024);
    }

    private String memoryStatus() {
        Runtime runtime = Runtime.getRuntime();
        long used = runtime.totalMemory() - runtime.freeMemory();
        long direct = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream()
                .filter(pool -> pool.getName().equals("direct"))
                .mapToLong(BufferPoolMXBean::getMemoryUsed).sum();
        int frames = players.values().stream().mapToInt(data -> data.history.size()).sum();
        int blocks = players.values().stream().mapToInt(data -> data.clientWorld.retainedBlockCount()).sum();
        int entities = players.values().stream().mapToInt(data -> data.clientEntities.retainedEntityCount()).sum();
        return "heap-used=" + mib(used) + "MiB heap-committed=" + mib(runtime.totalMemory())
                + "MiB direct=" + mib(direct) + "MiB frames=" + frames
                + " blocks=" + blocks + " entities=" + entities;
    }
}
