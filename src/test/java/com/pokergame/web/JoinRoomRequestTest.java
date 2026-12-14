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

/** Checks {@link JoinRoomRequest} with Bean Validation, as Spring does before the controller runs. */
@Tag("unit")
class JoinRoomRequestTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();

    @AfterAll
    static void closeFactory() {
        FACTORY.close();
    }

    @Test
    void givenBlankPassword_whenCreated_thenThereIsNoPasswordWhileOtherPasswordsKeepTheirSpaces() {
        assertThat(new JoinRoomRequest("Room", "Bob", "   ").password()).isNull();
        assertThat(new JoinRoomRequest("Room", "Bob", " secret ").password()).isEqualTo(" secret ");
    }

    @Test
    void givenPasswordsAroundThe72ByteLimit_whenValidated_thenOnlyTheLongerOneIsRejected() {
        assertThat(validate(new JoinRoomRequest("Room", "Bob", "é".repeat(36)))).isEmpty();
        assertThat(validate(new JoinRoomRequest("Room", "Bob", "é".repeat(37))))
                .containsExactly("Password must be at most 72 UTF-8 bytes.");
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of(new JoinRoomRequest("", "Bob", null), "Room name is required"),
                Arguments.of(new JoinRoomRequest("R".repeat(51), "Bob", null),
                        "Room name must be 50 characters or less"),
                Arguments.of(new JoinRoomRequest("Room\u200B", "Bob", null),
                        "Input contains illegal format characters."),
                Arguments.of(new JoinRoomRequest("<i>Room</i>", "Bob", null), "Input contains illegal HTML tags."),
                Arguments.of(new JoinRoomRequest("Room", " ", null), "Player name is required"),
                Arguments.of(new JoinRoomRequest("Room", "B".repeat(31), null),
                        "Player name must be 30 characters or less"),
                Arguments.of(new JoinRoomRequest("Room", "Bo\u0007b", null),
                        "Player name cannot contain control characters"),
                Arguments.of(new JoinRoomRequest("Room", "Bo\u2066b", null),
                        "Input contains illegal format characters."),
                Arguments.of(new JoinRoomRequest("Room", "<>", null), "Input contains illegal HTML tags."),
                Arguments.of(new JoinRoomRequest("Room", "Bob", "p".repeat(51)),
                        "Password must be 50 characters or less"));
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void givenInvalidField_whenValidated_thenRejectedWithItsMessage(JoinRoomRequest request, String message) {
        assertThat(validate(request)).containsExactly(message);
    }

    @Test
    void givenPassword_whenPrinted_thenOnlyItsPresenceShows() {
        String printed = new JoinRoomRequest("Room", "Bob", "hunter2").toString();

        assertThat(printed).contains("hasPassword=true").doesNotContain("hunter2");
    }

    private static List<String> validate(JoinRoomRequest request) {
        return VALIDATOR.validate(request).stream().map(ConstraintViolation::getMessage).toList();
    }
}
