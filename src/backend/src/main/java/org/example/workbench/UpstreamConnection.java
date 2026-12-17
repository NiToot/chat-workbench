package org.example.workbench;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import javax.net.ssl.SSLHandshakeException;
import org.slf4j.LoggerFactory;

/** Retry only failures known to precede HTTP dispatch, never a response/read failure. */
final class UpstreamConnection {
    interface Attempt<T> { T send() throws IOException, InterruptedException; }
    static <T> T send(Attempt<T> attempt) throws IOException,InterruptedException {
        for(int number=1;;number++) {
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            try {return attempt.send();}
            catch(ConnectException | HttpConnectTimeoutException | SSLHandshakeException failure) {
                // Do not log exception messages, URLs, headers, keys or provider bodies.
                LoggerFactory.getLogger(UpstreamConnection.class).warn("Upstream connection failed: code={}, attempt={}",code(failure),number);
                if(number==2)throw failure;
                Thread.sleep(250);
            }
        }
    }
    static String code(IOException failure) {
        return failure instanceof HttpConnectTimeoutException?"UPSTREAM_CONNECT_TIMEOUT":
            failure instanceof SSLHandshakeException?"UPSTREAM_TLS_FAILED":"UPSTREAM_CONNECT_FAILED";
    }
}
