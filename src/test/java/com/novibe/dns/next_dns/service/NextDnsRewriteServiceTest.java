package com.novibe.dns.next_dns.service;

import com.novibe.common.base_structures.BypassRoute;
import com.novibe.common.data_sources.RedirectSyncSettingsLoader;
import com.novibe.common.exception.ProfileSetupException;
import com.novibe.common.service.ExcludeRedirectCheckService;
import com.novibe.dns.next_dns.http.NextDnsRewriteClient;
import com.novibe.dns.next_dns.http.dto.request.CreateRewriteDto;
import com.novibe.dns.next_dns.http.dto.response.rewrite.RewriteDto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class NextDnsRewriteServiceTest {

    @Mock
    private NextDnsRewriteClient nextDnsRewriteClient;

    @Mock
    private ExcludeRedirectCheckService excludeRedirectCheckService;

    @Mock
    private RedirectSyncSettingsLoader redirectSyncSettingsLoader;

    @InjectMocks
    private NextDnsRewriteService nextDnsRewriteService;

    @Test
    void doesNotFailWhenRewritesDoNotFitIntoProfile() {
        when(nextDnsRewriteClient.saveRewrites(anyList())).thenReturn(1);

        nextDnsRewriteService.saveRewrites(List.of(
                new CreateRewriteDto("chatgpt.com", "1.2.3.4"),
                new CreateRewriteDto("openai.com", "1.2.3.4")));
    }

    @Test
    void keepsFirstRouteOfEachDomain() {
        Map<String, CreateRewriteDto> rewrites = nextDnsRewriteService.buildNewRewrites(List.of(
                new BypassRoute("1.1.1.1", "b.com"),
                new BypassRoute("2.2.2.2", "a.com"),
                new BypassRoute("3.3.3.3", "b.com")));

        assertEquals(List.of("a.com", "b.com"), new ArrayList<>(rewrites.keySet()));
        assertEquals("1.1.1.1", rewrites.get("b.com").content());
    }

    @Test
    void updatesOutdatedRewriteAndKeepsDomainsThatFitIntoProfile() {
        when(nextDnsRewriteClient.fetchRewrites()).thenReturn(profileOf(480, new RewriteDto("old-id", "chatgpt.com", "1.1.1.1")));
        when(nextDnsRewriteClient.deleteRewritesByIds(List.of("old-id"))).thenReturn(1);

        Map<String, CreateRewriteDto> requests = requests(99, new CreateRewriteDto("chatgpt.com", "9.9.9.9"));
        List<CreateRewriteDto> toSave = nextDnsRewriteService.cleanupOutdatedAndExcluded(requests);

        assertTrue(toSave.stream().anyMatch(dto -> dto.name().equals("chatgpt.com")));
        assertEquals(20, toSave.size());
        assertFalse(toSave.stream().anyMatch(dto -> dto.name().equals("domain98.com")));
        verify(nextDnsRewriteClient).deleteRewritesByIds(List.of("old-id"));
    }

    @Test
    void skipsNewDomainsWhenProfileHasNoRoom() {
        when(nextDnsRewriteClient.fetchRewrites()).thenReturn(profileOf(500));

        Map<String, CreateRewriteDto> requests = requests(3, new CreateRewriteDto("new.com", "9.9.9.9"));
        List<CreateRewriteDto> toSave = nextDnsRewriteService.cleanupOutdatedAndExcluded(requests);

        assertTrue(toSave.isEmpty());
        verify(nextDnsRewriteClient, never()).deleteRewritesByIds(anyList());
    }

    @Test
    void savesNothingWhenProfileAlreadyHoldsTooManyRewrites() {
        when(nextDnsRewriteClient.fetchRewrites()).thenReturn(profileOf(600, new RewriteDto("old-id", "chatgpt.com", "1.1.1.1")));

        Map<String, CreateRewriteDto> requests = requests(3, new CreateRewriteDto("chatgpt.com", "9.9.9.9"));
        List<CreateRewriteDto> toSave = nextDnsRewriteService.cleanupOutdatedAndExcluded(requests);

        assertTrue(toSave.isEmpty());
        // an outdated rewrite is not removed, otherwise its old redirect would be lost
        verify(nextDnsRewriteClient, never()).deleteRewritesByIds(anyList());
    }

    @Test
    void failsWhenOutdatedRewritesCannotBeRemoved() {
        when(nextDnsRewriteClient.fetchRewrites()).thenReturn(profileOf(499, new RewriteDto("old-id", "chatgpt.com", "1.1.1.1")));
        when(nextDnsRewriteClient.deleteRewritesByIds(List.of("old-id"))).thenReturn(0);

        Map<String, CreateRewriteDto> requests = new HashMap<>();
        requests.put("chatgpt.com", new CreateRewriteDto("chatgpt.com", "9.9.9.9"));

        ProfileSetupException exception = assertThrows(ProfileSetupException.class,
                () -> nextDnsRewriteService.cleanupOutdatedAndExcluded(requests));

        assertTrue(exception.getMessage().contains("removed only 0 of 1"));
    }

    @Test
    void removesExcludedRewritesToFreeTheSpace() {
        when(excludeRedirectCheckService.shouldExclude("skipped.com")).thenReturn(true);
        when(nextDnsRewriteClient.fetchRewrites()).thenReturn(profileOf(499, new RewriteDto("skipped-id", "skipped.com", "1.1.1.1")));
        when(nextDnsRewriteClient.deleteRewritesByIds(List.of("skipped-id"))).thenReturn(1);

        Map<String, CreateRewriteDto> requests = requests(1, new CreateRewriteDto("skipped.com", "9.9.9.9"));
        List<CreateRewriteDto> toSave = nextDnsRewriteService.cleanupOutdatedAndExcluded(requests);

        assertEquals(List.of("domain0.com"), toSave.stream().map(CreateRewriteDto::name).toList());
        verify(nextDnsRewriteClient).deleteRewritesByIds(List.of("skipped-id"));
    }

    @Test
    void removesRewritesThatAreNotListedInRedirectWhenFullSyncIsEnabled() {
        when(redirectSyncSettingsLoader.isFullSyncEnabled()).thenReturn(true);
        List<RewriteDto> existing = List.of(
                new RewriteDto("stale-1", "old.com", "1.1.1.1"),
                new RewriteDto("stale-2", "gone.com", "1.1.1.1"));
        when(nextDnsRewriteClient.fetchRewrites()).thenReturn(existing);
        when(nextDnsRewriteClient.deleteRewritesByIds(List.of("stale-1", "stale-2"))).thenReturn(2);

        Map<String, CreateRewriteDto> requests = requests(2);
        List<CreateRewriteDto> toSave = nextDnsRewriteService.cleanupOutdatedAndExcluded(requests);

        assertEquals(2, toSave.size());
        verify(nextDnsRewriteClient).deleteRewritesByIds(List.of("stale-1", "stale-2"));
    }

    @Test
    void keepsRewritesThatAreNotListedInRedirectWhenFullSyncIsDisabled() {
        when(nextDnsRewriteClient.fetchRewrites()).thenReturn(List.of(new RewriteDto("manual-id", "old.com", "1.1.1.1")));

        Map<String, CreateRewriteDto> requests = requests(1);
        nextDnsRewriteService.cleanupOutdatedAndExcluded(requests);

        verify(nextDnsRewriteClient, never()).deleteRewritesByIds(anyList());
    }

    private static Map<String, CreateRewriteDto> requests(int newDomains, CreateRewriteDto... extra) {
        Map<String, CreateRewriteDto> requests = new HashMap<>();
        for (int i = 0; i < newDomains; i++) {
            String domain = "domain%s.com".formatted(i);
            requests.put(domain, new CreateRewriteDto(domain, "8.8.8.8"));
        }
        for (CreateRewriteDto dto : extra) {
            requests.put(dto.name(), dto);
        }
        return requests;
    }

    private static List<RewriteDto> profileOf(int amount, RewriteDto... extra) {
        List<RewriteDto> rewrites = new ArrayList<>();
        for (int i = 0; i < amount; i++) {
            String domain = "existing%s.com".formatted(i);
            rewrites.add(new RewriteDto("id-" + i, domain, "7.7.7.7"));
        }
        rewrites.addAll(List.of(extra));
        return rewrites;
    }
}
