package com.innowise.order_service.client;

import com.innowise.order_service.dto.UserInfo;
import com.innowise.order_service.exception.UserProfileNotFoundException;
import com.innowise.order_service.exception.UserServiceAccessDeniedException;
import com.innowise.order_service.exception.UserServiceUnauthorizedException;
import com.innowise.order_service.exception.UserServiceUnavailableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
@RequiredArgsConstructor
public class UserServiceClient {

    private static final String USERS_BY_EMAIL_PATH = "/api/v1/users/by-email";

    private final RestClient userServiceRestClient;

    @CircuitBreaker(name = "userService", fallbackMethod = "getByEmailFallback")
    public UserInfo getByEmail(String email, String token) {
        UserInfo user = userServiceRestClient.get()
                .uri(builder -> builder.path(USERS_BY_EMAIL_PATH)
                        .queryParam("email", "{email}").build(email))
                .headers(headers -> headers.setBearerAuth(token))
                .retrieve()
                .body(UserInfo.class);
        if (user == null || user.id() == null) {
            throw new RestClientException("User Service returned an incomplete profile");
        }
        return user;
    }

    private UserInfo getByEmailFallback(RestClientException ex) {
        throw switch (ex) {
            case HttpClientErrorException.Unauthorized error -> new UserServiceUnauthorizedException(error);
            case HttpClientErrorException.Forbidden error -> new UserServiceAccessDeniedException(error);
            case HttpClientErrorException.NotFound error -> new UserProfileNotFoundException(error);
            default -> new UserServiceUnavailableException(ex);
        };
    }

    private UserInfo getByEmailFallback(CallNotPermittedException ex) {
        throw new UserServiceUnavailableException(ex);
    }
}
