package nay.amethyst.player;

import org.cloudburstmc.protocol.bedrock.data.GameType;
import org.junit.jupiter.api.Test;
import org.powernukkitx.level.Location;
import org.powernukkitx.math.Vector3;

import static org.junit.jupiter.api.Assertions.*;

final class PredictionModeTest {
    @Test
    void switchesOutOnServerChangeAndBackOnAcknowledgment() {
        ClientPlayerState client = new ClientPlayerState();
        assertTrue(client.supportsMovementPrediction(true));
        assertFalse(client.supportsMovementPrediction(false), "creative before the mode ACK");
        client.gameType(GameType.CREATIVE);
        assertFalse(client.supportsMovementPrediction(true), "survival ACK still pending");
        client.gameType(GameType.SURVIVAL);
        assertTrue(client.supportsMovementPrediction(true));
        client.gameType(GameType.SPECTATOR);
        assertFalse(client.supportsMovementPrediction(true));
        client.gameType(GameType.ADVENTURE);
        assertTrue(client.supportsMovementPrediction(true));
    }

    @Test
    void flyingAcrossTheWorldCannotLeaveASpawnSetbackInSurvival() {
        PlayerData data = new PlayerData();
        data.lastVerifiedPosition = new Vector3(3.47, 64.26, 1.94);
        data.lastVerifiedOnGround = true;
        data.simulationMismatchFrames = 1;
        data.simulationOffsetBuffer = 0.59;
        data.changePredictionMode(false, new Location(3.47, 62.64, 1.94), true);
        assertNull(data.lastVerifiedPosition);
        assertFalse(data.lastVerifiedOnGround);
        assertEquals(0, data.simulationMismatchFrames);
        assertEquals(0.0, data.simulationOffsetBuffer);
        data.resetMovementPipeline();
        assertFalse(data.motion().supportedGameMode());

        Location arrival = new Location(660.10, 66.59, 154.74);
        data.changePredictionMode(true, arrival, false);
        assertSame(arrival, data.safeLocation);
        assertNull(data.lastVerifiedPosition);
        assertTrue(data.motion().supportedGameMode());
        assertFalse(data.motion().onGround());
        assertFalse(data.inGrace());
    }
}
