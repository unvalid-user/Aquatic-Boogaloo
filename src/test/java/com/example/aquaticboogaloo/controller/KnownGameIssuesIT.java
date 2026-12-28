package com.example.aquaticboogaloo.controller;

import com.example.aquaticboogaloo.entity.Game;
import com.example.aquaticboogaloo.entity.enums.FieldObjectType;
import com.example.aquaticboogaloo.service.GameLifecycleService;
import com.example.aquaticboogaloo.service.TurnResultService;
import com.example.aquaticboogaloo.util.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static com.example.aquaticboogaloo.entity.enums.ActionType.ATTACK;
import static com.example.aquaticboogaloo.entity.enums.ActionType.PLACE_SHIELD;
import static com.example.aquaticboogaloo.exception.ExceptionMessage.WRONG_GAME_STATE;
import static com.example.aquaticboogaloo.util.EntityBuilder.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Run with sh mvnw -Dtest=KnownGameIssuesIT test. Move each case into the main suite once fixed.
class KnownGameIssuesIT extends IntegrationTest {
    @Autowired private GameLifecycleService lifecycle;
    @Autowired private TurnResultService results;

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/games/{id}/field", "/api/v1/management/games/{id}/field"})
    void fieldBeforeStartReportsWrongGameState(String path) throws Exception {
        var host = user("host");
        var participant = user("participant");
        var game = Game.buildWithRuleset(host);
        game.setTitle("Lobby");
        game.addPlayer(player(participant));
        persistAndClear(game);

        var viewer = path.contains("/management/") ? host : participant;
        mvc.perform(get(path, game.getId()).with(as(viewer)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(WRONG_GAME_STATE));
    }

    @Test
    void oneShotNotifiesBothShieldOwnersExactlyOnce() {
        var shooter = player(user("shooter"));
        var first = player(user("first"));
        var second = player(user("second"));
        var game = activeGame(user("host"), shooter, first, second);
        shooter.addShip(shipWithOneCell(0, 0));
        first.addShip(shipWithOneCell(5, 5));
        second.addShip(shipWithOneCell(9, 9));
        first.addAction(action(PLACE_SHIELD, 5, 5, 1));
        second.addAction(action(PLACE_SHIELD, 5, 5, 1));
        shooter.addAction(action(ATTACK, 5, 5, 1));
        persistAndClear(game);

        lifecycle.resolveTurn(game.getId());
        flushAndClear();

        var shots = results.getTurnResultsForPlayerView(game.getId(), shooter.getUser().getId(), 1);
        assertThat(shots.getAttackResults()).hasSize(1);
        for (var owner : List.of(first, second)) {
            var received = results.getTurnResultsForPlayerView(game.getId(), owner.getUser().getId(), 1);
            assertThat(received.getEnemyHits()).as("Hits seen by %s", owner.getUser().getUsername())
                    .singleElement().satisfies(hit -> assertThat(hit.getObjectType()).isEqualTo(FieldObjectType.SHIELD));
        }
    }
}
