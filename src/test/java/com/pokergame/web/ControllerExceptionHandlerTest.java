package com.pokergame.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * Checks the answers of {@link ControllerExceptionHandler} for failures no request can cause on purpose; the ones a
 * request can cause are in {@link ControllerExceptionHandlerIT}.
 */
@Tag("unit")
class ControllerExceptionHandlerTest {

    private static final String SECRET = "policy rule 7 for jdbc:postgres://admin:hunter2@db";

    private final ControllerExceptionHandler handler = new ControllerExceptionHandler();

    @Test
    void givenSecurityException_whenHandled_thenForbiddenWithoutThePolicyDetails() {
        expectProblem(handler.handleSecurityException(new SecurityException(SECRET)), HttpStatus.FORBIDDEN,
                "Access denied");
    }

    @Test
    void givenIllegalArgument_whenHandled_thenBadRequestWithoutTheArgumentDetails() {
        expectProblem(handler.handleIllegalArgument(new IllegalArgumentException(SECRET)), HttpStatus.BAD_REQUEST,
                "Invalid request");
    }

    @Test
    void givenUnexpectedRuntimeException_whenHandled_thenServerErrorWithoutLeakingDetail() {
        expectProblem(handler.handleException(new RuntimeException(SECRET)), HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected error occurred");
    }

    @Test
    void givenIllegalState_whenHandled_thenServerErrorWithoutLeakingTheInvariant() {
        expectProblem(handler.handleException(new IllegalStateException(SECRET)), HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected error occurred");
    }

    private static void expectProblem(ResponseEntity<ProblemDetail> response, HttpStatus status, String detail) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(status.value());
        assertThat(response.getBody().getDetail()).isEqualTo(detail).doesNotContain("hunter2");
    }
}
