package com.copilot.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String CORRELATION_ID_HEADER = "X-Correlation-Id";
    public static final String CORRELATION_ID_MDC_KEY = "correlationId";
    public static final String CORRELATION_ID_ATTRIBUTE = CorrelationIdFilter.class.getName() + ".CORRELATION_ID";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String correlationId = resolveCorrelationId(request.getHeader(CORRELATION_ID_HEADER));
        request.setAttribute(CORRELATION_ID_ATTRIBUTE, correlationId);
        response.setHeader(CORRELATION_ID_HEADER, correlationId);
        MDC.put(CORRELATION_ID_MDC_KEY, correlationId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(CORRELATION_ID_MDC_KEY);
        }
    }

    public static String currentCorrelationId(@Nullable HttpServletRequest request) {
        if (request != null) {
            Object attr = request.getAttribute(CORRELATION_ID_ATTRIBUTE);
            if (attr instanceof String id && !id.isBlank()) {
                return id;
            }
        }
        String mdc = MDC.get(CORRELATION_ID_MDC_KEY);
        return (mdc != null && !mdc.isBlank()) ? mdc : UUID.randomUUID().toString();
    }

    private String resolveCorrelationId(@Nullable String headerValue) {
        if (headerValue != null && !headerValue.isBlank() && headerValue.length() <= 64) {
            return headerValue.trim();
        }
        return UUID.randomUUID().toString();
    }
}
