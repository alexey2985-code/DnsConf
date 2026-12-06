package com.novibe.dns.next_dns.service;

import com.novibe.common.base_structures.BypassRoute;
import com.novibe.common.exception.ProfileSetupException;
import com.novibe.common.service.ExcludeRedirectCheckService;
import com.novibe.common.util.Log;
import com.novibe.dns.next_dns.http.NextDnsRewriteClient;
import com.novibe.dns.next_dns.http.dto.request.CreateRewriteDto;
import com.novibe.dns.next_dns.http.dto.response.rewrite.RewriteDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static java.util.Objects.nonNull;

@Service
@RequiredArgsConstructor
public class NextDnsRewriteService {

    // NextDNS refuses rewrites of a profile once it holds 500 of them
    static final int REWRITE_LIMIT = 500;

    private final NextDnsRewriteClient nextDnsRewriteClient;
    private final ExcludeRedirectCheckService excludeRedirectCheckService;

    public Map<String, CreateRewriteDto> buildNewRewrites(List<BypassRoute> overrides) {
        List<BypassRoute> ordered = overrides.stream()
                .sorted(Comparator.comparing(BypassRoute::website))
                .toList();
        Map<String, CreateRewriteDto> rewriteDtos = new HashMap<>();
        ordered.forEach(route -> rewriteDtos.putIfAbsent(route.website(), new CreateRewriteDto(route.website(), route.ip())));
        return rewriteDtos;
    }

    /**
     * Frees the space taken by outdated and excluded rewrites and keeps only the requests that fit into the profile.
     * An outdated rewrite is replaced by its new version, so updating it does not grow the profile.
     */
    public List<CreateRewriteDto> cleanupOutdatedAndExcluded(Map<String, CreateRewriteDto> newRewriteRequests) {
        List<RewriteDto> existingRewrites = getExistingRewrites();
        Map<String, List<String>> outdatedIdsByDomain = new HashMap<>();
        List<String> excludedIds = new ArrayList<>();

        for (RewriteDto existingRewrite : existingRewrites) {
            String domain = existingRewrite.name();
            if (excludeRedirectCheckService.shouldExclude(domain)) {
                excludedIds.add(existingRewrite.id());
                newRewriteRequests.remove(domain);
                continue;
            }
            CreateRewriteDto request = newRewriteRequests.get(domain);
            if (nonNull(request) && !request.content().equals(existingRewrite.content())) {
                outdatedIdsByDomain.computeIfAbsent(domain, ignored -> new ArrayList<>()).add(existingRewrite.id());
            } else {
                // the rewrite is already up to date, so it does not have to be saved again
                newRewriteRequests.remove(domain);
            }
        }
        newRewriteRequests.keySet().removeIf(excludeRedirectCheckService::shouldExclude);

        int usedSlots = existingRewrites.size() - excludedIds.size();
        deleteExcluded(usedSlots, excludedIds);
        return keepRewritesThatFitIntoProfile(usedSlots, outdatedIdsByDomain, newRewriteRequests);
    }

