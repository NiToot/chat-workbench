package org.example.workbench;

import org.junit.jupiter.api.Test;
import java.io.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class StreamDiagnosticsTest {
    @Test void diagnosticsContainTypesOnlyAndSeparateBothConnections(){
        var secret=new IOException("sk-private prompt Cookie=private");
        var client=new ChatController.ClientStreamException(secret);
        assertEquals("CLIENT_DISCONNECTED",ChatController.failureCode(client));
        assertEquals("UPSTREAM_INTERRUPTED",ChatController.failureCode(secret));
        assertEquals("UPSTREAM_TIMEOUT",ChatController.failureCode(new java.net.http.HttpTimeoutException("private")));
        assertEquals("ClientStreamException>IOException",ChatController.safeExceptionTypes(client));
    }
    @Test void clientWriteRuntimeErrorsAreClassifiedAndFramesNeverInterleave()throws Exception {
        var broken=new OutputStream(){public void write(int b){throw new IllegalStateException("private");}};
        assertThrows(ChatController.ClientStreamException.class,()->ChatController.writeFrame(broken,new byte[]{1}));
        var captured=new ByteArrayOutputStream();
        var slow=new OutputStream(){public void write(int b){captured.write(b);Thread.yield();}};
        var pool=Executors.newFixedThreadPool(2);
        try {
            var a=pool.submit(()->{for(int i=0;i<50;i++)ChatController.writeFrame(slow,"event:delta\ndata:{}\n\n".getBytes());return null;});
            var b=pool.submit(()->{for(int i=0;i<50;i++)ChatController.writeFrame(slow,":keepalive\n\n".getBytes());return null;});
            a.get(5,TimeUnit.SECONDS);b.get(5,TimeUnit.SECONDS);
            var frames=captured.toString().split("\n\n");assertEquals(100,frames.length);
            for(String frame:frames)assertTrue(frame.equals("event:delta\ndata:{}")||frame.equals(":keepalive"));
        }finally{pool.shutdownNow();}
    }
}
