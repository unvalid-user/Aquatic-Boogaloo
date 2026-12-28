package com.example.aquaticboogaloo;

import com.example.aquaticboogaloo.entity.Game;
import com.example.aquaticboogaloo.entity.Player;
import com.example.aquaticboogaloo.entity.User;
import com.example.aquaticboogaloo.entity.enums.ShipType;
import com.example.aquaticboogaloo.entity.field_objects.Ship;
import com.example.aquaticboogaloo.service.field_initializer.GameFieldInitializer;
import com.example.aquaticboogaloo.util.Point;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class GameFieldInitializerTest {

    @ParameterizedTest
    @ValueSource(ints = {2, 100})
    void placesCompleteFleetsWithoutOverlapsOrContact(int playerCount) {
        Game game = Game.buildWithRuleset(new User("host"));
        for (int i = 0; i < playerCount; i++) {
            game.addPlayer(new Player());
        }

        new GameFieldInitializer(game).initializeAndBuildEntities();

        Set<Point> blocked = new HashSet<>();
        assertThat(game.getPlayers()).hasSize(playerCount);
        for (Player player : game.getPlayers()) {
            for (ShipType type : ShipType.values()) {
                assertThat(player.getShips()).filteredOn(ship -> ship.getType() == type)
                        .hasSize(game.getRuleset().getShipRule(type).quantity());
            }
            for (Ship ship : player.getShips()) {
                assertThat(ship.getOwner()).isSameAs(player);
                checkPlacement(game, ship, blocked);
            }
        }
    }

    private void checkPlacement(Game game, Ship ship, Set<Point> blocked) {
        var cells = ship.getShipCells().stream()
                .map(cell -> new Point(cell.getLocationX(), cell.getLocationY()))
                .sorted().toList();
        assertThat(cells).hasSize(ship.getType().getLength());

        Point start = cells.getFirst();
        boolean vertical = start.x() == cells.getLast().x();
        for (int i = 0; i < cells.size(); i++) {
            Point cell = cells.get(i);
            assertThat(cell).isEqualTo(vertical
                    ? new Point(start.x(), start.y() + i)
                    : new Point(start.x() + i, start.y()));
            assertThat(cell.x()).isBetween(0, game.getFieldWidth() - 1);
            assertThat(cell.y()).isBetween(0, game.getFieldHeight() - 1);
            assertThat(blocked.contains(cell)).as("Overlap or contact at %s", cell).isFalse();
        }

        // Reserve the entire ship and its eight-neighbour perimeter for subsequent checks.
        for (Point cell : cells) {
            for (int x = cell.x() - 1; x <= cell.x() + 1; x++) {
                for (int y = cell.y() - 1; y <= cell.y() + 1; y++) {
                    blocked.add(new Point(x, y));
                }
            }
        }
    }
}
