package com.mutex.config;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R2ConfigTest {

    @Test
    void derivesTheCloudflareAccountEndpointAndAutoRegion() {
        try (S3Client client = new R2Config().r2Client(
                "account-id",
                "access-key",
                "secret-key")) {
            assertEquals(
                    URI.create(
                            "https://account-id.r2.cloudflarestorage.com"),
                    client.serviceClientConfiguration()
                            .endpointOverride()
                            .orElseThrow());
            assertEquals(
                    Region.of("auto"),
                    client.serviceClientConfiguration().region());
        }
    }

    @Test
    void usesR2CompatibleRequestEncoding() {
        S3Configuration configuration =
                R2Config.r2ServiceConfiguration();

        assertTrue(configuration.pathStyleAccessEnabled());
        assertFalse(configuration.chunkedEncodingEnabled());
    }
}
