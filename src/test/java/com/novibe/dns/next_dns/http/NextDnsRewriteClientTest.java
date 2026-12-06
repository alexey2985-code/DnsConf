package com.novibe.dns.next_dns.http;

import com.google.gson.Gson;
import com.novibe.common.base_structures.DnsProfile;
import com.novibe.common.exception.DnsHttpError;
import com.novibe.common.exception.ProfileSetupException;
import com.novibe.dns.next_dns.http.dto.request.CreateRewriteDto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NextDnsRewriteClientTest {

    private static final String LIMIT_EXCEEDED_BODY =
            "{\"errors\":[{\"code\":\"listLimitExceeded\",\"list\":\"rewrites\",\"limit\":500}]}";

    @Mock
    private HttpClient httpClient;

    @Spy
    private Gson jsonMapper = new Gson();

    @Spy
    private DnsProfile dnsProfile = DnsProfile.builder().clientId("profile").authSecret("api-key").build();

    @Spy
    @InjectMocks
    private NextDnsRewriteClient nextDnsRewriteClient;

    @Test
    void sendsRequestPerRewrite() throws IOException, InterruptedException {
        doReturn(response(200, "{}")).when(httpClient).send(any(), any());

        int saved = nextDnsRewriteClient.saveRewrites(List.of(
                new CreateRewriteDto("chatgpt.com", "1.2.3.4"),
                new CreateRewriteDto("openai.com", "1.2.3.4")));

        assertEquals(2, saved);
        verify(httpClient, times(2)).send(any(), any());
    }

    @Test
    void stopsSavingWhenRewriteLimitIsReached() throws IOException, InterruptedException {
        doReturn(response(200, "{}"), response(400, LIMIT_EXCEEDED_BODY))
                .when(httpClient).send(any(), any());

        int saved = nextDnsRewriteClient.saveRewrites(List.of(
                new CreateRewriteDto("chatgpt.com", "1.2.3.4"),
                new CreateRewriteDto("openai.com", "1.2.3.4"),
                new CreateRewriteDto("anthropic.com", "1.2.3.4")));

        assertEquals(1, saved);
        verify(httpClient, times(2)).send(any(), any());
    }

    @Test
    void failsOnClientErrorsOtherThanRewriteLimit() throws IOException, InterruptedException {
        doReturn(response(400, "{\"errors\":[{\"code\":\"invalidParameter\"}]}"))
                .when(httpClient).send(any(), any());

        assertThrows(DnsHttpError.class, () -> nextDnsRewriteClient.saveRewrites(List.of(
                new CreateRewriteDto("chatgpt.com", "1.2.3.4"))));

        verify(httpClient, times(1)).send(any(), any());
    }

    @Test
    void failsOnFirstRefusedRewrite() throws IOException, InterruptedException {
        doReturn(response(200, "{\"errors\":[{\"code\":\"conflict\"}]}")).when(httpClient).send(any(), any());

        ProfileSetupException exception = assertThrows(ProfileSetupException.class, () -> nextDnsRewriteClient.saveRewrites(List.of(
                new CreateRewriteDto("chatgpt.com", "1.2.3.4"),
                new CreateRewriteDto("openai.com", "1.2.3.4"))));

        assertTrue(exception.getMessage().startsWith("Failed request 1 of 2"));
        verify(httpClient, times(1)).send(any(), any());
    }

    @Test
    void failsWhenApiRefusesToDeleteRewrite() throws IOException, InterruptedException {
        doReturn(response(200, "{\"errors\":[{\"code\":\"notFound\"}]}")).when(httpClient).send(any(), any());

        assertThrows(ProfileSetupException.class,
                () -> nextDnsRewriteClient.deleteRewritesByIds(List.of("first", "second", "third")));

        verify(httpClient, times(1)).send(any(), any());
    }

    @Test
    void stopsRemovalWhenRewriteLimitIsReached() throws IOException, InterruptedException {
        doReturn(response(400, LIMIT_EXCEEDED_BODY)).when(httpClient).send(any(), any());

        assertEquals(0, nextDnsRewriteClient.deleteRewritesByIds(List.of("first", "second")));
        verify(httpClient, times(1)).send(any(), any());
    }

    @Test
    void retriesRateLimitedRequest() throws IOException, InterruptedException {
        doReturn(Duration.ZERO).when(nextDnsRewriteClient).retryDelay();
        doReturn(response(429, "Rate exceeded"), response(200, "{\"data\":[]}"))
                .when(httpClient).send(any(), any());

        assertEquals(List.of(), nextDnsRewriteClient.fetchRewrites());
        verify(httpClient, times(2)).send(any(), any());
    }

    @Test
    void readsEmptyRewriteListAsNoRewrites() throws IOException, InterruptedException {
        doReturn(response(200, "{\"data\":null}")).when(httpClient).send(any(), any());

        assertEquals(List.of(), nextDnsRewriteClient.fetchRewrites());
    }

    private HttpResponse<String> response(int statusCode, String body) {
        HttpResponse<String> response = mock();
        lenient().when(response.statusCode()).thenReturn(statusCode);
        lenient().when(response.body()).thenReturn(body);
        lenient().when(response.request())
                .thenReturn(HttpRequest.newBuilder(URI.create("https://api.nextdns.test/rewrites")).build());
        return response;
    }
}
