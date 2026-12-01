package com.airtrace.fact;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ReadingPayload(
        String timestamp,
        Double ambientTemp,
        Double ambientHumidity,
        Double ambientPressure,
        Double coatingFlow,
        Double coatingConc,
        Double coatingTemp,
        Double coatingPressure,
        Double rotorSpeed,
        Double adsorptionFanPower,
        Double desorptionFanPower,
        Double rotorInletTemp,
        Double rotorInletHumid,
        Double desorptionTemp,
        Double concentratedFlow,
        Double concentratedConc,
        Double concentratedTemp,
        Double concentratedPressure,
        Double rtoInFlow,
        Double rtoInConc,
        Double rtoInTemp,
        Double rtoInPressure,
        Double burnerGasFlow,
        Double combustionTemp,
        Double rtoOutConc,
        Double rtoOutTemp
) {
}
