package com.example.aquaticboogaloo.service;

import com.example.aquaticboogaloo.dto.request.ActionRequest;
import com.example.aquaticboogaloo.dto.response.action.ActionResponse;
import com.example.aquaticboogaloo.dto.response.action.TurnResultResponse;
import com.example.aquaticboogaloo.entity.Game;
import com.example.aquaticboogaloo.entity.Player;
import com.example.aquaticboogaloo.entity.enums.AttackHitImpact;
import com.example.aquaticboogaloo.entity.enums.FieldObjectType;
import com.example.aquaticboogaloo.entity.enums.PlayerStatus;
import com.example.aquaticboogaloo.repository.MineRepository;
import com.example.aquaticboogaloo.repository.ScanRepository;
import com.example.aquaticboogaloo.repository.ShieldRepository;
import com.example.aquaticboogaloo.util.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static com.example.aquaticboogaloo.entity.enums.ActionType.*;
import static com.example.aquaticboogaloo.service.resolve_turn.ActionFailMessages.SHIELD_BLOCK;
import static com.example.aquaticboogaloo.util.EntityBuilder.*;
import static org.assertj.core.api.Assertions.*;

class TurnResolutionIntegrationTest extends IntegrationTest {
    @Autowired private ActionService actions;
    @Autowired private GameLifecycleService lifecycle;
    @Autowired private TurnResultService results;
    @Autowired private MineRepository mines;
    @Autowired private ShieldRepository shields;
    @Autowired private ScanRepository scans;

    private Game game;
    private Player first;
    private Player second;
    private Player defender;

    @BeforeEach
    void setUp() {
        first = player(user("first"));
        second = player(user("second"));
        defender = player(user("defender"));
        first.addShip(shipWithOneCell(0, 0));
        second.addShip(shipWithOneCell(9, 0));
        game = activeGame(user("host"), first, second, defender);
    }

    @Test
    void shieldBlocksMineAndAttackThenScanCountsOnlySurvivingCellsAndMines() {
        defender.addShip(shipWithTwoCells(5, 5));
        persistAndClear(game);
        plan(first, new ActionRequest(4, 4, ATTACK), new ActionRequest(5, 4, PLACE_SCAN));
        plan(second, new ActionRequest(4, 4, PLACE_SHIELD), new ActionRequest(5, 5, ATTACK));
        plan(defender, new ActionRequest(4, 4, PLACE_MINE), new ActionRequest(6, 4, PLACE_MINE));

        resolveTurn();

        assertThat(result(first).getAttackResults()).singleElement()
                .satisfies(attack -> assertThat(attack.getHit().getObjectType()).isEqualTo(FieldObjectType.SHIELD));
        assertThat(result(defender).getFailedActions())
                .extracting(ActionResponse::getLocationX, ActionResponse::getLocationY, ActionResponse::getFailCauseMessage)
                .containsExactly(tuple(4, 4, SHIELD_BLOCK));
        assertThat(mines.findByCoordinate(game.getId(), 6, 4)).isPresent();
        assertThat(shields.findByCoordinate(game.getId(), 4, 4)).isEmpty();
        assertThat(scans.findScansByPlayerId(first.getId())).singleElement().satisfies(scan -> {
            assertThat(scan.getShipCellsNumber()).isOne();
            assertThat(scan.getMinesNumber()).isOne();
        });

        resolveTurn();
        assertThat(scans.findScansByPlayerId(first.getId())).isEmpty();
        assertThat(mines.findByCoordinate(game.getId(), 6, 4)).isPresent();
    }

    @Test
    void simultaneousHitsRewardBothAttackersButPenalizeDefenderOnlyOnce() {
        defender.addShip(shipWithOneCell(5, 5));
        persistAndClear(game);
        for (var attacker : List.of(first, second)) {
            plan(attacker, new ActionRequest(5, 5, ATTACK), new ActionRequest(4, 4, ATTACK));
        }
        plan(defender, new ActionRequest(4, 4, PLACE_SHIELD));

        resolveTurn();

        for (var attacker : List.of(first, second)) {
            assertThat(result(attacker).getAttackResults())
                    .extracting(a -> a.getHit().getObjectType(), a -> a.getHit().getHitImpact())
                    .containsExactlyInAnyOrder(tuple(FieldObjectType.SHIP, AttackHitImpact.DESTROYED),
                            tuple(FieldObjectType.SHIELD, AttackHitImpact.DESTROYED));
            // Hit, destruction, survival and the remaining one-cell ship.
            assertThat(entityManager.find(Player.class, attacker.getId()).getPoints()).isEqualTo(1 + 1 + 2 + 1);
        }
        var eliminated = entityManager.find(Player.class, defender.getId());
        assertThat(eliminated.getPoints()).isEqualTo(-1);
        assertThat(eliminated.getStatus()).isEqualTo(PlayerStatus.DEAD);
    }

    @Test
    void directHitOnLastShipTakesPrecedenceOverMineRetaliation() {
        defender.addShip(shipWithOneCell(5, 5));
        persistAndClear(game);
        plan(first, new ActionRequest(6, 4, ATTACK));
        plan(second, new ActionRequest(0, 0, ATTACK));
        plan(defender, new ActionRequest(6, 4, PLACE_MINE));

        resolveTurn();

        var directHit = result(second).getAttackResults().getFirst().getHit();
        assertThat(directHit.getObjectOwnerPlayerId()).isEqualTo(first.getId());
        assertThat(directHit.getHitImpact()).isEqualTo(AttackHitImpact.DESTROYED);
        var mineHit = result(first).getAttackResults().getFirst().getHit();
        assertThat(mineHit.getObjectType()).isEqualTo(FieldObjectType.MINE);
        assertThat(mineHit.getHitBackShipCellId()).isNull();
        assertThat(mines.findByGame_Id(game.getId())).isEmpty();
    }

    private void plan(Player player, ActionRequest... requests) {
        var created = actions.createActions(game.getId(), player.getUser().getId(), List.of(requests), 1);
        assertThat(created.getFailedActionRequests()).isEmpty();
        flushAndClear();
    }

    private void resolveTurn() {
        lifecycle.resolveTurn(game.getId());
        flushAndClear();
    }

    private TurnResultResponse result(Player player) {
        return results.getTurnResultsForPlayerView(game.getId(), player.getUser().getId(), null);
    }
}
