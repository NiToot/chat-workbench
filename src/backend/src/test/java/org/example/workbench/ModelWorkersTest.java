package org.example.workbench;

import org.junit.jupiter.api.Test;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ModelWorkersTest {
    @Test void cancelledBeforeHeadersClosesTheLateResponseBody() throws Exception {
        var cancellation=new ModelWorkers.Cancellation();
        var closed=new java.util.concurrent.atomic.AtomicBoolean();
        cancellation.close();
        assertThrows(InterruptedException.class,()->cancellation.attach(()->closed.set(true)));
        assertTrue(closed.get());
    }
    @Test void requestWorkerCannotQueueExtraWorkAndStopsOnCancellation() throws Exception {
        var entered=new CountDownLatch(1);
        var exited=new CountDownLatch(1);
        var worker=ModelWorkers.single("lifecycle-test");
        try {
            var task=worker.submit(()->{
                entered.countDown();
                try { new CountDownLatch(1).await(); }
                catch(InterruptedException e) { Thread.currentThread().interrupt(); }
                finally { exited.countDown(); }
            });
            assertTrue(entered.await(2,TimeUnit.SECONDS));
            assertThrows(RejectedExecutionException.class,()->worker.submit(()->{}));
            task.cancel(true);worker.shutdownNow();
            assertTrue(exited.await(2,TimeUnit.SECONDS));
            assertTrue(worker.awaitTermination(2,TimeUnit.SECONDS));
            assertThrows(RejectedExecutionException.class,()->worker.submit(()->{}));
        } finally { worker.shutdownNow(); }
    }
}
