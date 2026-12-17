package org.example.workbench;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLHandshakeException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UpstreamConnectionTest {
    @Test void transientConnectionFailureRetriesOnceAndReturnsActualResult() throws Exception {
        for(IOException failure:new IOException[]{new ConnectException("private"),new HttpConnectTimeoutException("private"),new SSLHandshakeException("private")}) {
            var calls=new AtomicInteger();
            String result=UpstreamConnection.send(()->{if(calls.incrementAndGet()==1)throw failure;return "actual response";});
            assertEquals("actual response",result);assertEquals(2,calls.get());
        }
    }
    @Test void persistentFailureIsBoundedAndKeepsSafeClassification() {
        var calls=new AtomicInteger();
        var error=assertThrows(ConnectException.class,()->UpstreamConnection.send(()->{calls.incrementAndGet();throw new ConnectException("private sk-secret");}));
        assertEquals(2,calls.get());assertEquals("UPSTREAM_CONNECT_FAILED",UpstreamConnection.code(error));
        assertEquals("UPSTREAM_CONNECT_TIMEOUT",UpstreamConnection.code(new HttpConnectTimeoutException("private")));
        assertEquals("UPSTREAM_TLS_FAILED",UpstreamConnection.code(new SSLHandshakeException("private")));
    }
    @Test void ambiguousFailureAndCancellationNeverReplayPost() {
        for(Exception failure:new Exception[]{new IOException("response may have started"),new HttpTimeoutException("may be accepted"),new InterruptedException()}) {
            var calls=new AtomicInteger();
            var received=assertThrows(Exception.class,()->UpstreamConnection.send(()->{calls.incrementAndGet();if(failure instanceof IOException io)throw io;throw (InterruptedException)failure;}));
            assertSame(failure,received);assertEquals(1,calls.get());
        }
    }
}
