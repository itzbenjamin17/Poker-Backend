package com.pokergame.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** Sends requests Spring refuses before a controller runs; checks how {@link ControllerExceptionHandler} answers. */
@Tag("integration")
class ControllerExceptionHandlerIT extends AbstractControllerSliceIT {

    @Test
    void givenWrongHttpMethod_whenRequested_thenMethodNotAllowedProblem() throws Exception {
        expectProblem(mockMvc.perform(put("/api/room/create")), HttpStatus.METHOD_NOT_ALLOWED,
                "HTTP method not supported for this endpoint");
    }

    @Test
    void givenUnsupportedContentType_whenCreatingARoom_thenUnsupportedMediaTypeProblem() throws Exception {
        expectProblem(mockMvc.perform(post("/api/room/create")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("roomName=Friday")),
                HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Content-Type not supported");
    }

    @Test
    void givenUnacceptableAcceptHeader_whenReadingARoom_thenNotAcceptableWithAnEmptyBody() throws Exception {
        TokenResponse host = createRoom(uniqueName("Accept"), HOST);

        mockMvc.perform(get("/api/room/{roomId}", host.roomId())
                        .header("Authorization", bearer(host))
                        .accept(MediaType.IMAGE_PNG))
                .andExpect(status().isNotAcceptable())
                .andExpect(content().string(""));
    }

    @Test
    void givenPathNothingServes_whenRequested_thenNotFoundWithAnEmptyBody() throws Exception {
        TokenResponse host = createRoom(uniqueName("Missing"), HOST);

        mockMvc.perform(get("/api/no-such-route").header("Authorization", bearer(host)))
                .andExpect(status().isNotFound())
                .andExpect(content().string(""));
    }
}
