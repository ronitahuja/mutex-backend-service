package com.mutex.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;

import java.net.URI;

@Configuration
public class R2Config {

    @Bean(destroyMethod = "close")
    public S3Client r2Client(
            @Value("${cloudflare.r2.account-id}") String accountId,
            @Value("${cloudflare.r2.access-key-id}")
            String accessKeyId,
            @Value("${cloudflare.r2.secret-access-key}")
            String secretAccessKey) {
        String normalizedAccountId = requireValue(
                accountId,
                "cloudflare.r2.account-id");
        AwsBasicCredentials credentials = AwsBasicCredentials.create(
                requireValue(
                        accessKeyId,
                        "cloudflare.r2.access-key-id"),
                requireValue(
                        secretAccessKey,
                        "cloudflare.r2.secret-access-key"));
        String endpoint = "https://"
                + normalizedAccountId
                + ".r2.cloudflarestorage.com";

        S3Configuration serviceConfiguration =
                r2ServiceConfiguration();
        S3ClientBuilder builder = S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .credentialsProvider(
                        StaticCredentialsProvider.create(credentials))
                .region(Region.of("auto"))
                .serviceConfiguration(serviceConfiguration);
        return builder.build();
    }

    static S3Configuration r2ServiceConfiguration() {
        return S3Configuration.builder()
                .pathStyleAccessEnabled(true)
                .chunkedEncodingEnabled(false)
                .build();
    }

    private static String requireValue(
            String value,
            String propertyName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    propertyName + " must be configured");
        }
        return value.trim();
    }
}
