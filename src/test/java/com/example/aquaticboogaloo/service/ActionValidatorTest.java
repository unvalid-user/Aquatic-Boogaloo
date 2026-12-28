package com.example.aquaticboogaloo.service;

import com.example.aquaticboogaloo.dto.request.ActionRequest;
import com.example.aquaticboogaloo.entity.Game;
import com.example.aquaticboogaloo.entity.Player;
import com.example.aquaticboogaloo.entity.User;
import com.example.aquaticboogaloo.entity.enums.ActionType;
import com.example.aquaticboogaloo.entity.enums.ShipStatus;
import com.example.aquaticboogaloo.repository.MineRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static com.example.aquaticboogaloo.entity.enums.ActionType.*;
import static com.example.aquaticboogaloo.service.ActionValidator.*;
import static com.example.aquaticboogaloo.util.EntityBuilder.shipWithTwoCells;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ActionValidatorTest {
    private final MineRepository mines = mock(MineRepository.class);
    private final ActionValidator validator = new ActionValidator(mines);
    private final Player player = new Player();

    @BeforeEach
    void setUpField() {
        Game game = Game.buildWithRuleset(new User("host"));
        game.setId(42L);
        game.setFieldWidth(10);
        game.setFieldHeight(7);
        game.getRuleset().setVisionRadius(2);
        game.addPlayer(player);
        player.addShip(shipWithTwoCells(4, 4)); // (4,3) and (4,4), vision x=2..6, y=1..6
    }

    @Test
    void reportsAllMissingFieldsBeforeCheckingPlacement() {
        assertThat(validator.validateActionRequest(null, player)).containsExactly(ACTION_REQUEST_IS_NULL);
        assertThat(validator.validateActionRequest(new ActionRequest(3, null, PLACE_MINE), player))
                .containsExactly(PARAMETER_IS_NULL.formatted("LOCATION_Y"));
        assertThat(validator.validateActionRequest(new ActionRequest(null, null, null), player))
                .containsExactlyInAnyOrder(PARAMETER_IS_NULL.formatted("TYPE"),
                        PARAMETER_IS_NULL.formatted("LOCATION_X"), PARAMETER_IS_NULL.formatted("LOCATION_Y"));
        verifyNoInteractions(mines);
    }

    @ParameterizedTest
    @CsvSource({"-1, 2", "2, -1", "10, 4", "4, 7"})
    void rejectsCoordinatesBeyondEachEdge(int x, int y) {
        assertThat(errors(PLACE_MINE, x, y)).containsExactly(LOCATION_IS_OUT_OF_BOUNDS);
        verifyNoInteractions(mines);
    }

    @ParameterizedTest
    @CsvSource({"2, 1", "6, 6", "5, 3"})
    void allowsMinesAndScansButNotAttacksWithinVisionIncludingCorners(int x, int y) {
        assertThat(errors(PLACE_MINE, x, y)).isEmpty();
        assertThat(errors(PLACE_SCAN, x, y)).isEmpty();
        assertThat(errors(ATTACK, x, y)).containsExactly(PLACEMENT_IN_VISION_AREA);
    }

    @ParameterizedTest
    @CsvSource({"0, 0", "9, 6", "7, 4", "4, 0"})
    void allowsAttacksScansAndShieldsButNotMinesOutsideVision(int x, int y) {
        assertThat(errors(ATTACK, x, y)).isEmpty();
        assertThat(errors(PLACE_SCAN, x, y)).isEmpty();
        assertThat(errors(PLACE_SHIELD, x, y)).isEmpty();
        assertThat(errors(PLACE_MINE, x, y)).containsExactly(PLACEMENT_NOT_IN_VISION_AREA);
    }

    @Test
    void onlyShieldsCanBePlacedOnOwnShip() {
        assertThat(errors(PLACE_SHIELD, 4, 3)).isEmpty();
        assertThat(errors(ATTACK, 4, 3)).containsExactly(PLACEMENT_IN_VISION_AREA);
        assertThat(errors(PLACE_MINE, 4, 3)).containsExactly(PLACEMENT_ON_OWN_SHIPS);
        assertThat(errors(PLACE_SCAN, 4, 3)).containsExactly(PLACEMENT_ON_OWN_SHIPS);
    }

    @Test
    void rejectsAnExistingMineInThisGame() {
        when(mines.existsByCoordinate(42L, 3, 5)).thenReturn(true);
        assertThat(errors(PLACE_MINE, 3, 5)).containsExactly(PLACEMENT_ON_MINE);
    }

    @Test
    void destroyedShipsNoLongerProvideVision() {
        player.getShips().getFirst().setStatus(ShipStatus.DESTROYED);
        assertThat(errors(ATTACK, 3, 4)).isEmpty();
        assertThat(errors(PLACE_MINE, 3, 4)).containsExactly(PLACEMENT_NOT_IN_VISION_AREA);
    }

    private List<String> errors(ActionType type, int x, int y) {
        return validator.validateActionRequest(new ActionRequest(x, y, type), player);
    }
}
