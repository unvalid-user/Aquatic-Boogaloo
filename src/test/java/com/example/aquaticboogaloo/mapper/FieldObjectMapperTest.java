package com.example.aquaticboogaloo.mapper;

import com.example.aquaticboogaloo.dto.mapper.field_object.FieldObjectMapper;
import com.example.aquaticboogaloo.dto.mapper.field_object.FieldObjectMapperImpl;
import com.example.aquaticboogaloo.dto.response.field.ShipCellResponse;
import com.example.aquaticboogaloo.entity.Player;
import com.example.aquaticboogaloo.entity.enums.ActionType;
import com.example.aquaticboogaloo.entity.enums.ShipStatus;
import com.example.aquaticboogaloo.entity.enums.ShipType;
import com.example.aquaticboogaloo.entity.field_objects.Scan;
import org.junit.jupiter.api.Test;

import static com.example.aquaticboogaloo.util.EntityBuilder.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class FieldObjectMapperTest {
    private final FieldObjectMapper mapper = new FieldObjectMapperImpl();
    private final Player owner = new Player();

    @Test
    void shipToShipResponse() {
        owner.setId(11L);
        var ship = shipWithTwoCells(2, 6);
        ship.setId(12L);
        ship.setStatus(ShipStatus.DAMAGED);
        ship.getShipCells().getFirst().setId(13L);
        ship.getShipCells().getFirst().setDestroyed(true);
        ship.getShipCells().getLast().setId(14L);
        owner.addShip(ship);

        var response = mapper.toResponse(ship);

        assertThat(response.getId()).isEqualTo(12L);
        assertThat(response.getPlayerId()).isEqualTo(11L);
        assertThat(response.getType()).isEqualTo(ShipType.K2);
        assertThat(response.getStatus()).isEqualTo(ShipStatus.DAMAGED);
        assertThat(response.getShipCells())
                .extracting(ShipCellResponse::getId, ShipCellResponse::getLocationX,
                        ShipCellResponse::getLocationY, ShipCellResponse::isDestroyed)
                .containsExactlyInAnyOrder(tuple(13L, 2, 6, true), tuple(14L, 2, 5, false));
    }

    @Test
    void mineToMineResponse() {
        owner.setId(21L);
        var mine = mine(4, 6, 1);
        mine.setId(22L);
        mine.getAction().setId(23L);
        owner.addAction(mine.getAction());

        var response = mapper.toResponse(mine);

        assertThat(response.getObjectId()).isEqualTo(22L);
        assertThat(response.getPlayerId()).isEqualTo(21L);
        assertThat(response.getLocationX()).isEqualTo(4);
        assertThat(response.getLocationY()).isEqualTo(6);
    }

    @Test
    void scanToScanResponse() {
        owner.setId(31L);
        Scan scan = new Scan();
        scan.setId(32L);
        scan.setAction(action(ActionType.PLACE_SCAN, 7, 8, 1));
        scan.getAction().setId(33L);
        owner.addAction(scan.getAction());
        scan.setMinesNumber(2);
        scan.setShipCellsNumber(3);

        var response = mapper.toResponse(scan);

        assertThat(response.getObjectId()).isEqualTo(32L);
        assertThat(response.getPlayerId()).isEqualTo(31L);
        assertThat(response.getLocationX()).isEqualTo(7);
        assertThat(response.getLocationY()).isEqualTo(8);
        assertThat(response.getMinesNumber()).isEqualTo(2);
        assertThat(response.getShipCellsNumber()).isEqualTo(3);
    }
}
