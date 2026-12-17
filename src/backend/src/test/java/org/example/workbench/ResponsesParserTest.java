package org.example.workbench;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.io.StringReader;
import static org.junit.jupiter.api.Assertions.*;
class ResponsesParserTest {
    final ObjectMapper json=new ObjectMapper();
    @Test void reasoningFramesCountAsUpstreamActivityWithoutBecomingReplyText()throws Exception {
        var progress=new java.util.concurrent.atomic.AtomicInteger();var text=new StringBuilder();
        var wire="data: {\"type\":\"response.reasoning_summary_text.delta\",\"delta\":\"private reasoning\"}\n\ndata: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n";
        ModelGateway.parse(new StringReader(wire),json,text::append,progress::incrementAndGet);
        assertEquals(2,progress.get());assertTrue(text.isEmpty());
    }
    @Test void parsesDeltasAndWhitelistedUsage()throws Exception{
        String wire="event: response.output_text.delta\ndata: {\"type\":\"response.output_text.delta\",\"delta\":\"hello\"}\n\n"+
                "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"id\":\"resp_abc\",\"usage\":{\"input_tokens\":10,\"output_tokens\":2,\"input_tokens_details\":{\"cached_tokens\":3}}}}\n\n";
        StringBuilder out=new StringBuilder();var result=ModelGateway.parse(new StringReader(wire),json,out::append);assertEquals("hello",out.toString());assertEquals(10L,result.inputTokens());assertEquals(2L,result.outputTokens());assertEquals(3L,result.cachedTokens());
    }
    @Test void missingUsageRemainsUnknown()throws Exception{var result=ModelGateway.parse(new StringReader("data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n"),json,s->{});assertNull(result.inputTokens());assertNull(result.outputTokens());}
    @Test void eofWithoutCompletedCannotBeSuccess(){var e=assertThrows(ModelGateway.Failure.class,()->ModelGateway.parse(new StringReader("data: {\"type\":\"response.output_text.delta\",\"delta\":\"partial\"}\n\n"),json,s->{}));assertEquals("unknown",e.status);}
    @Test void refusesUnboundedProviderFrames(){assertThrows(ModelGateway.Failure.class,()->ModelGateway.parse(new StringReader("data:"+"x".repeat(65537)),json,s->{}));}
    @Test void rawProviderErrorIsNotPropagated(){var e=assertThrows(ModelGateway.Failure.class,()->ModelGateway.parse(new StringReader("data: {\"type\":\"error\",\"message\":\"private-content\"}\n\n"),json,s->{}));assertEquals("UPSTREAM_FAILED",e.getMessage());assertFalse(e.toString().contains("private-content"));}
}
