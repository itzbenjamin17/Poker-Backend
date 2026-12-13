package com.pokergame.web;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.pokergame.room.RoomConfig;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;

/**
 * The body of {@code POST /api/room/create}, checked with Bean Validation before the controller runs.
 *
 * @param playerName the host's name
 * @param password   null when blank or left out
 */
public record CreateRoomRequest(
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

        @NotNull
        @Min(value = RoomConfig.MIN_PLAYERS, message = "Minimum 2 players required")
        @Max(value = RoomConfig.MAX_PLAYERS, message = "Maximum 10 players allowed")
        Integer maxPlayers,

        @NotNull
        @Min(value = RoomConfig.MIN_SMALL_BLIND, message = "Small blind must be at least 1")
        @Max(value = 10000, message = "Small blind cannot exceed 10,000")
        Integer smallBlind,

        @NotNull
        @Min(value = 2, message = "Big blind must be at least 2")
        @Max(value = 20000, message = "Big blind cannot exceed 20,000")
        Integer bigBlind,

        @NotNull
        @Min(value = 20, message = "Buy-in must be at least 20")
        @Max(value = 1000000, message = "Buy-in cannot exceed 1,000,000")
        Integer buyIn,

        @Size(max = 50, message = "Password must be 50 characters or less")
        @Pattern(regexp = "^[^\\p{Cntrl}]*$", message = "Password cannot contain control characters")
        String password) {

    /** Turns a blank password into none. */
    public CreateRoomRequest {
        password = (password != null && password.trim().isEmpty()) ? null : password;
    }

    /** Tells whether the whole password fits BCrypt's 72-byte limit. */
    @JsonIgnore
    @AssertTrue(message = "Password must be at most 72 UTF-8 bytes.")
    public boolean isPasswordWithinByteLimit() {
        // BCrypt reads at most 72 bytes; a longer password would be cut without telling anyone.
        return password == null || password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    /** Tells whether the big blind is at least twice the small blind; true when either is missing. */
    @JsonIgnore
    @AssertTrue(message = "Big blind must be at least twice the small blind.")
    public boolean isBigBlindAtLeastTwiceSmallBlind() {
        return smallBlind == null || bigBlind == null || bigBlind >= (long) RoomConfig.BIG_BLIND_MULTIPLE * smallBlind;
    }

    /** Tells whether the buy-in covers at least one big blind; true when either is missing. */
    @JsonIgnore
    @AssertTrue(message = "Buy-in must be at least the big blind amount.")
    public boolean isBuyInAtLeastBigBlind() {
        return bigBlind == null || buyIn == null || buyIn >= bigBlind;
    }

    /** Tells whether the room is to have a password. */
    @JsonIgnore
    public boolean hasPassword() {
        return password != null;
    }

    /** Says whether there is a password, never what it is. */
    @Override
    public String toString() {
        return "CreateRoomRequest{"
                + "roomName='" + roomName + '\''
                + ", playerName='" + playerName + '\''
                + ", maxPlayers=" + maxPlayers
                + ", smallBlind=" + smallBlind
                + ", bigBlind=" + bigBlind
                + ", buyIn=" + buyIn
                + ", hasPassword=" + hasPassword()
                + '}';
    }
}
