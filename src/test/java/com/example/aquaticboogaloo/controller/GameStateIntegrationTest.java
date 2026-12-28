package com.example.aquaticboogaloo.controller;

import com.example.aquaticboogaloo.dto.response.KnownCellResponse;
import com.example.aquaticboogaloo.entity.Game;
import com.example.aquaticboogaloo.entity.Player;
import com.example.aquaticboogaloo.entity.User;
import com.example.aquaticboogaloo.entity.enums.FieldObjectType;
import com.example.aquaticboogaloo.entity.enums.PlayerStatus;
import com.example.aquaticboogaloo.service.AttackService;
import com.example.aquaticboogaloo.service.GameLifecycleService;
import com.example.aquaticboogaloo.util.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static com.example.aquaticboogaloo.entity.enums.ActionType.*;
import static com.example.aquaticboogaloo.util.EntityBuilder.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class GameStateIntegrationTest extends IntegrationTest {
    private static final String STATE = "/api/v1/games/{id}/state";
    private static final String MANAGEMENT = "/api/v1/management/games/{id}";
    @Autowired private GameLifecycleService lifecycle;
    @Autowired private AttackService attacks;

    private User host;
    private Player viewer;
    private Player opponent;
    private Game game;

    @BeforeEach
    void setUp() {
        host = user("host");
        viewer = player(user("viewer"));
        opponent = player(user("opponent"));
        game = activeGame(host, viewer, opponent);
        viewer.addShip(shipWithOneCell(0, 0));
        opponent.addShip(shipWithOneCell(2, 2));
        opponent.addShip(shipWithOneCell(9, 9));
    }

    @Test
    void planningShowsOnlyPersonalShipsOrdersAndBonuses() throws Exception {
        viewer.addAction(action(ATTACK, 9, 9, 1));
        viewer.addBonus(bonus(PLACE_SCAN, 1));
        opponent.addAction(action(PLACE_SHIELD, 9, 9, 1));
        opponent.addBonus(bonus(ATTACK, 2));
        persistAndClear(game);

        mvc.perform(get(STATE, game.getId()).with(as(viewer.getUser())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.game.currentTurn").value(1))
                .andExpect(jsonPath("$.membership.player.id").value(viewer.getId()))
                .andExpect(jsonPath("$.players.length()").value(2))
                .andExpect(jsonPath("$.players[*].ships").doesNotExist())
                .andExpect(jsonPath("$.players[*].actions").doesNotExist())
                .andExpect(jsonPath("$.field.ships.length()").value(1))
                .andExpect(jsonPath("$.field.ships[0].playerId").value(viewer.getId()))
                .andExpect(jsonPath("$.actions.length()").value(1))
                .andExpect(jsonPath("$.actions[0].playerId").value(viewer.getId()))
                .andExpect(jsonPath("$.bonuses.PLACE_SCAN").value(1))
                .andExpect(jsonPath("$.bonuses.ATTACK").doesNotExist())
                .andExpect(jsonPath("$.results").doesNotExist());
    }

    @Test
    void hostOutsideGameHasNoPersonalViewButCanInspectAllShipsThroughManagement() throws Exception {
        viewer.addAction(action(ATTACK, 9, 9, 1));
        persistAndClear(game);

        mvc.perform(get(STATE, game.getId()).with(as(host)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.membership.host").value(true))
                .andExpect(jsonPath("$.membership.player").doesNotExist())
                .andExpect(jsonPath("$.field").doesNotExist())
                .andExpect(jsonPath("$.actions").isEmpty())
                .andExpect(jsonPath("$.bonuses").isEmpty());
        mvc.perform(get(MANAGEMENT + "/field", game.getId()).with(as(host)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ships.length()").value(3));
        mvc.perform(get(MANAGEMENT + "/field", game.getId()).with(as(viewer.getUser())))
                .andExpect(status().isForbidden());
    }

    @Test
    void eliminatedPlayerRetainsLastTurnResultsWithoutFieldOrPlans() throws Exception {
        opponent.addAction(action(ATTACK, 0, 0, 1));
        persistAndClear(game);
        lifecycle.resolveTurn(game.getId());
        flushAndClear();

        mvc.perform(get(STATE, game.getId()).with(as(viewer.getUser())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.membership.player.status").value(PlayerStatus.DEAD.name()))
                .andExpect(jsonPath("$.results.turnNumber").value(1))
                .andExpect(jsonPath("$.results.enemyHits[0].hitImpact").value("DESTROYED"))
                .andExpect(jsonPath("$.field").doesNotExist())
                .andExpect(jsonPath("$.knownCells").isEmpty())
                .andExpect(jsonPath("$.actions").isEmpty())
                .andExpect(jsonPath("$.bonuses").isEmpty());
    }

    @Test
    void sameTurnInTwoGamesKeepsHistoryAndVisibleEnemyActionsSeparate() throws Exception {
        viewer.addAction(action(ATTACK, 9, 9, 1));
        opponent.addAction(action(ATTACK, 1, 0, 1));
        opponent.addAction(action(ATTACK, 7, 0, 1));
        opponent.addAction(action(PLACE_MINE, 1, 1, 1));
        opponent.addAction(action(PLACE_MINE, 3, 2, 1));
        entityManager.persist(game);

        var other = player(user("other"));
        var target = player(user("target"));
        other.addShip(shipWithOneCell(7, 7));
        target.addShip(shipWithOneCell(0, 0));
        other.addAction(action(ATTACK, 0, 1, 1));
        var parallel = activeGame(host, other, target);
        entityManager.persist(parallel);
        flushAndClear();
        lifecycle.resolveTurn(parallel.getId());
        lifecycle.resolveTurn(game.getId());
        flushAndClear();

        mvc.perform(get(STATE, game.getId()).with(as(viewer.getUser())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.field.attacks.length()").value(1))
                .andExpect(jsonPath("$.field.attacks[0].locationX").value(1))
                .andExpect(jsonPath("$.field.mines.length()").value(1))
                .andExpect(jsonPath("$.field.mines[0].locationX").value(1))
                .andExpect(jsonPath("$.results.attackResults.length()").value(1))
                .andExpect(jsonPath("$.results.attackResults[0].playerId").value(viewer.getId()))
                .andExpect(jsonPath("$.results.attackResults[0].hit.hitImpact").value("DESTROYED"))
                .andExpect(jsonPath("$.knownCells.length()").value(4));
        mvc.perform(get(MANAGEMENT + "/turn-result", game.getId()).with(as(host)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.turnNumber").value(1))
                .andExpect(jsonPath("$.completedActions.length()").value(5))
                .andExpect(jsonPath("$.attackResults.length()").value(3));
    }

    @Test
    void sinkingACornerShipRevealsOnlyInBoundsNeighborsAndPreservesEvidenceOfAMine() {
        viewer.addAction(action(ATTACK, 9, 9, 1));
        viewer.addAction(action(ATTACK, 8, 8, 1));
        opponent.addAction(action(PLACE_MINE, 8, 8, 1));
        persistAndClear(game);
        lifecycle.resolveTurn(game.getId());
        flushAndClear();

        assertThat(attacks.getKnownCells(game.getId(), viewer.getUser().getId()))
                .extracting(KnownCellResponse::getLocationX, KnownCellResponse::getLocationY, KnownCellResponse::getObjectType)
                .containsExactlyInAnyOrder(tuple(9, 9, FieldObjectType.SHIP), tuple(8, 8, FieldObjectType.MINE),
                        tuple(8, 9, null), tuple(9, 8, null));
    }
}
