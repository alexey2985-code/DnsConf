package com.novibe.dns.next_dns.http;

import com.novibe.common.exception.DnsHttpError;
import com.novibe.common.exception.ProfileSetupException;
import com.novibe.common.util.Log;
import com.novibe.dns.next_dns.http.dto.request.CreateRewriteDto;
import com.novibe.dns.next_dns.http.dto.response.NextDnsResponse;
import com.novibe.dns.next_dns.http.dto.response.rewrite.MultiRewriteResponse;
import com.novibe.dns.next_dns.http.dto.response.rewrite.RewriteDto;
import com.novibe.dns.next_dns.http.dto.response.rewrite.SingleRewriteResponse;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.util.List;

import static java.util.Objects.nonNull;
import static java.util.Optional.ofNullable;

@Service
@RequiredArgsConstructor
public class NextDnsRewriteClient extends AbstractNextDnsApiClient {

    private static final String REWRITE_LIMIT_ERROR = "listLimitExceeded";

    public List<RewriteDto> fetchRewrites() {
        List<RewriteDto> rewrites = get(path(), MultiRewriteResponse.class).getData();
        return nonNull(rewrites) ? rewrites : List.of();
    }

    /**
     * NextDNS keeps at most 500 rewrites per profile, so saving stops on the first refused rewrite.
     *
     * @return amount of saved rewrites; the rest did not fit into the profile
     */
    public int saveRewrites(List<CreateRewriteDto> rewriteDtos) {
        for (int i = 0; i < rewriteDtos.size(); i++) {
            SingleRewriteResponse response;
            try {
                response = saveRewrite(rewriteDtos.get(i));
            } catch (DnsHttpError dnsHttpError) {
                if (isRewriteLimitExceeded(dnsHttpError)) {
                    Log.common("\nRewrite limit reached");
                    return i;
                }
                throw dnsHttpError;
            }
            checkResponse(response, i + 1, rewriteDtos.size());
            Log.progress("Current success progress: " + (i + 1) + "/" + rewriteDtos.size());
        }
        Log.common("\nCompleted");
        return rewriteDtos.size();
    }

    /** @return amount of removed rewrites */
    public int deleteRewritesByIds(List<String> ids) {
        int removed = 0;
        for (int i = 0; i < ids.size(); i++) {
            SingleRewriteResponse response;
            try {
                response = deleteRewriteById(ids.get(i));
            } catch (DnsHttpError dnsHttpError) {
                if (isRewriteLimitExceeded(dnsHttpError)) {
                    Log.common("\nRewrite limit reached");
                    return removed;
                }
                throw dnsHttpError;
            }
            checkResponse(response, i + 1, ids.size());
            Log.progress("Current removal progress: " + (i + 1) + "/" + ids.size());
            removed++;
        }
        Log.common("\nCompleted");
        return removed;
    }

    private static boolean isRewriteLimitExceeded(DnsHttpError dnsHttpError) {
        return dnsHttpError.isClientError() && dnsHttpError.getReason().contains(REWRITE_LIMIT_ERROR);
    }

    private static void checkResponse(@Nullable NextDnsResponse<?> response, int position, int total) {
        if (ofNullable(response).map(NextDnsResponse::getErrors).isPresent()) {
            throw new ProfileSetupException("Failed request %s of %s: %s"
                    .formatted(position, total, response.getErrors()));
        }
    }

    private SingleRewriteResponse saveRewrite(CreateRewriteDto rewriteDto) {
        return post(path(), rewriteDto, SingleRewriteResponse.class);
    }

    private @Nullable SingleRewriteResponse deleteRewriteById(String id) {
        return delete(path() + "/" + id, SingleRewriteResponse.class);
    }

    @Override
    protected String path() {
        return "/rewrites";
    }

}
