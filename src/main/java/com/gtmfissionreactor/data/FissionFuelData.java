package com.gtmfissionreactor.data;

/** The three numbers of one fuel block: cap, heat per face, durability loss per face. */
public record FissionFuelData(int maxDurability, double heatPerFace, double durabilityLoss) {

    /** A decayed stage: the cap is inherited, heat and loss shrink by the factor. */
    public FissionFuelData scaled(double factor) {
        return new FissionFuelData(maxDurability, heatPerFace * factor, durabilityLoss * factor);
    }
}
