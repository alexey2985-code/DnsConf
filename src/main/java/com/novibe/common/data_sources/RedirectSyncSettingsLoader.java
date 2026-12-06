package com.novibe.common.data_sources;

import com.novibe.common.config.EnvironmentVariables;
import com.novibe.common.util.EnvParser;
import org.springframework.stereotype.Service;

/**
 * When enabled, rewrites that are not provided in REDIRECT are removed from the profile.
 * It frees the space taken by rules that the current list does not use anymore.
 */
@Service
public class RedirectSyncSettingsLoader {

    public boolean isFullSyncEnabled() {
        return EnvParser.isTrue(EnvironmentVariables.REDIRECT_FULL_SYNC);
    }
}
