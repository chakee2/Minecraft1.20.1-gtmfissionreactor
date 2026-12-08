package com.gtmfissionreactor.registration;

import com.gtmfissionreactor.GtmFissionReactorMod;
import com.gtmfissionreactor.block.FissionFuelBlock;
import com.gtmfissionreactor.block.FissionFuelBlockEntity;
import com.gtmfissionreactor.block.FissionFuelBlockItem;
import com.gtmfissionreactor.block.NeutroniumAbsorberBlock;
import com.gtmfissionreactor.data.FissionFuelData;
import com.gtmfissionreactor.machine.FissionReactorMachine;
import com.gtmfissionreactor.machine.ReactorMachine;
import com.gtmfissionreactor.machine.ReactorSmartCasingMachine;
import com.gregtechceu.gtceu.api.data.chemical.material.Material;
import com.gregtechceu.gtceu.api.machine.MachineDefinition;
import com.gregtechceu.gtceu.api.machine.MultiblockMachineDefinition;
import com.gregtechceu.gtceu.api.machine.multiblock.PartAbility;
import com.gregtechceu.gtceu.api.machine.property.GTMachineModelProperties;
import com.gregtechceu.gtceu.api.machine.trait.RecipeLogic;
import com.gregtechceu.gtceu.api.pattern.BlockPattern;
import com.gregtechceu.gtceu.api.pattern.FactoryBlockPattern;
import com.gregtechceu.gtceu.api.pattern.Predicates;
import com.gregtechceu.gtceu.api.pattern.TraceabilityPredicate;
import com.gregtechceu.gtceu.api.pattern.util.RelativeDirection;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.registry.GTRegistries;
import com.gregtechceu.gtceu.common.data.GTRecipeTypes;
import com.gregtechceu.gtceu.config.ConfigHolder;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import com.tterrag.registrate.util.entry.BlockEntry;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Registration for the fission reactor.
 *
 *  - reactor controller (multiblock, one 7x7x7 structure, controller on a side face center)
 *  - reactor casing (outer shell)
 *  - reactor casing smart casing (the 5 non-controller face centers of the 7x7 cross)
 *  - fission fuel blocks and their 4 decayed stages (tag forge:fission_fuel_blocks)
 */
public final class ReactorRegistration {

    public static MachineDefinition REACTOR_CONTROLLER;
    public static MachineDefinition REACTOR_CASING;
    public static MachineDefinition REACTOR_SMART_CASING;

    /** The hand-held tool that swaps fully decayed fuel blocks without taking the reactor apart. */
    public static com.tterrag.registrate.util.entry.ItemEntry<com.gregtechceu.gtceu.api.item.ComponentItem> FUEL_EXCHANGER;

    /** Coolant recipes: one coolant fluid in, the cooling in K per 5 s cycle in the recipe's data tag. */
    public static GTRecipeType COOLANT_RECIPES;

    /** Uranium 233 as a GT metal (ingot, dust, block, liquid, plates). */
    public static Material U233_MATERIAL;
    /** The two fission fragment dusts of fully decayed fuel (heavy: iodine etc., light: ruthenium etc.). */
    public static Material HEAVY_FRAGMENT_MATERIAL;
    public static Material LIGHT_FRAGMENT_MATERIAL;

    private static ResourceLocation id(String name) {
        return new ResourceLocation(GtmFissionReactorMod.MOD_ID, name);
    }

    /** Forge 1.20.1: materials are built with Material.Builder and registered in registerMaterials(). */
    private static Material fragmentDust(String name, String lang, int color) {
        return new Material.Builder(id(name))
                .langValue(lang)
                .color(color)
                .iconSet(com.gregtechceu.gtceu.api.data.chemical.material.info.MaterialIconSet.DULL)
                .dust()
                .buildAndRegister();
    }

