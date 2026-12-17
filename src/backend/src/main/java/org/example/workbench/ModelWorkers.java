package org.example.workbench;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.io.Closeable;
import java.io.IOException;
import java.util.Map;

/** One interruptible platform worker per admitted request; no queued work. */
final class ModelWorkers {
    private static final AtomicLong sequence=new AtomicLong();
    private ModelWorkers() {}
    static ExecutorService single(String purpose) {
        return new ThreadPoolExecutor(0,1,30,TimeUnit.SECONDS,new SynchronousQueue<>(),task->{
            var thread=new Thread(task,"model-"+purpose+"-"+sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        },new ThreadPoolExecutor.AbortPolicy());
    }

    static Future<ModelGateway.Result> submit(ExecutorService worker,ModelGateway gateway,
            Map<String,Object> version,ChatController.Question question,ModelGateway.Delta delta) {
        var cancellation=new Cancellation();
        version.put("_cancellation",cancellation);
        var task=new FutureTask<ModelGateway.Result>(() -> gateway.generate(version,question,delta)) {
            @Override public boolean cancel(boolean interrupt) {
                boolean cancelled=super.cancel(interrupt);
                if(cancelled) cancellation.close();
                return cancelled;
            }
        };
        worker.execute(task);
        return task;
    }

    /** Future interruption alone does not unblock Java 17's HTTP body reader. */
    static final class Cancellation implements AutoCloseable {
        private Closeable body;
        private boolean cancelled;
        synchronized void attach(Closeable stream) throws IOException,InterruptedException {
            if(cancelled) { stream.close();throw new InterruptedException(); }
            body=stream;
        }
        synchronized void detach(Closeable stream) { if(body==stream) body=null; }
        @Override public void close() {
            Closeable current;
            synchronized(this) { cancelled=true;current=body;body=null; }
            if(current!=null) try { current.close(); } catch(IOException ignored) { /* Cancellation is best effort; never log response data. */ }
        }
    }
}
