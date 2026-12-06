package com.novibe.dns.next_dns.service;

import com.novibe.common.service.ExcludeRedirectCheckService;
import com.novibe.dns.next_dns.http.NextDnsRewriteClient;
import com.novibe.dns.next_dns.http.dto.request.CreateRewriteDto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NextDnsRewriteServiceTest {

    @Mock
    private NextDnsRewriteClient nextDnsRewriteClient;

    @Mock
    private ExcludeRedirectCheckService excludeRedirectCheckService;

    @InjectMocks
    private NextDnsRewriteService nextDnsRewriteService;

    @Test
    void doesNotFailWhenRewritesDoNotFitIntoProfile() {
        when(nextDnsRewriteClient.saveRewrites(anyList())).thenReturn(1);

        assertDoesNotThrow(() -> nextDnsRewriteService.saveRewrites(List.of(
                new CreateRewriteDto("chatgpt.com", "1.2.3.4"),
                new CreateRewriteDto("openai.com", "1.2.3.4"))));
    }
}