    /** Called from the GT addon's registerMaterials() hook. */
    public static void registerMaterials() {
        U233_MATERIAL = new Material.Builder(id("uranium_233"))
                .langValue("Uranium 233")
                .ingot(3)
                .liquid(new com.gregtechceu.gtceu.api.fluids.FluidBuilder().temperature(1405))
                .color(0x2ED0A8)
                .secondaryColor(0x333336)
                .iconSet(com.gregtechceu.gtceu.api.data.chemical.material.info.MaterialIconSet.RADIOACTIVE)
                .appendFlags(com.gregtechceu.gtceu.common.data.GTMaterials.STD_METAL)
                .radioactiveHazard(1.0f)
                .buildAndRegister();
        HEAVY_FRAGMENT_MATERIAL = fragmentDust("heavy_core_fragment", "Heavy Core Fragment", 0x2F3440);
        LIGHT_FRAGMENT_MATERIAL = fragmentDust("light_core_fragment", "Light Core Fragment", 0x3E3630);
    }

    /**
     * The fuel kinds. Each has a single and a triple chain of five blocks (fresh + 4 decayed stages).
     * These are the only values in 1.20.1 (no data maps).
     */
    public record FuelKind(String id, FissionFuelData single, FissionFuelData triple, float carcinogen) {}

    public static final FuelKind[] FUEL_KINDS = {
            new FuelKind("u235_fuel_block", new FissionFuelData(6_000, 2, 1), new FissionFuelData(18_000, 4, 1), 1),
            new FuelKind("u238_fuel_block", new FissionFuelData(3_000, 0.2, 0.1), new FissionFuelData(9_000, 0.4, 0.1), 1),
            new FuelKind("pu239_fuel_block", new FissionFuelData(4_000, 2.5, 1.5), new FissionFuelData(12_000, 5.0, 1.5), 1),
            new FuelKind("pu241_fuel_block", new FissionFuelData(8_000, 3, 1), new FissionFuelData(24_000, 6, 1), 1),
            // Thorium is only weakly radioactive: a quarter of the cancer progression.
            new FuelKind("th232_fuel_block", new FissionFuelData(2_000, 0.1, 0), new FissionFuelData(6_000, 0.2, 0), 0.25F),
            new FuelKind("u233_fuel_block", new FissionFuelData(10_000, 4, 1), new FissionFuelData(30_000, 8, 1), 1),
    };
    /** Name suffixes of the decay stages; stage 0 is the fresh block. */
    private static final String[] STAGES =
            { "", "_slightly_decayed", "_moderately_decayed", "_deeply_decayed", "_fully_decayed" };
    /** Heat and loss factor of each stage; the last stage is never consumed. */
    private static final double[] STAGE_FACTORS = { 1, 0.95, 0.90, 0.85, 0.80 };

    /** [kind][0 = single, 1 = triple][stage 0..4]. Filled by init(). */
    public static BlockEntry<FissionFuelBlock>[][][] FUELS = new BlockEntry[FUEL_KINDS.length][2][];

    /** The neutronium absorber: fuel tag, no heat, raises the heat limit (see NeutroniumAbsorberBlock). */
    public static BlockEntry<FissionFuelBlock> NEUTRONIUM_ABSORBER;

    private ReactorRegistration() {}

    /**
     * Called from GTCEuAPI.RegisterEvent&lt;GTRecipeType&gt; on the mod event bus.
     * GT posts this event while GTRecipeTypes loads, before it freezes the recipe registries.
     */
    @SuppressWarnings("unchecked")
    public static void registerRecipeTypes(com.gregtechceu.gtceu.api.GTCEuAPI.RegisterEvent<net.minecraft.resources.ResourceLocation, GTRecipeType> event) {
        // One fluid in, nothing out; the cooling in K per 5 s cycle is the recipe's "data.cooling".
        COOLANT_RECIPES = new GTRecipeType(id("coolant"), "multiblock");
        // 1.20.1: the type must also live in the vanilla registries, or datapack loading skips
        // every "gtmfissionreactor:coolant" recipe as an unknown recipe type.
        GTRegistries.register(net.minecraft.core.registries.BuiltInRegistries.RECIPE_TYPE, id("coolant"), COOLANT_RECIPES);
        GTRegistries.register(net.minecraft.core.registries.BuiltInRegistries.RECIPE_SERIALIZER, id("coolant"),
                new com.gregtechceu.gtceu.api.recipe.GTRecipeSerializer());
        event.register(id("coolant"), COOLANT_RECIPES);
        COOLANT_RECIPES.setIconSupplier(() -> REACTOR_CONTROLLER.getItem().getDefaultInstance());
        COOLANT_RECIPES.setMaxIOSize(0, 0, 1, 0);
        COOLANT_RECIPES.setSlotOverlay(true, false, com.gregtechceu.gtceu.api.gui.GuiTextures.DARK_CANISTER_OVERLAY);
        COOLANT_RECIPES.setProgressBar(com.gregtechceu.gtceu.api.gui.GuiTextures.PROGRESS_BAR_GAS_COLLECTOR,
                com.lowdragmc.lowdraglib.gui.texture.ProgressTexture.FillDirection.LEFT_TO_RIGHT);
        COOLANT_RECIPES.addDataInfo(tag -> tag.contains("cooling")
                ? "Cooling: " + tag.getFloat("cooling") + " K / cycle" : "");
    }

