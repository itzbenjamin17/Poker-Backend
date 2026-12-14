package com.pokergame.web.socket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.room.PlayerAction;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** Checks {@link PlayerActionRequest}: its amount rules, and its Bean Validation as Spring runs it on a frame. */
@Tag("unit")
class PlayerActionRequestTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();

    @AfterAll
    static void closeFactory() {
        FACTORY.close();
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "BET, null, AMOUNT_REQUIRED", "BET, 0, AMOUNT_REQUIRED", "BET, -5, NEGATIVE_AMOUNT",
            "RAISE, null, AMOUNT_REQUIRED", "RAISE, 0, AMOUNT_REQUIRED", "RAISE, -1, NEGATIVE_AMOUNT"})
    void givenBetOrRaiseWithoutAPositiveAmount_whenCreated_thenRefused(PlayerAction action, Integer amount,
            String code) {
        assertThatThrownBy(() -> new PlayerActionRequest(action, amount))
                .isInstanceOfSatisfying(InvalidActionRequestException.class,
                        e -> assertThat(e.getFeedbackCode()).isEqualTo(code));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "FOLD, null", "FOLD, 5", "CHECK, -1", "CALL, 10", "ALL_IN, 1", "ALL_IN, null"})
    void givenNonWageringActionWithAnAmount_whenCreated_thenRefusedAsUnexpectedAmount(PlayerAction action,
            Integer amount) {
        assertThatThrownBy(() -> new PlayerActionRequest(action, amount))
                .isInstanceOfSatisfying(InvalidActionRequestException.class,
                        e -> assertThat(e.getFeedbackCode()).isEqualTo("UNEXPECTED_AMOUNT"));
    }

    @ParameterizedTest
    @EnumSource(value = PlayerAction.class, names = {"FOLD", "CHECK", "CALL", "ALL_IN"})
    void givenNonWageringActionWithZero_whenCreated_thenAccepted(PlayerAction action) {
        assertThat(validate(new PlayerActionRequest(action, 0))).isEmpty();
    }

    @Test
    void givenMissingAction_whenValidated_thenActionIsRequired() {
        assertThat(validate(new PlayerActionRequest(null, 0))).containsExactly("Action is required");
    }

    @Test
    void givenWagersAroundTheTenMillionCap_whenValidated_thenOnlyTheLargerOneIsRejected() {
        assertThat(validate(new PlayerActionRequest(PlayerAction.RAISE, 10_000_000))).isEmpty();
        assertThat(validate(new PlayerActionRequest(PlayerAction.RAISE, 10_000_001)))
                .containsExactly("Amount cannot exceed 10,000,000");
    }

    private static List<String> validate(PlayerActionRequest request) {
        return VALIDATOR.validate(request).stream().map(ConstraintViolation::getMessage).toList();
    }
}
