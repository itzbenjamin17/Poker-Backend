package com.pokergame.web;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;

/**
 * The body of {@code POST /api/room/join}, checked with Bean Validation before the controller runs.
 *
 * @param password null when blank or left out
 */
public record JoinRoomRequest(
        @NotBlank(message = "Room name is required")
        @Size(max = 50, message = "Room name must be 50 characters or less")
        @Pattern(regexp = "^[^\\p{Cntrl}]*$", message = "Room name cannot contain control characters")
        @Pattern(regexp = "^[^\\p{Cf}]*$", message = "Input contains illegal format characters.")
        @Pattern(regexp = "^((?!<[^>]*>).)*$", message = "Input contains illegal HTML tags.")
        String roomName,

        @NotBlank(message = "Player name is required")
        @Size(max = 30, message = "Player name must be 30 characters or less")
        @Pattern(regexp = "^[^\\p{Cntrl}]*$", message = "Player name cannot contain control characters")
        @Pattern(regexp = "^[^\\p{Cf}]*$", message = "Input contains illegal format characters.")
        @Pattern(regexp = "^((?!<[^>]*>).)*$", message = "Input contains illegal HTML tags.")
        String playerName,

        @Size(max = 50, message = "Password must be 50 characters or less")
        @Pattern(regexp = "^[^\\p{Cntrl}]*$", message = "Password cannot contain control characters")
        String password) {

    /** Turns a blank password into none. */
    public JoinRoomRequest {
        password = (password != null && password.trim().isEmpty()) ? null : password;
    }

    /** Tells whether the whole password fits BCrypt's 72-byte limit. */
    @JsonIgnore
    @AssertTrue(message = "Password must be at most 72 UTF-8 bytes.")
    public boolean isPasswordWithinByteLimit() {
        // BCrypt reads at most 72 bytes; a longer password would be cut without telling anyone.
        return password == null || password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    /** Says whether there is a password, never what it is. */
    @Override
    public String toString() {
        return "JoinRoomRequest{"
                + "roomName='" + roomName + '\''
                + ", playerName='" + playerName + '\''
                + ", hasPassword=" + (password != null)
                + '}';
    }
}
