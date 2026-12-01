package com.innowise.order_service.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
public class UserServiceConfig {

    @Bean
    public RestClient userServiceRestClient(RestClient.Builder builder,
                                           @Value("${services.user-url}") String url,
                                           @Value("${services.user-connect-timeout}") Duration connectTimeout,
                                           @Value("${services.user-read-timeout}") Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(readTimeout);
        return builder.baseUrl(url).requestFactory(factory).build();
    }
}
