package com.gtmfissionreactor;

import com.gregtechceu.gtceu.api.addon.GTAddon;
import com.gregtechceu.gtceu.api.addon.IGTAddon;
import com.gregtechceu.gtceu.api.registry.registrate.GTRegistrate;

/**
 * Tells GTCEu that this mod is one of its addons.
 *
 * GT registers the items, blocks and models of a material under the material's own mod id, and serves the
 * generated models and recipes from dynamic resource packs. Those packs only know the namespaces of GT's
 * addons: without this class every GtmFissionReactor material item has no model (missing texture) and no recipes.
 *
 * In 1.20.1 GTCEu discovers addons by the marker annotation and calls addonModId()/initializeAddon().
 */
@GTAddon
public class GtmFissionReactorAddon implements IGTAddon {

    @Override
    public String addonModId() {
        return GtmFissionReactorMod.MOD_ID;
    }

    @Override
    public void initializeAddon() {}

    @Override
    public GTRegistrate getRegistrate() {
        return GtmFissionReactorMod.REGISTRATE;
    }

    @Override
    public void registerMaterials() {
        com.gtmfissionreactor.registration.ReactorRegistration.registerMaterials();
    }
}
