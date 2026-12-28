package com.example.aquaticboogaloo.service.resolve_turn;

import com.example.aquaticboogaloo.entity.Game;
import com.example.aquaticboogaloo.entity.Player;
import com.example.aquaticboogaloo.entity.enums.ActionStatus;
import com.example.aquaticboogaloo.entity.enums.ActionType;
import com.example.aquaticboogaloo.entity.enums.AttackHitImpact;
import com.example.aquaticboogaloo.entity.enums.AttackStatus;
import com.example.aquaticboogaloo.entity.enums.FieldObjectType;
import com.example.aquaticboogaloo.entity.enums.ShipStatus;
import com.example.aquaticboogaloo.entity.field_objects.ShipCell;
import com.example.aquaticboogaloo.repository.*;
import com.example.aquaticboogaloo.util.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static com.example.aquaticboogaloo.service.resolve_turn.ActionFailMessages.MINES_CONFLICT;
import static com.example.aquaticboogaloo.util.EntityBuilder.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class ResolveActionServiceIntegrationTest extends IntegrationTest {
    private static final int TURN = 2;

    @Autowired private ResolveActionService resolveActionService;
    @Autowired private ActionRepository actionRepository;
    @Autowired private AttackRepository attackRepository;
    @Autowired private GameRepository gameRepository;
    @Autowired private MineRepository mineRepository;
    @Autowired private PlayerRepository playerRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private ShieldRepository shieldRepository;
    @Autowired private ScanRepository scanRepository;

    private Game game;
    private Player attacker;
    private Player defender;

    @BeforeEach
    void createGame() {
        attacker = player(user("attacker"));
        defender = player(user("defender"));
        game = activeGame(user("host"), attacker, defender);
        game.setCurrentTurn(TURN);

        var ruleset = game.getRuleset();
        ruleset.setShipHitBonus(1);
        ruleset.setShipHitPenalty(1);
        ruleset.setShipDestroyBonus(1);
        ruleset.setMineHitBackBonus(2);
        ruleset.setMineHitBackPenalty(3);
    }

    @Test
    void resolveMineActions_shouldFailAllMinesInSameCell() {
        attacker.addAction(action(ActionType.PLACE_MINE, 4, 5, TURN));
        defender.addAction(action(ActionType.PLACE_MINE, 4, 5, TURN));
        gameRepository.saveAndFlush(game);

        resolveActionService.resolveMineActions(game);
        flushAndClear();

        assertThat(mineRepository.findByGame_Id(game.getId())).isEmpty();
        for (var player : List.of(attacker, defender)) {
            assertThat(actionRepository.findByActor_IdAndCreatedAtTurn(player.getId(), TURN))
                    .singleElement().satisfies(action -> {
                        assertThat(action.getStatus()).isEqualTo(ActionStatus.FAILED);
                        assertThat(action.getFailCauseMessage()).isEqualTo(MINES_CONFLICT);
                    });
        }
    }

    @Test
    void resolveMineActions_shouldPlaceMinesSuccessfully() {
        attacker.addAction(action(ActionType.PLACE_MINE, 4, 5, TURN));
        defender.addAction(action(ActionType.PLACE_MINE, 4, 6, TURN));
        gameRepository.saveAndFlush(game);

        resolveActionService.resolveMineActions(game);
        flushAndClear();

        assertThat(mineRepository.findByGame_Id(game.getId()))
                .extracting(mine -> mine.getAction().getActor().getId(),
                        mine -> mine.getAction().getLocationX(),
                        mine -> mine.getAction().getLocationY(),
                        mine -> mine.getAction().getStatus())
                .containsExactlyInAnyOrder(
                        tuple(attacker.getId(), 4, 5, ActionStatus.COMPLETED),
                        tuple(defender.getId(), 4, 6, ActionStatus.COMPLETED));
    }

    @Test
    void resolveShieldActions_shouldPlaceBothShieldsInSameCell() {
        attacker.addAction(action(ActionType.PLACE_SHIELD, 4, 5, TURN));
        defender.addAction(action(ActionType.PLACE_SHIELD, 4, 5, TURN));
        gameRepository.saveAndFlush(game);

        resolveActionService.resolveShieldActions(game);
        flushAndClear();

        assertThat(shieldRepository.findByCoordinate(game.getId(), 4, 5))
                .extracting(shield -> shield.getAction().getActor().getId(),
                        shield -> shield.getAction().getStatus(),
                        shield -> shield.getExpirationTurn())
                .containsExactlyInAnyOrder(
                        tuple(attacker.getId(), ActionStatus.COMPLETED, TURN),
                        tuple(defender.getId(), ActionStatus.COMPLETED, TURN));
    }

    @Test
    void resolveScanActions_shouldCountShipCellsAndMinesInRadius() {
        attacker.addAction(action(ActionType.PLACE_SCAN, 4, 5, TURN));
        defender.addShip(shipWithTwoCells(4, 5));
        saveGameWithMine(5, 6);

        resolveActionService.resolveScanActions(game);
        flushAndClear();

        assertThat(scanRepository.findByGame_Id(game.getId())).singleElement().satisfies(scan -> {
            assertThat(scan.getAction().getStatus()).isEqualTo(ActionStatus.COMPLETED);
            assertThat(scan.getMinesNumber()).isEqualTo(1);
            assertThat(scan.getShipCellsNumber()).isEqualTo(2);
            assertThat(scan.getExpirationTurn()).isEqualTo(TURN + 1);
        });
    }

    @Test
    void resolveAttackActions_shouldPersistShipHitAndDestroyTargetCell() {
        attacker.addAction(action(ActionType.ATTACK, 6, 7, TURN));
        var target = shipWithOneCell(6, 7);
        defender.addShip(target);
        gameRepository.saveAndFlush(game);

        resolveActionService.resolveAttackActions(game);
        flushAndClear();

        assertHit(FieldObjectType.SHIP, AttackHitImpact.DESTROYED);
        var ship = shipRepository.findById(target.getId()).orElseThrow();
        assertThat(ship.getStatus()).isEqualTo(ShipStatus.DESTROYED);
        assertThat(ship.getShipCells()).extracting(ShipCell::isDestroyed).containsExactly(true);
        assertPoints(2, -1);
    }

    @Test
    void resolveAttackActions_shouldHitMineAndAttackBack() {
        attacker.addAction(action(ActionType.ATTACK, 6, 7, TURN));
        var ownShip = shipWithTwoCells(2, 2);
        attacker.addShip(ownShip);
        saveGameWithMine(6, 7);

        resolveActionService.resolveAttackActions(game);
        flushAndClear();

        assertHit(FieldObjectType.MINE, AttackHitImpact.DESTROYED);
        assertThat(mineRepository.findByGame_Id(game.getId())).isEmpty();
        var ship = shipRepository.findById(ownShip.getId()).orElseThrow();
        assertThat(ship.getStatus()).isEqualTo(ShipStatus.DAMAGED);
        assertThat(ship.getShipCells()).extracting(ShipCell::isDestroyed).containsExactlyInAnyOrder(true, false);
        assertPoints(-3, 2);
    }

    @Test
    void resolveAttackActions_shieldShouldBlockAttacks() {
        attacker.addAction(action(ActionType.ATTACK, 2, 2, TURN));
        var target = shipWithOneCell(2, 2);
        defender.addShip(target);
        var shield = shield(2, 2, TURN);
        defender.addAction(shield.getAction());
        shield.setGame(game);
        shield.setExpirationTurn(TURN);
        gameRepository.saveAndFlush(game);
        shieldRepository.saveAndFlush(shield);

        resolveActionService.resolveAttackActions(game);
        flushAndClear();

        assertHit(FieldObjectType.SHIELD, AttackHitImpact.DESTROYED);
        var ship = shipRepository.findById(target.getId()).orElseThrow();
        assertThat(ship.getStatus()).isEqualTo(ShipStatus.INTACT);
        assertThat(ship.getShipCells()).extracting(ShipCell::isDestroyed).containsExactly(false);
        assertPoints(0, 0);
    }

    @Test
    void resolveAttackActions_shouldDamageShipWithSeveralCells() {
        attacker.addAction(action(ActionType.ATTACK, 6, 7, TURN));
        var target = shipWithTwoCells(6, 7);
        defender.addShip(target);
        gameRepository.saveAndFlush(game);

        resolveActionService.resolveAttackActions(game);
        flushAndClear();

        assertHit(FieldObjectType.SHIP, AttackHitImpact.DAMAGED);
        var ship = shipRepository.findById(target.getId()).orElseThrow();
        assertThat(ship.getStatus()).isEqualTo(ShipStatus.DAMAGED);
        assertThat(ship.getShipCells())
                .extracting(ShipCell::getLocationX, ShipCell::getLocationY, ShipCell::isDestroyed)
                .containsExactlyInAnyOrder(tuple(6, 6, false), tuple(6, 7, true));
        assertPoints(1, -1);
    }

    private void saveGameWithMine(int x, int y) {
        var mine = mine(x, y, TURN - 1);
        mine.setGame(game);
        defender.addAction(mine.getAction());
        gameRepository.saveAndFlush(game);
        mineRepository.saveAndFlush(mine);
    }

    private void assertHit(FieldObjectType expectedType, AttackHitImpact expectedImpact) {
        assertThat(attackRepository.findByAction_Actor_IdAndAction_CreatedAtTurn(attacker.getId(), TURN))
                .singleElement().satisfies(attack -> {
                    assertThat(attack.getAction().getStatus()).isEqualTo(ActionStatus.COMPLETED);
                    assertThat(attack.getStatus()).isEqualTo(AttackStatus.HIT);
                    assertThat(attack.getHit().getObjectType()).isEqualTo(expectedType);
                    assertThat(attack.getHit().getHitImpact()).isEqualTo(expectedImpact);
                    assertThat(attack.getHit().getObjectOwner().getId()).isEqualTo(defender.getId());
                });
    }

    private void assertPoints(int attackerPoints, int defenderPoints) {
        assertThat(playerRepository.findById(attacker.getId()).orElseThrow().getPoints()).isEqualTo(attackerPoints);
        assertThat(playerRepository.findById(defender.getId()).orElseThrow().getPoints()).isEqualTo(defenderPoints);
    }
}
