package org.example.workbench;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ProviderFailureTest {
    ModelGateway.Failure classify(int status,String text) {return ModelGateway.httpFailure(status,new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)),new ObjectMapper());}
    @Test void modelNotFoundIsNotReportedAsNetworkFailure() {
        for(int status:new int[]{400,404,503}) {
            var failure=classify(status,"{\"error\":{\"code\":\"model_not_found\",\"message\":\"private supplier message sk-test-secret\"}}");
            assertEquals("UPSTREAM_MODEL_UNAVAILABLE",failure.code);assertEquals("failed",failure.status);
            assertFalse(failure.toString().contains("private"));assertFalse(failure.toString().contains("sk-test-secret"));
        }
    }
    @Test void authenticationAndRateLimitsKeepTheirMeaning() {
        String body="{\"error\":{\"code\":\"model_not_found\"}}";
        assertEquals("UPSTREAM_AUTH",classify(401,body).code);assertEquals("UPSTREAM_AUTH",classify(403,body).code);
        assertEquals("UPSTREAM_RATE_LIMITED",classify(429,body).code);
    }
    @Test void malformedOrUnrecognizedErrorsStayBoundedAndGeneric() {
        for(String body:new String[]{"","null","<html>unavailable</html>","x".repeat(10000),"{\"error\":{\"code\":\"unrecognized-private-code\"}}"})
            assertEquals("UPSTREAM_UNAVAILABLE",classify(503,body).code);
    }
}
