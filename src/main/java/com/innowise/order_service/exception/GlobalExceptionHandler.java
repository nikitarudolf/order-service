package com.innowise.order_service.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    @Override
    @Nullable
    protected ResponseEntity<Object> handleMethodArgumentNotValid(@NonNull MethodArgumentNotValidException ex,
                                                                  @NonNull HttpHeaders headers,
                                                                  @NonNull HttpStatusCode status,
                                                                  @NonNull WebRequest request) {
        ProblemDetail problem = validationProblem(status, ex.getBindingResult().getFieldErrors().stream());
        return handleExceptionInternal(ex, problem, headers, status, request);
    }

    @Override
    @Nullable
    protected ResponseEntity<Object> handleHandlerMethodValidationException(@NonNull HandlerMethodValidationException ex,
                                                                              @NonNull HttpHeaders headers,
                                                                              @NonNull HttpStatusCode status,
                                                                              @NonNull WebRequest request) {
        var beanErrors = ex.getBeanResults();
        if (ex.isForReturnValue() || beanErrors.isEmpty()) {
            return super.handleHandlerMethodValidationException(ex, headers, status, request);
        }
        ProblemDetail problem = validationProblem(status, beanErrors.stream()
                .flatMap(errors -> errors.getFieldErrors().stream()));
        return handleExceptionInternal(ex, problem, headers, status, request);
    }

    @ExceptionHandler({OrderNotFoundException.class, ItemNotFoundException.class, UserProfileNotFoundException.class})
    public ResponseEntity<ProblemDetail> handleNotFound(RuntimeException ex) {
        return problemResponse(HttpStatus.NOT_FOUND, ex);
    }

    @ExceptionHandler({OrderAccessDeniedException.class, InactiveBuyerException.class, UserServiceAccessDeniedException.class})
    public ResponseEntity<ProblemDetail> handleAccessDenied(RuntimeException ex) {
        return problemResponse(HttpStatus.FORBIDDEN, ex);
    }

    @ExceptionHandler(OrderValidationException.class)
    public ResponseEntity<ProblemDetail> handleOrderValidation(OrderValidationException ex) {
        return problemResponse(HttpStatus.BAD_REQUEST, ex);
    }

    @ExceptionHandler(OrderConflictException.class)
    public ResponseEntity<ProblemDetail> handleOrderConflict(OrderConflictException ex) {
        return problemResponse(HttpStatus.CONFLICT, ex);
    }

    @ExceptionHandler(UserServiceUnauthorizedException.class)
    public ResponseEntity<ProblemDetail> handleUserServiceUnauthorized(UserServiceUnauthorizedException ex) {
        return problemResponse(HttpStatus.UNAUTHORIZED, ex);
    }

    @ExceptionHandler(UserServiceUnavailableException.class)
    public ResponseEntity<ProblemDetail> handleUserServiceUnavailable(UserServiceUnavailableException ex) {
        return problemResponse(HttpStatus.SERVICE_UNAVAILABLE, ex);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpectedError(Exception ex) {
        log.error("Unexpected error while handling an order request", ex);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "Unexpected server error");
        return ResponseEntity.internalServerError().body(problem);
    }

    private ResponseEntity<ProblemDetail> problemResponse(HttpStatus status, RuntimeException ex) {
        return ResponseEntity.status(status).body(ProblemDetail.forStatusAndDetail(status, ex.getMessage()));
    }

    private ProblemDetail validationProblem(HttpStatusCode status, Stream<FieldError> fieldErrors) {
        Map<String, String> errors = new LinkedHashMap<>();
        fieldErrors.forEach(error -> errors.putIfAbsent(error.getField(), error.getDefaultMessage()));
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, "Validation failed");
        problem.setProperty("errors", errors);
        return problem;
    }
}
