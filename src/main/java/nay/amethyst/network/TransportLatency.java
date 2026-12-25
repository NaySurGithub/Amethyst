package nay.amethyst.network;

import org.cloudburstmc.netty.channel.nethernet.NetherNetChannel;
import org.powernukkitx.Player;

/** Transport feedback can extend a deadline, but cannot confirm a Bedrock state change. */
final class TransportLatency {
    private TransportLatency() {
    }

    static void sample(Player player, NetworkTimeline timeline) {
        if (!timeline.shouldSampleTransport()) return;

        try {
            var session = player.getSession();
            var peer = session == null ? null : session.getPeer();
            if (peer != null && peer.getChannel() instanceof NetherNetChannel channel) {
                var stats = channel.sctpStats();
                if (stats != null) {
                    boolean waiting = stats.unackedChunks() > 0 || stats.pendingChunks() > 0;
                    timeline.sampleTransport(stats.rtt().toMillis(), waiting ? stats.rto().toMillis() : 0);
                    return;
                }
            }
        } catch (RuntimeException | LinkageError unavailable) {
            // The session may have closed, or the native transport may not expose SCTP stats.
        }
        timeline.sampleTransport(NetworkCheckSupport.ping(player), 0);
    }
}