    /**
     * NextDNS refuses any rewrite while the profile holds more rewrites than it accepts, so nothing can be saved
     * into such a profile: outdated rewrites keep their old IP and new domains are skipped.
     * Otherwise outdated rewrites are updated and new domains are saved while the profile has room for them.
     */
    private List<CreateRewriteDto> keepRewritesThatFitIntoProfile(int usedSlots, Map<String, List<String>> outdatedIdsByDomain,
                                                                  Map<String, CreateRewriteDto> newRewriteRequests) {
        Set<String> outdatedDomains = new HashSet<>(outdatedIdsByDomain.keySet());
        List<String> newDomains = newRewriteRequests.keySet().stream()
                .filter(domain -> !outdatedDomains.contains(domain))
                .sorted()
                .toList();

        if (usedSlots > REWRITE_LIMIT) {
            Log.warning(("NextDNS keeps at most %s rewrites per profile while the profile already holds %s: no rewrite can be saved. "
                    + "%s domains keep their old IP and %s new domains are skipped. Remove domains from REDIRECT or add them "
                    + "to EXCLUDE_REDIRECT to fit the limit. Skipped new domains: %s")
                    .formatted(REWRITE_LIMIT, usedSlots, outdatedDomains.size(), newDomains.size(), domainList(newDomains)));
            newRewriteRequests.clear();
            return List.of();
        }

        List<String> outdatedIds = outdatedIdsByDomain.values().stream().flatMap(List::stream).toList();
        if (!outdatedIds.isEmpty()) {
            Log.io("Removing %s outdated rewrites from NextDNS".formatted(outdatedIds.size()));
            int removed = nextDnsRewriteClient.deleteRewritesByIds(outdatedIds);
            if (removed < outdatedIds.size()) {
                throw new ProfileSetupException(("NextDNS removed only %s of %s outdated rewrites, so the profile was left as is. "
                        + "Remove domains from REDIRECT or add them to EXCLUDE_REDIRECT to fit the limit.")
                        .formatted(removed, outdatedIds.size()));
            }
        }

        int room = REWRITE_LIMIT - usedSlots;
        List<String> skippedDomains = newDomains.size() > room ? newDomains.subList(room, newDomains.size()) : List.<String>of();
        if (!skippedDomains.isEmpty()) {
            Log.warning(("NextDNS keeps at most %s rewrites per profile: the profile holds %s, so %s rewrites are updated and "
                    + "%s new domains are skipped. Remove domains from REDIRECT or add them to EXCLUDE_REDIRECT to fit the limit. "
                    + "Skipped new domains: %s")
                    .formatted(REWRITE_LIMIT, usedSlots, outdatedIds.size(), skippedDomains.size(), domainList(skippedDomains)));
            skippedDomains.forEach(newRewriteRequests::remove);
        }
        return List.copyOf(newRewriteRequests.values());
    }

    private void deleteExcluded(int usedSlots, List<String> excludedIds) {
        if (excludedIds.isEmpty()) {
            return;
        }
        Log.io("Removing %s excluded rewrites from NextDNS".formatted(excludedIds.size()));
        int removed = nextDnsRewriteClient.deleteRewritesByIds(excludedIds);
        if (removed < excludedIds.size() && usedSlots > REWRITE_LIMIT) {
            throw new ProfileSetupException(("NextDNS removed only %s of %s excluded rewrites: the profile already holds more "
                    + "rewrites than it accepts, so no rewrite can be saved. Remove domains from REDIRECT or add them to "
                    + "EXCLUDE_REDIRECT to fit the limit.").formatted(removed, excludedIds.size()));
        }
    }

    private static String domainList(List<String> domains) {
        if (domains.isEmpty()) {
            return "none";
        }
        String shown = String.join(", ", domains.subList(0, Math.min(10, domains.size())));
        return domains.size() > 10 ? shown + " and %s more".formatted(domains.size() - 10) : shown;
    }

    public List<RewriteDto> getExistingRewrites() {
        Log.io("Fetching existing rewrites from NextDNS");
        return nextDnsRewriteClient.fetchRewrites();
    }

    public void saveRewrites(List<CreateRewriteDto> createRewriteDtos) {
        Log.io("Saving %s new rewrites to NextDNS...".formatted(createRewriteDtos.size()));
        int saved = nextDnsRewriteClient.saveRewrites(createRewriteDtos);
        int skipped = createRewriteDtos.size() - saved;
        if (skipped > 0) {
            Log.warning(("NextDNS keeps at most %s rewrites per profile: %s of %s were saved, %s were skipped. "
                    + "Remove domains from REDIRECT or add them to EXCLUDE_REDIRECT to fit the limit.")
                    .formatted(REWRITE_LIMIT, saved, createRewriteDtos.size(), skipped));
        }
    }

    public void removeAll() {
        Log.io("Fetching existing rewrites from NextDNS");
        List<String> ids = getExistingRewrites().stream().map(RewriteDto::id).toList();
        Log.io("Removing rewrites from NextDNS");
        nextDnsRewriteClient.deleteRewritesByIds(ids);
    }

}
