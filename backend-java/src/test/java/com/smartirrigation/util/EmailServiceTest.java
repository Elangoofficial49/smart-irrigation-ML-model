package com.smartirrigation.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class EmailServiceTest {

    @Test
    void configuredValuePrefersEnvironmentThenDotenvThenDefault() {
        assertEquals("render-host", EmailService.configuredValue(" render-host ", "local-host", "default-host"));
        assertEquals("local-host", EmailService.configuredValue(" ", " local-host ", "default-host"));
        assertEquals("default-host", EmailService.configuredValue(null, null, "default-host"));
    }
}
