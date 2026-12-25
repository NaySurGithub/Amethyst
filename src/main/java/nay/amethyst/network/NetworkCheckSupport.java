package nay.amethyst.network;

import org.powernukkitx.Player;

public final class NetworkCheckSupport {
    private NetworkCheckSupport() {
    }

    public static long ping(Player player) {
        try {
            return Math.max(0, player.getPing());
        } catch (RuntimeException | LinkageError ignored) {
            return 0;
        }
    }

    public static boolean versionAtLeast(String version, int major, int minor, int patch) {
        if (version == null) return false;
        String[] parts = version.split("\\.");
        int[] required = {major, minor, patch};
        try {
            for (int index = 0; index < required.length; index++) {
                int actual = 0;
                if (index < parts.length) actual = Integer.parseInt(parts[index].replaceAll("[^0-9].*$", ""));
                if (actual != required[index]) return actual > required[index];
            }
            return true;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    public static String format(double value) {
        return String.format("%.3f", value);
    }
}
