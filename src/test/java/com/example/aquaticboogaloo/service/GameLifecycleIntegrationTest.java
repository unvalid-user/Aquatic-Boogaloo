package com.example.aquaticboogaloo.service;

import com.example.aquaticboogaloo.entity.BonusAction;
import com.example.aquaticboogaloo.entity.Game;
import com.example.aquaticboogaloo.entity.Player;
import com.example.aquaticboogaloo.entity.enums.ActionType;
import com.example.aquaticboogaloo.entity.enums.GameStatus;
import com.example.aquaticboogaloo.entity.enums.PlayerStatus;
import com.example.aquaticboogaloo.exception.AccessDeniedException;
import com.example.aquaticboogaloo.exception.BadRequestException;
import com.example.aquaticboogaloo.repository.GameRepository;
import com.example.aquaticboogaloo.util.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.transaction.TestTransaction;

import java.time.Duration;
import java.time.Instant;

import static com.example.aquaticboogaloo.exception.ExceptionMessage.NOT_ENOUGH_PLAYERS;
import static com.example.aquaticboogaloo.util.EntityBuilder.*;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

class GameLifecycleIntegrationTest extends IntegrationTest {
    @Autowired private GameLifecycleService lifecycle;
    @Autowired private ActionService actions;
    @Autowired private GameRepository games;

    private Game game;
    private Player first;
    private Player second;

    @BeforeEach
    void setUp() {
        game = Game.buildWithRuleset(user("host"));
        game.setTitle("Lifecycle");
        first = player(user("first"));
        second = player(user("second"));
        game.addPlayer(first);
        game.addPlayer(second);
    }

    @Test
    void hostStartsFirstTurnWithFleetAndShipBonusesForBothPlayers() {
        var rules = game.getRuleset();
        rules.setDefaultPlayerPoints(7);
        rules.setK1ShipsQuantity(2);
        rules.setK2ShipsQuantity(1);
        rules.setK3ShipsQuantity(1);
        rules.setK4ShipsQuantity(0);
        persistAndClear(game);

        lifecycle.startGame(game.getId(), game.getHostUser().getId());

        var started = reload();
        assertThat(started.getStatus()).isEqualTo(GameStatus.ACTIVE);
        assertThat(started.getCurrentTurn()).isOne();
        assertThat(started.getTurnAdvanceAt()).isAfter(Instant.now());
        assertThat(started.getFieldWidth()).isPositive();
        assertThat(started.getFieldHeight()).isPositive();
        assertThat(started.getPlayers()).hasSize(2).allSatisfy(player -> {
            assertThat(player.getStatus()).isEqualTo(PlayerStatus.PLANNING);
            assertThat(player.getShips()).hasSize(4);
            assertThat(player.getPoints()).isEqualTo(7 + 2);
            assertThat(player.getEnergy()).isEqualTo(rules.getDefaultPlayerEnergy() + 1);
            assertThat(player.getBonuses()).extracting(BonusAction::getType, BonusAction::getQuantity)
                    .containsExactly(tuple(ActionType.ATTACK, 1));
        });
    }

    @Test
    void playerCannotStartGameInsteadOfHost() {
        persistAndClear(game);

        assertThatThrownBy(() -> lifecycle.startGame(game.getId(), first.getUser().getId()))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(reload().getStatus()).isEqualTo(GameStatus.NEW);
    }

    @Test
    void hostCannotStartGameWithOnlyOnePlayer() {
        game.getPlayers().remove(second);
        persistAndClear(game);

        assertThatThrownBy(() -> lifecycle.startGame(game.getId(), game.getHostUser().getId()))
                .isInstanceOf(BadRequestException.class).hasMessage(NOT_ENOUGH_PLAYERS);
        assertThat(reload().getStatus()).isEqualTo(GameStatus.NEW);
    }

    @Test
    void freeActionsPreserveSkipBonusButOnePaidActionCancelsIt() {
        prepareActiveGame();
        for (var player : game.getPlayers()) {
            player.setEnergy(0);
            var free = action(ActionType.ATTACK, 4, 4, 1);
            free.setEnergyCost(null);
            player.addAction(free);
        }
        var paid = action(ActionType.ATTACK, 5, 5, 1);
        paid.setEnergyCost(game.getRuleset().getAttackEnergyCost());
        second.addAction(paid);
        persistAndClear(game);

        lifecycle.resolveTurn(game.getId());

        var next = reload();
        var rules = next.getRuleset();
        int reward = rules.getTurnSurviveBonus() + rules.getK1BonusQuantity();
        assertThat(next.getPlayers()).extracting(Player::getId, Player::getPoints)
                .containsExactlyInAnyOrder(
                        tuple(first.getId(), reward + rules.getSkipTurnBonusQuantity()),
                        tuple(second.getId(), reward));
        assertThat(next.getPlayers()).allSatisfy(player ->
                assertThat(player.getEnergy()).isEqualTo(rules.getDefaultPlayerEnergy()));
    }

