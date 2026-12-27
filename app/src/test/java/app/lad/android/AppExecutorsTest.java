package app.lad.android;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class AppExecutorsTest {
    @Test public void serialQueuePreservesOrderAndSkipsCancelledJobs() {
        ArrayDeque<Runnable> workers = new ArrayDeque<>();
        AppExecutors.Serial serial = new AppExecutors.Serial(workers::addLast);
        List<Integer> completed = new ArrayList<>();
        serial.execute(() -> completed.add(1));
        Future<?> cancelled = serial.submit(() -> completed.add(2));
        serial.execute(() -> completed.add(3));
        cancelled.cancel(false);

        assertEquals(1, workers.size());
        workers.removeFirst().run();
        assertEquals(List.of(1), completed);
        workers.removeFirst().run();
        assertEquals(List.of(1, 3), completed);
        assertTrue(workers.isEmpty());
    }

    @Test public void closingOneQueueCancelsItsWorkWithoutClosingThePool() {
        ArrayDeque<Runnable> workers = new ArrayDeque<>();
        AppExecutors.Serial closed = new AppExecutors.Serial(workers::addLast);
        AppExecutors.Serial open = new AppExecutors.Serial(workers::addLast);
        List<Integer> completed = new ArrayList<>();
        Future<?> dispatched = closed.submit(() -> completed.add(1));
        Future<?> queued = closed.submit(() -> completed.add(2));
        closed.shutdownNow();
        open.execute(() -> completed.add(3));

        while (!workers.isEmpty()) workers.removeFirst().run();
        assertTrue(dispatched.isCancelled());
        assertTrue(queued.isCancelled());
        assertEquals(List.of(3), completed);
        assertThrows(RejectedExecutionException.class, () -> closed.execute(() -> {}));
    }
}
