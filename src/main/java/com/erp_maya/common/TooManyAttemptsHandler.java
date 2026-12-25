package com.erp_maya.common;

import io.micronaut.context.annotation.Requires;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;

/** Traduce {@link TooManyAttemptsException} a un 429. */
@Produces
@Singleton
@Requires(classes = {TooManyAttemptsException.class, ExceptionHandler.class})
public class TooManyAttemptsHandler
        implements ExceptionHandler<TooManyAttemptsException, HttpResponse<ApiError>> {

    @Override
    public HttpResponse<ApiError> handle(HttpRequest request, TooManyAttemptsException e) {
        return HttpResponse.<ApiError>status(HttpStatus.TOO_MANY_REQUESTS)
                .body(new ApiError(429, "Too Many Requests", e.getMessage()));
    }
}
