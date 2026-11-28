package com.stealaspawner.core.execution;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ServerThreadExecutorTest {

    @Test
    void tasksAreHandedToTheSchedulerNeverRunInline() {
        List<Runnable> scheduled = new ArrayList<>();
        boolean[] ran = {false};
        ServerThreadExecutor executor = new ServerThreadExecutor(() -> true, scheduled::add);

        executor.execute(() -> ran[0] = true);

        assertEquals(1, scheduled.size());
        assertEquals(false, ran[0]);
        scheduled.get(0).run();
        assertEquals(true, ran[0]);
    }

    @Test
    void tasksAreDroppedWhenThePluginIsDisabled() {
        List<Runnable> scheduled = new ArrayList<>();
        ServerThreadExecutor executor = new ServerThreadExecutor(() -> false, scheduled::add);

        executor.execute(() -> { });

        assertEquals(List.of(), scheduled);
    }
}