    public static void init() {
        // --- 3. Fission fuel blocks ---
        // Registered by hand, not as a material block: a fuel block needs its own block class to keep the
        // remaining durability (block entity) and to drop an item that carries it.
        for (int kind = 0; kind < FUEL_KINDS.length; kind++) {
            for (int triple = 0; triple < 2; triple++) {
                String base = (triple == 1 ? "triple_" : "") + FUEL_KINDS[kind].id;
                FissionFuelData data = triple == 0 ? FUEL_KINDS[kind].single() : FUEL_KINDS[kind].triple();
                FUELS[kind][triple] = new BlockEntry[STAGES.length];
                for (int stage = 0; stage < STAGES.length; stage++) {
                    final int k = kind, t = triple, s = stage;
                    Supplier<FissionFuelBlock> next = s < STAGES.length - 1 ? () -> FUELS[k][t][s + 1].get() : null;
                    com.tterrag.registrate.builders.BlockBuilder<FissionFuelBlock, ?> builder =
                            GtmFissionReactorMod.REGISTRATE.block(
                            base + STAGES[s],
                            properties -> s == 0
                                    ? new FissionFuelBlock(fuelProperties(properties), data, next, FUEL_KINDS[k].carcinogen())
                                    : new FissionFuelBlock(fuelProperties(properties), () -> FUELS[k][t][0].get(),
                                            STAGE_FACTORS[s], next));
                    if (k == 0 && t == 0 && s == 0) {
                        // One block entity type for every fuel block, registered under the fresh U-235 block's name.
                        builder = builder.blockEntity(FissionFuelBlockEntity::new).validBlocks(otherFuelBlocks()).build();
                    }
                    FUELS[k][t][s] = builder.item(FissionFuelBlockItem::new).build().register();
                }
            }
        }

        // --- 2b. Neutronium absorber ---
        NEUTRONIUM_ABSORBER = GtmFissionReactorMod.REGISTRATE
                .block("neutronium_absorber", properties -> (FissionFuelBlock) new NeutroniumAbsorberBlock(fuelProperties(properties)))
                .item().build()
                .register();

        // --- 4. Coolant recipes are registered in registerRecipeTypes(), called by GT's RegisterEvent ---
        // A GTRecipeType cannot be constructed in the mod constructor: GT freezes its registries
        // while GTRecipeTypes loads, which happens during registration.

        // Machines are registered in registerMachines(), called by GT's RegisterEvent after
        // GTCEu has initialized its own materials (a mod constructor is too early).
    }

