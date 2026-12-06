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

import static java.util.Optional.ofNullable;

@Service
@RequiredArgsConstructor
public class NextDnsRewriteClient extends AbstractNextDnsApiClient {

    private static final int CLIENT_ERROR = 400;
    private static final String REWRITE_LIMIT_ERROR = "listLimitExceeded";

    public List<RewriteDto> fetchRewrites() {
        return get(path(), MultiRewriteResponse.class)
                .getData();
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
            if (ofNullable(response).map(NextDnsResponse::getErrors).isPresent()) {
                throw new ProfileSetupException("Failed request %s of %s: %s"
                        .formatted(i + 1, rewriteDtos.size(), response.getErrors()));
            }
            Log.progress("Current success progress: " + (i + 1) + "/" + rewriteDtos.size());
        }
        Log.common("\nCompleted");
        return rewriteDtos.size();
    }

    public void deleteRewritesByIds(List<String> ids) {
        callApiForEach(ids, this::deleteRewriteById);
    }

    private static boolean isRewriteLimitExceeded(DnsHttpError dnsHttpError) {
        return dnsHttpError.getCode() == CLIENT_ERROR && dnsHttpError.getReason().contains(REWRITE_LIMIT_ERROR);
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
