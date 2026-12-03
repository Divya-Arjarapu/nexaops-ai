package com.nexaops.backend.observability;

import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.MDC;
import org.springframework.http.client.ClientHttpRequestInterceptor;

/** Request/correlation ID helpers shared by the servlet filter, background jobs and outbound clients. */
public final class RequestCorrelation {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "requestId";
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9._:-]{8,64}");

    private RequestCorrelation() {
    }

    /** Accepts a caller-supplied ID only when it is short and contains no characters that could forge logs. */
    public static String acceptOrCreate(String candidate) {
        return candidate != null && SAFE_ID.matcher(candidate).matches() ? candidate : UUID.randomUUID().toString();
    }

    public static String currentRequestId() {
        return MDC.get(MDC_KEY);
    }

    /** Propagates the current request ID to the AI service so one request can be traced across services. */
    public static ClientHttpRequestInterceptor propagatingInterceptor() {
        return (request, body, execution) -> {
            String requestId = currentRequestId();
            if (requestId != null) request.getHeaders().set(HEADER, requestId);
            return execution.execute(request, body);
        };
    }
}
