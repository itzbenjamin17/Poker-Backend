package com.pokergame.web;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import tools.jackson.databind.ObjectMapper;

/** Writes a {@link ProblemDetail} answer straight to the servlet response, for the filters that answer early. */
final class ProblemResponses {

    private ProblemResponses() {
        // utility class
    }

    /** Sets the status and the {@code application/problem+json} content type, then writes the problem. */
    static void writeProblem(HttpServletResponse response, ObjectMapper objectMapper, HttpStatus status,
            String detail) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(ProblemDetail.forStatusAndDetail(status, detail)));
    }
}
