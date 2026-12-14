package com.pokergame.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Checks {@link CreateRoomRequest} with Bean Validation, as Spring does before the controller runs. */
@Tag("unit")
class CreateRoomRequestTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();

    @AfterAll
    static void closeFactory() {
        FACTORY.close();
    }

    @Test
    void givenValidRequestWithAPassword_whenValidated_thenNoViolations() {
        assertThat(validate(new CreateRoomRequest("Friday Night", "Alice", 6, 10, 20, 1000, "secret"))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "   "})
    void givenBlankPassword_whenCreated_thenThereIsNoPassword(String password) {
        CreateRoomRequest request = new CreateRoomRequest("Room", "Alice", 6, 10, 20, 1000, password);

        assertThat(request.password()).isNull();
        assertThat(request.hasPassword()).isFalse();
    }

    @Test
    void givenPasswordWithSurroundingSpaces_whenCreated_thenTheSpacesAreKept() {
        assertThat(new CreateRoomRequest("Room", "Alice", 6, 10, 20, 1000, " secret ").password())
                .isEqualTo(" secret ");
    }

    @Test
    void givenMultiBytePasswordOver72BytesButUnder50Characters_whenValidated_thenRejected() {
        String password = "é".repeat(37);

        assertThat(validate(new CreateRoomRequest("Room", "Alice", 6, 10, 20, 1000, password)))
                .containsExactly("Password must be at most 72 UTF-8 bytes.");
    }

    static Stream<String> passwordsWithinTheLimits() {
        return Stream.of(null, "", " padded ", "p".repeat(50), "é".repeat(36));
    }

    @ParameterizedTest
    @MethodSource("passwordsWithinTheLimits")
    void givenPasswordAtOrInsideTheLimits_whenValidated_thenAccepted(String password) {
        assertThat(validate(new CreateRoomRequest("Room", "Alice", 6, 10, 20, 1000, password))).isEmpty();
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of(new CreateRoomRequest(" ", "Alice", 6, 10, 20, 1000, null), "Room name is required"),
                Arguments.of(new CreateRoomRequest("R".repeat(51), "Alice", 6, 10, 20, 1000, null),
                        "Room name must be 50 characters or less"),
                Arguments.of(new CreateRoomRequest("Room\u0007", "Alice", 6, 10, 20, 1000, null),
                        "Room name cannot contain control characters"),
                Arguments.of(new CreateRoomRequest("Room\u200B", "Alice", 6, 10, 20, 1000, null),
                        "Input contains illegal format characters."),
                Arguments.of(new CreateRoomRequest("Room", "Al\u202Eice", 6, 10, 20, 1000, null),
                        "Input contains illegal format characters."),
                Arguments.of(new CreateRoomRequest("Room", "<b>Alice</b>", 6, 10, 20, 1000, null),
                        "Input contains illegal HTML tags."),
                Arguments.of(new CreateRoomRequest("Room", "A".repeat(31), 6, 10, 20, 1000, null),
                        "Player name must be 30 characters or less"),
                Arguments.of(new CreateRoomRequest("Room", "Alice", 1, 10, 20, 1000, null),
                        "Minimum 2 players required"),
                Arguments.of(new CreateRoomRequest("Room", "Alice", 11, 10, 20, 1000, null),
                        "Maximum 10 players allowed"),
                Arguments.of(new CreateRoomRequest("Room", "Alice", 6, 0, 20, 1000, null),
                        "Small blind must be at least 1"),
                Arguments.of(new CreateRoomRequest("Room", "Alice", 6, 10, 15, 1000, null),
                        "Big blind must be at least twice the small blind."),
                Arguments.of(new CreateRoomRequest("Room", "Alice", 6, 50, 100, 50, null),
                        "Buy-in must be at least the big blind amount."),
                Arguments.of(new CreateRoomRequest("Room", "Alice", 6, 5, 10, 19, null), "Buy-in must be at least 20"),
                Arguments.of(new CreateRoomRequest("Room", "Alice", 6, 10, 20, 1_000_001, null),
                        "Buy-in cannot exceed 1,000,000"),
                Arguments.of(new CreateRoomRequest("Room", "Alice", 6, 10, 20_001, 1_000_000, null),
                        "Big blind cannot exceed 20,000"),
                Arguments.of(new CreateRoomRequest("Room", "Alice", 6, 10, 20, 1000, "p".repeat(51)),
                        "Password must be 50 characters or less"),
                Arguments.of(new CreateRoomRequest("Room", "Alice", 6, 10, 20, 1000, " " + "p".repeat(50)),
                        "Password must be 50 characters or less"),
                Arguments.of(new CreateRoomRequest("Room", "Alice", 6, 10, 20, 1000, "pass\u0000word"),
                        "Password cannot contain control characters"));
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void givenInvalidField_whenValidated_thenRejectedWithItsMessage(CreateRoomRequest request, String message) {
        assertThat(validate(request)).containsExactly(message);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Zoë", "李雷", "O'Brien & Co.", "a < b", "x > y", "Big-Blind_99!"})
    void givenOrdinaryNameWithUnicodeOrPunctuation_whenValidated_thenAccepted(String name) {
        assertThat(validate(new CreateRoomRequest(name, name, 6, 10, 20, 1000, null))).isEmpty();
    }

    @Test
    void givenPassword_whenPrinted_thenOnlyItsPresenceShows() {
        String printed = new CreateRoomRequest("Room", "Alice", 6, 10, 20, 1000, "hunter2").toString();

        assertThat(printed).contains("hasPassword=true").doesNotContain("hunter2");
    }

    private static List<String> validate(CreateRoomRequest request) {
        return VALIDATOR.validate(request).stream().map(ConstraintViolation::getMessage).toList();
    }
}