    @ParameterizedTest
    @CsvSource({
            "false, COMMITED_ACTIONS, 1",
            "true,  PLANNING,         1",
            "true,  COMMITED_ACTIONS, 2"
    })
    void earlyAdvanceRequiresEnabledFlagAndAllPlayersReady(boolean enabled, PlayerStatus secondStatus,
                                                          int expectedTurn) {
        prepareActiveGame();
        game.setForceNextTurn(enabled);
        first.setStatus(PlayerStatus.COMMITED_ACTIONS);
        second.setStatus(secondStatus);
        persistAndClear(game);

        lifecycle.resolveTurnIfAllPlayersReady(game.getId());
        flushAndClear();
        lifecycle.resolveTurnIfAllPlayersReady(game.getId());

        assertThat(reload().getCurrentTurn()).isEqualTo(expectedTurn);
    }

    @Test
    @DirtiesContext
    void lastCommitTriggersAutomaticAdvanceAfterTransactionCommits() {
        prepareActiveGame();
        game.setForceNextTurn(true);
        first.setStatus(PlayerStatus.COMMITED_ACTIONS);
        persistAndClear(game);

        actions.endTurn(game.getId(), second.getUser().getId(), 1);
        assertThat(reload().getCurrentTurn()).isOne();
        // The listener runs asynchronously after commit. Discard this context and its DB afterwards.
        TestTransaction.flagForCommit();
        TestTransaction.end();

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(games.findById(game.getId()).orElseThrow().getCurrentTurn()).isEqualTo(2));
    }

    @Test
    void expiredTurnAdvancesOnceEvenWithPlayersStillPlanning() {
        prepareActiveGame();
        game.setTurnAdvanceAt(Instant.EPOCH);
        persistAndClear(game);

        lifecycle.resolveTurnIfExpired(game.getId());
        flushAndClear();
        lifecycle.resolveTurnIfExpired(game.getId());

        var next = reload();
        assertThat(next.getCurrentTurn()).isEqualTo(2);
        assertThat(next.getStatus()).isEqualTo(GameStatus.ACTIVE);
        assertThat(next.getTurnAdvanceAt()).isAfter(Instant.now());
        assertThat(next.getPlayers()).allSatisfy(player ->
                assertThat(player.getStatus()).isEqualTo(PlayerStatus.PLANNING));
    }

    @Test
    void lastAllowedTurnEndsGameWithBothPlayersAlive() {
        prepareActiveGame();
        game.setRemainTurns(1);
        persistAndClear(game);

        lifecycle.resolveTurn(game.getId());

        var ended = reload();
        assertEnded(ended);
        assertThat(ended.getRemainTurns()).isZero();
        assertThat(ended.getPlayers()).extracting(Player::getStatus).doesNotContain(PlayerStatus.DEAD);
    }

    @Test
    void losingLastShipEndsUnlimitedGameAndStopsRewardsForEliminatedPlayer() {
        prepareActiveGame();
        first.addAction(action(ActionType.ATTACK, 8, 8, 1));
        persistAndClear(game);

        lifecycle.resolveTurn(game.getId());

        var ended = reload();
        assertEnded(ended);
        var eliminated = entityManager.find(Player.class, second.getId());
        assertThat(eliminated.getStatus()).isEqualTo(PlayerStatus.DEAD);
        assertThat(eliminated.getPoints()).isEqualTo(-ended.getRuleset().getShipHitPenalty());
    }

    private void prepareActiveGame() {
        game.setStatus(GameStatus.ACTIVE);
        game.setCurrentTurn(1);
        game.setTurnAdvanceAt();
        game.setFieldWidth(10);
        game.setFieldHeight(10);
        first.addShip(shipWithOneCell(1, 1));
        second.addShip(shipWithOneCell(8, 8));
    }

    private Game reload() {
        flushAndClear();
        return entityManager.find(Game.class, game.getId());
    }

    private void assertEnded(Game ended) {
        assertThat(ended.getStatus()).isEqualTo(GameStatus.ENDED);
        assertThat(ended.getEndsAt()).isNotNull();
        assertThat(ended.getTurnAdvanceAt()).isNull();
    }
}
