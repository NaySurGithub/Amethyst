package nay.amethyst.network;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class AcknowledgmentRegistryTest {
    @Test
    void expiry_handsBackTheCallbacksItRemoves() {
        AcknowledgmentRegistry registry = new AcknowledgmentRegistry();
        List<String> ran = new ArrayList<>();
        registry.queue(0, AcknowledgmentType.GENERIC, List.of(() -> ran.add("old")));
        registry.queue(50, AcknowledgmentType.GENERIC, List.of(() -> ran.add("recent")));

        registry.expire(60, 60).forEach(Runnable::run);

        assertEquals(List.of("old"), ran);
        assertTrue(registry.expire(60, 60).isEmpty());
    }

    @Test
    void overflow_keepsEveryCallbackInOrder() {
        AcknowledgmentRegistry registry = new AcknowledgmentRegistry();
        List<Integer> ran = new ArrayList<>();
        long last = 0;
        for (int index = 0; index < 300; index++) {
            int value = index;
            last = registry.queue(0, AcknowledgmentType.GENERIC, List.of(() -> ran.add(value)));
        }

        registry.acknowledge(last).callbacks().forEach(Runnable::run);

        assertEquals(300, ran.size());
        for (int index = 0; index < 300; index++) {
            assertEquals(index, ran.get(index));
        }
    }

    @Test
    void overflowPreservesOriginalDeadlines() {
        AcknowledgmentRegistry registry = new AcknowledgmentRegistry();
        List<String> ran = new ArrayList<>();
        registry.queue(0, AcknowledgmentType.WORLD, List.of(() -> ran.add("old")));
        for (int i = 0; i < 300; i++) {
            registry.queue(50, AcknowledgmentType.GENERIC, List.of());
        }
        long latest = registry.queue(50, AcknowledgmentType.EFFECT, List.of(() -> ran.add("new")));

        registry.expire(60, 60).forEach(Runnable::run);
        assertEquals(List.of("old"), ran);
        registry.acknowledge(latest).callbacks().forEach(Runnable::run);
        assertEquals(List.of("old", "new"), ran);
    }
}
