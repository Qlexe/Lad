package app.lad.android;

import java.util.ArrayDeque;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Process-wide worker limits. Serial queues preserve ordering without owning threads. */
public final class AppExecutors {
    public static final ExecutorService IO = pool("io", 2);
    public static final ExecutorService NETWORK = pool("network", 4);
    static final ExecutorService CPU = pool("cpu", 2);
    static final ExecutorService CAPTURE = pool("capture", 2);

    private AppExecutors() {}

    private static ExecutorService pool(String name, int size) {
        AtomicInteger next = new AtomicInteger();
        ThreadPoolExecutor executor = new ThreadPoolExecutor(size, size, 30, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(), work -> new Thread(work, "lad-" + name + "-" + next.incrementAndGet()));
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    public static final class Serial implements Executor {
        private final Executor pool;
        private final ArrayDeque<FutureTask<?>> pending = new ArrayDeque<>();
        private FutureTask<?> active;
        private boolean closed;

        public Serial(Executor pool) {
            this.pool = pool;
        }

        @Override public void execute(Runnable work) {
            submit(work);
        }

        public synchronized Future<?> submit(Runnable work) {
            if (closed) throw new RejectedExecutionException("Serial queue closed");
            FutureTask<Void> task = new FutureTask<>(work, null);
            pending.addLast(task);
            if (active == null) scheduleNext();
            return task;
        }

        private synchronized void scheduleNext() {
            do {
                active = pending.pollFirst();
            } while (active != null && active.isCancelled());
            FutureTask<?> next = active;
            if (next == null) return;
            pool.execute(() -> {
                try {
                    next.run();
                } finally {
                    scheduleNext();
                }
            });
        }

        synchronized void shutdown() {
            closed = true;
        }

        synchronized void shutdownNow() {
            shutdown();
            for (FutureTask<?> task : pending) task.cancel(false);
            pending.clear();
            if (active != null) active.cancel(true);
        }
    }
}
