package org.example.workbench;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProviderEndpointTest {
    @Test void appendsOnlyResponsesWithoutInventingVersionPrefix() {
        assertEquals("https://gateway.example/responses",ProviderConfiguration.requestEndpoint("https://gateway.example"));
        assertEquals("https://gateway.example/responses",ProviderConfiguration.requestEndpoint("https://gateway.example/"));
        assertEquals("https://api.example/v1/responses",ProviderConfiguration.requestEndpoint("https://api.example/v1/"));
        assertEquals("https://api.example/v1/responses",ProviderConfiguration.requestEndpoint("https://api.example/v1/responses"));
        assertEquals("https://api.example/custom/responses",ProviderConfiguration.requestEndpoint("https://api.example/custom/responses/"));
        assertEquals("",ProviderConfiguration.requestEndpoint(""));
    }
    @Test void acceptsBaseUrlsAndCompleteEndpoints() {
        for(String value:new String[]{"https://gateway.example","https://gateway.example/","https://api.example/v1","https://api.example/v1/","https://api.example/v1/responses","https://api.example/custom/responses/"})
            assertDoesNotThrow(()->ProviderController.validateEndpoint(value));
    }
    @Test void rejectsInvalidOrAmbiguousAddresses() {
        for(String value:new String[]{"","http://api.example","https://user:pass@api.example","https://api.example?key=secret","https://api.example/#fragment","https://","not a url"})
            assertEquals("INVALID_PROVIDER_ENDPOINT",assertThrows(ApiError.class,()->ProviderController.validateEndpoint(value)).code);
    }
}
