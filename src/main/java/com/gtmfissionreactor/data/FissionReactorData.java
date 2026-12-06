package com.gtmfissionreactor.data;

/** The reactor-wide numbers (Forge 1.20.1 has no data maps, so these are the built-in values). */
public record FissionReactorData(double powerFactor, double heatDecayRatio, long heatDecayFlat,
                                 double overheatKelvinPerPower, double maxExplosionPower,
                                 int cycleTicks, double overheatChanceFactor) {

    /** The built-in values, used when the controller block has no entry. */
    public static final FissionReactorData DEFAULT =
            new FissionReactorData(0.0000002, 0.03, 200_000, 100, 64, 100, 1.0);
}
