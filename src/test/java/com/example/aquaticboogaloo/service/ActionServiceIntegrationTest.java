package com.example.aquaticboogaloo.service;

import com.example.aquaticboogaloo.dto.request.ActionRequest;
import com.example.aquaticboogaloo.dto.response.action.ActionCreationResponse;
import com.example.aquaticboogaloo.dto.response.action.ActionResponse;
import com.example.aquaticboogaloo.dto.response.action.FailedValidationActionResponse;
import com.example.aquaticboogaloo.entity.Action;
import com.example.aquaticboogaloo.entity.Game;
import com.example.aquaticboogaloo.entity.Player;
import com.example.aquaticboogaloo.entity.enums.ActionStatus;
import com.example.aquaticboogaloo.entity.enums.ActionType;
import com.example.aquaticboogaloo.entity.enums.PlayerStatus;
import com.example.aquaticboogaloo.util.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.transaction.TestTransaction;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.example.aquaticboogaloo.entity.enums.ActionType.*;
import static com.example.aquaticboogaloo.exception.ExceptionMessage.*;
import static com.example.aquaticboogaloo.util.EntityBuilder.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ActionServiceIntegrationTest extends IntegrationTest {
    private static final String ACTIONS = "/api/v1/games/{id}/actions";
    private static final int TURN = 2;

    @Autowired private ActionService actions;
    private Game game;
    private Player actor;
    private Player opponent;

    @BeforeEach
    void setUp() {
        actor = player(user("actor"));
        actor.addShip(shipWithTwoCells(2, 3));
        opponent = player(user("opponent"));
        opponent.addShip(shipWithOneCell(9, 9));
        game = activeGame(user("host"), actor, opponent);
        game.setCurrentTurn(TURN);
    }

    @Test
    void allFourActionsCanBePlannedAndBothKindsOfPaymentAreRefundedOnCancel() {
        actor.setEnergy(6);
        actor.addBonus(bonus(PLACE_SCAN, 1));
        persistAndClear(game);

        var result = actions.createActions(game.getId(), actor.getUser().getId(), List.of(
                new ActionRequest(9, 9, ATTACK), new ActionRequest(2, 2, PLACE_SHIELD),
                new ActionRequest(1, 1, PLACE_MINE), new ActionRequest(4, 4, PLACE_SCAN)
        ), TURN);
        flushAndClear();

        assertThat(result.getFailedActionRequests()).isEmpty();
        assertThat(result.getCreatedActions()).extracting(ActionResponse::getType, ActionResponse::getEnergyCost)
                .containsExactly(tuple(ATTACK, 2), tuple(PLACE_SHIELD, 3), tuple(PLACE_MINE, 1), tuple(PLACE_SCAN, null));
        assertThat(reloadActor().getEnergy()).isZero();
        assertThat(actions.getBonusActions(game.getId(), actor.getUser().getId())).isEmpty();
        assertThat(actions.getPlannedActions(game.getId(), actor.getUser().getId()))
                .containsExactlyInAnyOrderElementsOf(result.getCreatedActions());

        for (ActionResponse created : result.getCreatedActions()) {
            actions.cancelAction(game.getId(), created.getId(), actor.getUser().getId(), TURN);
            flushAndClear();
        }
        assertThat(reloadActor().getActions()).isEmpty();
        assertThat(reloadActor().getEnergy()).isEqualTo(6);
        assertThat(actions.getBonusActions(game.getId(), actor.getUser().getId())).containsOnlyKeys(PLACE_SCAN)
                .containsEntry(PLACE_SCAN, 1);
    }

    @Test
    void invalidRequestsDoNotSpendEnergyOrBonuses() {
        actor.addBonus(bonus(PLACE_SCAN, 1));
        persistAndClear(game);
        var requests = List.of(new ActionRequest(2, 2, PLACE_SCAN), new ActionRequest(2, 3, ATTACK),
                new ActionRequest(10, 0, PLACE_SHIELD), new ActionRequest(9, 9, PLACE_MINE));

        var result = actions.createActions(game.getId(), actor.getUser().getId(), requests, TURN);
        flushAndClear();

        assertThat(result.getCreatedActions()).isEmpty();
        assertThat(result.getFailedActionRequests()).extracting(FailedValidationActionResponse::getActionRequest)
                .containsExactlyElementsOf(requests);
        assertThat(reloadActor().getActions()).isEmpty();
        assertThat(reloadActor().getEnergy()).isEqualTo(actor.getEnergy());
        assertThat(actions.getBonusActions(game.getId(), actor.getUser().getId())).containsEntry(PLACE_SCAN, 1);
    }

    @Test
    void mixedBatchRejectsDuplicatesAndUnaffordableActionsButKeepsProcessing() {
        actor.setEnergy(3);
        actor.addBonus(bonus(PLACE_SCAN, 1));
        actor.addAction(action(PLACE_SHIELD, 1, 1, TURN));
        Action previous = action(ATTACK, 9, 9, TURN - 1);
        previous.setStatus(ActionStatus.COMPLETED);
        actor.addAction(previous);
        persistAndClear(game);

        var occupied = new ActionRequest(1, 1, PLACE_SCAN);
        var duplicate = new ActionRequest(9, 9, PLACE_SHIELD);
        var tooExpensive = new ActionRequest(3, 3, PLACE_SHIELD);
        var result = actions.createActions(game.getId(), actor.getUser().getId(), List.of(
                occupied, new ActionRequest(9, 9, ATTACK), duplicate, tooExpensive,
                new ActionRequest(3, 3, PLACE_MINE), new ActionRequest(4, 4, PLACE_SCAN)
        ), TURN);
        flushAndClear();

        assertThat(result.getFailedActionRequests()).extracting(
                        FailedValidationActionResponse::getActionRequest, FailedValidationActionResponse::getCauseMessages)
                .containsExactly(tuple(occupied, List.of(ActionValidator.ACTION_ALREADY_EXISTS)),
                        tuple(duplicate, List.of(ActionValidator.ACTION_ALREADY_EXISTS)),
                        tuple(tooExpensive, List.of(ActionValidator.INSUFFICIENT_ENERGY)));
        assertThat(result.getCreatedActions()).extracting(ActionResponse::getType)
                .containsExactly(ATTACK, PLACE_MINE, PLACE_SCAN);
        assertThat(reloadActor().getEnergy()).isZero();
        assertThat(actions.getPlannedActions(game.getId(), actor.getUser().getId()))
                .extracting(ActionResponse::getType).containsExactlyInAnyOrder(ATTACK, PLACE_MINE, PLACE_SCAN, PLACE_SHIELD);
    }

    @ParameterizedTest
    @ValueSource(strings = {"create", "cancel", "commit"})
    void staleTurnCannotCreateCancelOrCommitActions(String operation) throws Exception {
        Action existing = action(ATTACK, 9, 9, TURN);
        actor.addAction(existing);
        persistAndClear(game);

        var request = switch (operation) {
            case "create" -> post(ACTIONS, game.getId()).contentType(MediaType.APPLICATION_JSON)
                    .content("""
                            [{"locationX":7,"locationY":8,"type":"ATTACK"}]
                            """);
            case "cancel" -> delete(ACTIONS + "/{action}", game.getId(), existing.getId());
            case "commit" -> patch(ACTIONS + "/commit", game.getId());
            default -> throw new IllegalArgumentException(operation);
        };
        mvc.perform(request.with(as(actor.getUser())).with(csrf()).param("turn", "1"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(GAME_TURN_CHANGED));
        flushAndClear();
        assertThat(reloadActor().getStatus()).isEqualTo(PlayerStatus.PLANNING);
        assertThat(reloadActor().getActions()).extracting(Action::getId).containsExactly(existing.getId());
        assertThat(reloadActor().getEnergy()).isEqualTo(actor.getEnergy());
    }

    @Test
    @DirtiesContext
    void simultaneousSubmissionsToOneCellCreateAndChargeOnlyOneAction() throws Exception {
        persistAndClear(game);
        // The two requests run in separate transactions and must see committed fixtures.
        TestTransaction.flagForCommit();
        TestTransaction.end();
        var start = new CyclicBarrier(2);
        Callable<ActionCreationResponse> submit = () -> {
            start.await(5, TimeUnit.SECONDS);
            return actions.createActions(game.getId(), actor.getUser().getId(),
                    List.of(new ActionRequest(9, 9, ATTACK)), TURN);
        };

        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(submit);
            var second = workers.submit(submit);
            var responses = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertThat(responses).flatExtracting(ActionCreationResponse::getCreatedActions).hasSize(1);
            assertThat(responses).flatExtracting(ActionCreationResponse::getFailedActionRequests)
                    .flatExtracting(FailedValidationActionResponse::getCauseMessages)
                    .containsExactly(ActionValidator.ACTION_ALREADY_EXISTS);
        }

        TestTransaction.start();
        assertThat(reloadActor().getActions()).hasSize(1);
        assertThat(reloadActor().getEnergy()).isEqualTo(actor.getEnergy() - game.getRuleset().getAttackEnergyCost());
    }

    @Test
    void playerCannotCancelAnOpponentsAction() throws Exception {
        Action other = action(ATTACK, 2, 2, TURN);
        opponent.addAction(other);
        persistAndClear(game);

        mvc.perform(delete(ACTIONS + "/{action}", game.getId(), other.getId()).with(as(actor.getUser())).with(csrf()))
                .andExpect(status().isForbidden());
        flushAndClear();
        assertThat(entityManager.find(Action.class, other.getId()).getStatus()).isEqualTo(ActionStatus.PLANNED);
    }

    @ParameterizedTest
    @EnumSource(value = ActionType.class, mode = EnumSource.Mode.EXCLUDE, names = "ATTACK")
    void unspentNonAttackBonusPreventsCommit(ActionType type) throws Exception {
        actor.addBonus(bonus(type, 1));
        persistAndClear(game);
        mvc.perform(patch(ACTIONS + "/commit", game.getId()).with(as(actor.getUser())).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(PLAYER_HAS_BONUSES));
        flushAndClear();
        assertThat(reloadActor().getStatus()).isEqualTo(PlayerStatus.PLANNING);
    }

    @Test
    void freeAttackMayRemainButPlanIsLockedAfterCommit() throws Exception {
        actor.addBonus(bonus(ATTACK, 1));
        Action planned = action(PLACE_SHIELD, 2, 3, TURN);
        actor.addAction(planned);
        persistAndClear(game);

        mvc.perform(patch(ACTIONS + "/commit", game.getId()).with(as(actor.getUser())).with(csrf()))
                .andExpect(status().isOk());
        flushAndClear();
        assertThat(reloadActor().getStatus()).isEqualTo(PlayerStatus.COMMITED_ACTIONS);
        mvc.perform(delete(ACTIONS + "/{action}", game.getId(), planned.getId()).with(as(actor.getUser())).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(WRONG_PLAYER_STATUS));
    }

    private Player reloadActor() {
        return entityManager.find(Player.class, actor.getId());
    }
}
