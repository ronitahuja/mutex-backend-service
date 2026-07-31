package com.mutex.main;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(properties = "ROOT_DOMAIN=example.net")
@ActiveProfiles("test")
class MainApplicationTests {

    @Autowired
    private Environment environment;

    @Test
    void contextLoads() {
    }

    @Test
    void derivesStandardPublicHostsFromRootDomain() {
        assertEquals(
                "example.net,localhost",
                environment.getProperty("app.tenancy.root-domains"));
        assertEquals(
                "https://{subdomain}.example.net",
                environment.getProperty(
                        "app.tenancy.frontend-base-url-template"));
        assertEquals(
                "http://localhost:3000,http://localhost:5173,"
                        + "http://*.localhost:5173,https://example.net,"
                        + "https://*.example.net",
                environment.getProperty(
                        "app.cors.allowed-origin-patterns"));
        assertEquals(
                "https://api.example.net",
                environment.getProperty("app.public-api-base-url"));
    }

}