    /**
     * Called from GTCEuAPI.RegisterEvent&lt;MachineDefinition&gt; on the mod event bus.
     */
    public static void registerMachines(com.gregtechceu.gtceu.api.GTCEuAPI.RegisterEvent<net.minecraft.resources.ResourceLocation, MachineDefinition> event) {
        REACTOR_CASING = GtmFissionReactorMod.REGISTRATE
                .machine("reactor_casing", ReactorMachine::new)
                .langValue("Fission Reactor Casing")
                .tier(4) // IV
                // Plain cube_all model: GT's default BER would draw the same block a second time
                // (z-fighting / diagonal stripes once two casings touch).
                .hasBER(false)
                .register();

        // A multiblock part: its model picks up the controller's casing texture once formed.
        REACTOR_SMART_CASING = GtmFissionReactorMod.REGISTRATE
                .machine("reactor_smart_casing", ReactorSmartCasingMachine::new)
                .langValue("Fission Reactor Smart Casing")
                .tier(4) // IV
                .modelProperty(GTMachineModelProperties.IS_FORMED, false)
                .register();

        REACTOR_CONTROLLER = GtmFissionReactorMod.REGISTRATE
                .multiblock("fission_reactor", FissionReactorMachine::new)
                .langValue("Fission Reactor Controller")
                .tier(4) // IV
                .rotationState(com.gregtechceu.gtceu.api.data.RotationState.NON_Y_AXIS)
                .modelProperty(GTMachineModelProperties.RECIPE_LOGIC_STATUS, RecipeLogic.Status.IDLE)
                .pattern(ReactorRegistration::createPattern)
                .recipeType(GTRecipeTypes.DUMMY_RECIPES)
                .appearanceBlock(REACTOR_CASING::getBlock)
                .register();

        // --- 6. Fuel block exchanger ---
        FUEL_EXCHANGER = GtmFissionReactorMod.REGISTRATE
                .item("fuel_block_exchanger", com.gregtechceu.gtceu.api.item.ComponentItem::create)
                .lang("Fuel Block Exchanger")
                .properties(properties -> properties.stacksTo(1))
                .onRegister(com.gregtechceu.gtceu.common.data.GTItems.attach(
                        new com.gtmfissionreactor.item.FuelExchangerBehavior(),
                        com.gregtechceu.gtceu.api.item.component.ElectricStats.createElectricItem(1_000_000_000L, 6 /* LuV */)))
                .register();
    }

    // ---------- Fuel blocks ----------

    private static BlockBehaviour.Properties fuelProperties(BlockBehaviour.Properties properties) {
        // Like deepslate: 3.0 hardness, mined with a stone pickaxe or better (data/minecraft/tags/blocks/).
        return properties.mapColor(MapColor.COLOR_LIGHT_GREEN).strength(3.0F).sound(SoundType.METAL);
    }

    /**
     * Every fuel block except the fresh U-235 one (which owns the block entity type): the suppliers are
     * read when the type is registered, after init() has filled FUELS.
     */
    @SuppressWarnings("unchecked")
    private static com.tterrag.registrate.util.nullness.NonNullSupplier<? extends net.minecraft.world.level.block.Block>[] otherFuelBlocks() {
        List<com.tterrag.registrate.util.nullness.NonNullSupplier<? extends net.minecraft.world.level.block.Block>> blocks = new ArrayList<>();
        for (int k = 0; k < FUEL_KINDS.length; k++) {
            for (int t = 0; t < 2; t++) {
                for (int s = 0; s < STAGES.length; s++) {
                    if (k == 0 && t == 0 && s == 0) continue;
                    final int kk = k, tt = t, ss = s;
                    blocks.add(() -> FUELS[kk][tt][ss].get());
                }
            }
        }
        blocks.add(() -> NEUTRONIUM_ABSORBER.get());
        return blocks.toArray(com.tterrag.registrate.util.nullness.NonNullSupplier[]::new);
    }

    /** The fuel block items: each kind's chain, the triple chain after the single one; the absorber last. */
    public static List<ItemLike> fuelBlockItems() {
        List<ItemLike> items = new ArrayList<>();
        for (BlockEntry<FissionFuelBlock>[][] kind : FUELS) {
            for (BlockEntry<FissionFuelBlock>[] chain : kind) {
                for (BlockEntry<FissionFuelBlock> stage : chain) {
                    items.add(stage.get().asItem());
                }
            }
        }
        items.add(NEUTRONIUM_ABSORBER.get().asItem());
        return items;
    }

    // ---------- Predicates (Forge 1.20.1: TraceabilityPredicate + api.pattern.Predicates) ----------

    private static TraceabilityPredicate smartCasing() {
        return Predicates.blocks(REACTOR_SMART_CASING.getBlock());
    }

    /** Fuel is recognized by tag, so other fuels need no pattern change. */
    private static TraceabilityPredicate fuel() {
        return Predicates.blockTag(new net.minecraft.tags.TagKey<>(
                net.minecraft.core.registries.Registries.BLOCK,
                new ResourceLocation("forge", "fission_fuel_blocks")));
    }

