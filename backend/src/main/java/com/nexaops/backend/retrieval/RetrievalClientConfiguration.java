package com.nexaops.backend.retrieval;

import java.net.http.HttpClient;
import java.time.Duration;

import com.nexaops.backend.integration.InternalJwtSigner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class RetrievalClientConfiguration {

    @Bean
    RestClient retrievalRestClient(
            @Value("${nexaops.ai-service.base-url}") String baseUrl,
            @Value("${nexaops.ai-service.connect-timeout}") Duration connectTimeout,
            @Value("${nexaops.ai-service.retrieval-read-timeout}") Duration readTimeout,
            InternalJwtSigner tokenSigner
    ) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    request.getHeaders().setBearerAuth(tokenSigner.tokenForCurrentRequest("retrieval:search"));
                    return execution.execute(request, body);
                })
                .requestInterceptor(com.nexaops.backend.observability.RequestCorrelation.propagatingInterceptor())
                .build();
    }

    @Bean
    RestClient ragRestClient(
            @Value("${nexaops.ai-service.base-url}") String baseUrl,
            @Value("${nexaops.ai-service.connect-timeout}") Duration connectTimeout,
            @Value("${nexaops.ai-service.rag-read-timeout:300s}") Duration readTimeout,
            InternalJwtSigner tokenSigner
    ) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    request.getHeaders().setBearerAuth(tokenSigner.tokenForCurrentRequest("rag:answer"));
                    return execution.execute(request, body);
                })
                .requestInterceptor(com.nexaops.backend.observability.RequestCorrelation.propagatingInterceptor())
                .build();
    }
}
