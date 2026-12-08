package com.fuelpriceapi.fuel.web;

import com.fuelpriceapi.fuel.FuelProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Write operations under /api/v1/imports require header X-Import-Key = fuel.importing.api-key.
 * Without a configured key they are only accepted from the local machine (POC default).
 */
@Component
public class ImportKeyInterceptor implements HandlerInterceptor {

    private final String apiKey;

    public ImportKeyInterceptor(FuelProperties properties) {
        String k = properties.importing().apiKey();
        this.apiKey = k == null || k.isBlank() ? null : k;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if ("GET".equalsIgnoreCase(request.getMethod()) || "OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        boolean allowed;
        if (apiKey != null) {
            String given = request.getHeader("X-Import-Key");
            allowed = given != null && MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8),
                    apiKey.getBytes(StandardCharsets.UTF_8));
        } else {
            allowed = isLoopback(request.getRemoteAddr());
        }
        if (!allowed) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN,
                    apiKey != null ? "Invalid X-Import-Key" : "Imports are only allowed from localhost (set FUEL_IMPORT_API_KEY)");
        }
        return allowed;
    }

    private static boolean isLoopback(String address) {
        try {
            return InetAddress.getByName(address).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