    /**
     * The outer shell positions: casing, or one of the three allowed hatches.
     * Exactly 1 energy output hatch, at most 1 fluid input hatch, exactly 1 maintenance hatch
     * (when maintenance is enabled in the GT config). Nothing else fits here.
     */
    private static TraceabilityPredicate shell() {
        // 92 shell positions, at most 3 of them taken by hatches.
        TraceabilityPredicate shell = Predicates.blocks(REACTOR_CASING.getBlock()).setMinGlobalLimited(89)
                .or(Predicates.abilities(PartAbility.OUTPUT_ENERGY).setExactLimit(1))
                .or(Predicates.abilities(PartAbility.IMPORT_FLUIDS).setMaxGlobalLimited(1));
        if (ConfigHolder.INSTANCE.machines.enableMaintenance) {
            shell = shell.or(Predicates.abilities(PartAbility.MAINTENANCE).setExactLimit(1));
        }
        return shell;
    }

    // ---------- Structure ----------

    /**
     * 7x7x7 structure. Coordinates are -3..3 on each axis:
     *  w = left/right, h = up/down, d = front/back of the controller.
     *
     *  Layer 4 (|coord| = 3): only the 5-block cross on each face. Its center is the
     *      controller (front face) or a smart casing; the 4 arms are shell.
     *      The rest of this layer is unchecked: any block (or none) may stand there.
     *  Layer 3 (|coord| = 2): the 5x5x5 shell, except the 5-block cross on each face, which is fuel.
     *  Layer 2 (|coord| = 1): the 3x3x3 shell; its 6 face centers are fuel, the other 20 are coils.
     *  Layer 1 (center): one fuel block.
     */
    private static BlockPattern createPattern(MultiblockMachineDefinition def) {
        // 1.20.1 order is (charDir, stringDir, aisleDir): rows run RIGHT, lines run UP,
        // slices run FRONT. 1.21.1 used (sliceDir, stringDir, charDir) - copying the order
        // permutes the axes and the controller ends up on the wrong face.
        FactoryBlockPattern builder = FactoryBlockPattern.start(
                RelativeDirection.RIGHT, RelativeDirection.UP, RelativeDirection.FRONT);

        // Slices run back to front; the controller's slice is the last one. Rows run top to bottom.
        for (int d = -3; d <= 3; d++) {
            String[] slice = new String[7];
            for (int h = 3; h >= -3; h--) {
                StringBuilder row = new StringBuilder(7);
                for (int w = -3; w <= 3; w++) {
                    row.append(symbol(w, h, d));
                }
                slice[3 - h] = row.toString();
            }
            builder.aisle(slice);
        }

        return builder
                // ' ' = the unchecked region of the outer layer: any block, or air.
                .where(' ', Predicates.any())
                .where('M', Predicates.controller(Predicates.machines(REACTOR_CONTROLLER)))
                .where('S', smartCasing())
                .where('C', shell())
                .where('K', Predicates.heatingCoils())
                .where('F', fuel())
                .build();
    }

    private static char symbol(int w, int h, int d) {
        int aw = Math.abs(w), ah = Math.abs(h), ad = Math.abs(d);
        int outer = Math.max(aw, Math.max(ah, ad));

        if (outer == 3) {
            // Only the protruding 5-block crosses are checked on this layer; the rest is unchecked (' ').
            boolean frontBack = ad == 3 && aw + ah <= 1;
            boolean leftRight = aw == 3 && ad + ah <= 1;
            boolean topBottom = ah == 3 && aw + ad <= 1;
            if (!frontBack && !leftRight && !topBottom) return ' ';

            // The center of each cross: the front one is the controller, the rest are smart casing.
            if (ad == 3 && aw == 0 && ah == 0) return d > 0 ? 'M' : 'S';
            if (aw == 3 && ad == 0 && ah == 0) return 'S';
            if (ah == 3 && aw == 0 && ad == 0) return 'S';
            return 'C';
        }
        if (outer == 2) {
            // 5x5x5 shell, with a fuel cross on each face.
            boolean frontBack = ad == 2 && aw + ah <= 1;
            boolean leftRight = aw == 2 && ad + ah <= 1;
            boolean topBottom = ah == 2 && aw + ad <= 1;
            return (frontBack || leftRight || topBottom) ? 'F' : 'C';
        }
        if (outer == 1) {
            // 3x3x3 shell: 6 face centers are fuel, the other 20 are coils.
            return (aw + ah + ad == 1) ? 'F' : 'K';
        }
        return 'F';
    }
}
