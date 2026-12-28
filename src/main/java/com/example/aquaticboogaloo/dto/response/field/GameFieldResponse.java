package com.example.aquaticboogaloo.dto.response.field;

import com.example.aquaticboogaloo.dto.response.KnownCellResponse;
import lombok.Data;

import java.util.List;

@Data
public class GameFieldResponse {
    private int fieldWidth;
    private int fieldHeight;

    private List<ShipResponse> ships;
    private List<MineResponse> mines;
    private List<ScanResponse> scans;
    private List<KnownCellResponse> attacks = List.of();

    public void setFieldWidth(Integer fieldWidth) {
        this.fieldWidth = fieldWidth == null ? 0 : fieldWidth;
    }

    public void setFieldHeight(Integer fieldHeight) {
        this.fieldHeight = fieldHeight == null ? 0 : fieldHeight;
    }
}
